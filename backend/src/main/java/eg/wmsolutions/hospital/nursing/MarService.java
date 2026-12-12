package eg.wmsolutions.hospital.nursing;

import eg.wmsolutions.hospital.adt.Admission;
import eg.wmsolutions.hospital.adt.AdmissionService;
import eg.wmsolutions.hospital.audit.AuditService;
import eg.wmsolutions.hospital.clinical.DrugRoute;
import eg.wmsolutions.hospital.clinical.FrequencyCode;
import eg.wmsolutions.hospital.clinical.Prescription;
import eg.wmsolutions.hospital.clinical.PrescriptionStatus;
import eg.wmsolutions.hospital.clinical.RoundService;
import eg.wmsolutions.hospital.common.ConflictException;
import eg.wmsolutions.hospital.common.FieldException;
import eg.wmsolutions.hospital.common.NotFoundException;
import eg.wmsolutions.hospital.common.Text;
import eg.wmsolutions.hospital.identity.UserDirectory;
import eg.wmsolutions.hospital.security.CurrentUser;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Medication administration record: which doses are due on a ward this shift, and recording them. */
@Service
public class MarService {
    /** DUE: within an hour either side. OVERDUE: more than an hour late. UPCOMING: later in the shift. */
    public enum DoseState { UPCOMING, DUE, OVERDUE, GIVEN, SKIPPED }

    public record DoseView(String prescriptionId, String drugName, String dose, DrugRoute route, FrequencyCode frequency,
                           String instructions, Instant scheduledAt, DoseState state, String recordId, String recordedBy,
                           Instant recordedAt, String reason, Integer onWard) {
    }

    public record PrnView(String prescriptionId, String drugName, String dose, DrugRoute route, String instructions,
                          List<Instant> givenThisShift, Integer onWard) {
    }

    public record PatientMar(String admissionId, String patientName, String patientMrn, String bedCode, List<DoseView> doses,
                             List<PrnView> prn) {
    }

    public record Mar(ShiftWindow window, List<PatientMar> patients) {
    }

    private final AdmissionService admissions;
    private final RoundService rounds;
    private final DoseRecordRepository records;
    private final UserDirectory userDirectory;
    private final AuditService audit;
    private final eg.wmsolutions.hospital.pharmacy.WardStock wardStock;

    public MarService(eg.wmsolutions.hospital.pharmacy.WardStock wardStock, AdmissionService admissions, RoundService rounds,
                      DoseRecordRepository records, UserDirectory userDirectory,
                      AuditService audit) {
        this.admissions = admissions;
        this.rounds = rounds;
        this.records = records;
        this.userDirectory = userDirectory;
        this.audit = audit;
        this.wardStock = wardStock;
    }

    static DoseSchedule.Plan plan(Prescription p) {
        return new DoseSchedule.Plan(p.getPrescribedAt(), p.getFrequencyCode(), p.getDurationDays(),
                p.getStatus() == PrescriptionStatus.STOPPED ? p.getStoppedAt() : null);
    }

    @Transactional(readOnly = true)
    public Mar forWard(UUID wardId, ShiftWindow w) {
        UUID h = CurrentUser.require().hospitalId();
        Instant now = Instant.now();
        List<AdmissionService.AdmissionView> patients = admissions.activeInWard(wardId);
        List<UUID> admissionIds = patients.stream().map(a -> UUID.fromString(a.id())).toList();
        List<Prescription> rx = rounds.forAdmissions(admissionIds);
        Map<String, DoseRecord> byKey = records
                .findByHospitalIdAndPrescriptionIdInAndScheduledAtGreaterThanEqualAndScheduledAtLessThanAndStatusNot(h,
                        rx.stream().map(Prescription::getId).toList(), w.from(), w.to(), DoseStatus.VOIDED)
                .stream().collect(Collectors.toMap(r -> r.getPrescriptionId() + "@" + r.getScheduledAt(), r -> r, (a, b) -> a));
        Map<UUID, String> names = userDirectory.names(byKey.values().stream().map(DoseRecord::getRecordedBy).collect(Collectors.toSet()));
        Map<UUID, List<Prescription>> rxByAdmission = rx.stream().collect(Collectors.groupingBy(Prescription::getAdmissionId));
        Map<UUID, Integer> stock = wardStock.balances(rx.stream().filter(p -> p.getDrugId() != null).map(Prescription::getId).toList());

        List<PatientMar> out = new ArrayList<>();
        for (AdmissionService.AdmissionView a : patients) {
            List<DoseView> doses = new ArrayList<>();
            List<PrnView> prn = new ArrayList<>();
            for (Prescription p : rxByAdmission.getOrDefault(UUID.fromString(a.id()), List.of())) {
                if (p.getFrequencyCode() == FrequencyCode.PRN) {
                    if (p.getStatus() == PrescriptionStatus.ACTIVE) {
                        List<Instant> given = byKey.values().stream().filter(r -> r.getPrescriptionId().equals(p.getId()))
                                .map(DoseRecord::getScheduledAt).sorted().toList();
                        prn.add(new PrnView(p.getId().toString(), p.getDrugName(), p.getDose(), p.getRoute(), p.getInstructions(), given,
                                p.getDrugId() == null ? null : stock.getOrDefault(p.getId(), 0)));
                    }
                    continue;
                }
                for (Instant t : DoseSchedule.times(plan(p), w.from(), w.to())) {
                    DoseRecord r = byKey.get(p.getId() + "@" + t);
                    DoseState state = r != null ? (r.getStatus() == DoseStatus.GIVEN ? DoseState.GIVEN : DoseState.SKIPPED)
                            : now.isAfter(t.plus(DoseSchedule.WINDOW)) ? DoseState.OVERDUE
                            : now.isBefore(t.minus(DoseSchedule.WINDOW)) ? DoseState.UPCOMING : DoseState.DUE;
                    doses.add(new DoseView(p.getId().toString(), p.getDrugName(), p.getDose(), p.getRoute(), p.getFrequencyCode(),
                            p.getInstructions(), t, state, r == null ? null : r.getId().toString(),
                            r == null ? null : names.get(r.getRecordedBy()), r == null ? null : r.getRecordedAt(), r == null ? null : r.getReason(),
                            p.getDrugId() == null ? null : stock.getOrDefault(p.getId(), 0)));
                }
            }
            doses.sort(Comparator.comparing(DoseView::scheduledAt).thenComparing(DoseView::drugName));
            out.add(new PatientMar(a.id(), a.patient() == null ? null : a.patient().fullName(),
                    a.patient() == null ? null : a.patient().mrn(), a.bed() == null ? null : a.bed().code(), doses, prn));
        }
        out.sort(Comparator.comparing(PatientMar::bedCode, Comparator.nullsLast(Comparator.naturalOrder())));
        return new Mar(w, out);
    }

    /**
     * Record a scheduled dose as given or not given, or a PRN dose as given now.
     * A scheduled dose can be recorded from an hour before its time; each dose is recorded once.
     */
    @Transactional
    public DoseView record(UUID prescriptionId, Instant scheduledAt, DoseStatus status, String reason, String ip) {
        CurrentUser u = CurrentUser.require();
        Instant now = Instant.now();
        Prescription p = rounds.requirePrescription(prescriptionId);
        Admission a = admissions.requireActive(p.getAdmissionId());
        if (status == DoseStatus.VOIDED) {
            throw new FieldException("status", "اختار اتدّى أو متدّاش.");
        }
        String why = Text.clean(reason);
        if (status == DoseStatus.SKIPPED && why == null) {
            throw new FieldException("reason", "اكتب سبب إن الجرعة متدّتش.");
        }
        Instant at;
        if (p.getFrequencyCode() == FrequencyCode.PRN) {
            if (status != DoseStatus.GIVEN || p.getStatus() != PrescriptionStatus.ACTIVE) {
                throw new ConflictException("PRN_NOT_ALLOWED", "الدوا ده متوقف أو مش عند اللزوم.");
            }
            at = now.truncatedTo(ChronoUnit.MINUTES);
        } else {
            if (scheduledAt == null || !DoseSchedule.isScheduled(plan(p), scheduledAt)) {
                throw new FieldException("scheduledAt", "الميعاد ده مش من مواعيد الجرعات.");
            }
            if (now.isBefore(scheduledAt.minus(DoseSchedule.WINDOW))) {
                throw new ConflictException("TOO_EARLY", "لسه بدري على الجرعة دي. تقدر تسجّلها قبل ميعادها بساعة.");
            }
            at = scheduledAt;
        }
        if (records.existsByHospitalIdAndPrescriptionIdAndScheduledAtAndStatusNot(u.hospitalId(), p.getId(), at, DoseStatus.VOIDED)) {
            throw new ConflictException("DOSE_RECORDED", "الجرعة دي اتسجلت قبل كده.");
        }
        DoseRecord r = records.save(new DoseRecord(u.hospitalId(), p.getId(), a.getId(), at, status, why, u.userId()));
        audit.record(u.hospitalId(), u.userId(), status == DoseStatus.GIVEN ? "DOSE_GIVEN" : "DOSE_SKIPPED", "dose", r.getId().toString(), ip);
        return new DoseView(p.getId().toString(), p.getDrugName(), p.getDose(), p.getRoute(), p.getFrequencyCode(), p.getInstructions(), at,
                status == DoseStatus.GIVEN ? DoseState.GIVEN : DoseState.SKIPPED, r.getId().toString(),
                userDirectory.names(List.of(u.userId())).get(u.userId()), r.getRecordedAt(), why, null);
    }

    /** Withdraw a mistaken record: only by the nurse who made it, within an hour. The record is kept, marked VOIDED. */
    @Transactional
    public void voidRecord(UUID recordId, String reason, String ip) {
        CurrentUser u = CurrentUser.require();
        DoseRecord r = records.findByIdAndHospitalId(recordId, u.hospitalId()).orElseThrow(NotFoundException::new);
        r.voidBy(u.userId(), Instant.now(), Objects.requireNonNull(reason).strip());
        audit.record(u.hospitalId(), u.userId(), "DOSE_VOIDED", "dose", recordId.toString(), ip);
    }
}

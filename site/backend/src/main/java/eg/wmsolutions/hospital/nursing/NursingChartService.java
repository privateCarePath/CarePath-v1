package eg.wmsolutions.hospital.nursing;

import eg.wmsolutions.hospital.adt.Admission;
import eg.wmsolutions.hospital.adt.AdmissionService;
import eg.wmsolutions.hospital.audit.AuditService;
import eg.wmsolutions.hospital.common.FieldException;
import eg.wmsolutions.hospital.common.Text;
import eg.wmsolutions.hospital.identity.UserDirectory;
import eg.wmsolutions.hospital.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Vital signs, fluid balance and nursing notes for one inpatient. */
@Service
public class NursingChartService {
    public record NewVitals(Instant measuredAt, BigDecimal temperature, Integer pulse, Integer respRate, Integer bpSystolic,
                            Integer bpDiastolic, Integer spo2, Integer pain, Integer bloodSugar, String note) {
    }

    /** flags: field name → LOW / HIGH, using general adult thresholds. */
    public record VitalsView(String id, Instant measuredAt, BigDecimal temperature, Integer pulse, Integer respRate, Integer bpSystolic,
                             Integer bpDiastolic, Integer spo2, Integer pain, Integer bloodSugar, String note, String recordedBy,
                             Map<String, String> flags) {
    }

    public record FluidView(String id, FluidDirection direction, FluidKind kind, int amountMl, Instant measuredAt, String note,
                            String recordedBy) {
    }

    public record FluidDay(LocalDate date, Instant from, Instant to, int intakeMl, int outputMl, int balanceMl, List<FluidView> entries) {
    }

    public record NoteView(String id, String note, String author, Instant createdAt) {
    }

    private final AdmissionService admissions;
    private final VitalSignRepository vitals;
    private final FluidEntryRepository fluids;
    private final NursingNoteRepository notes;
    private final UserDirectory userDirectory;
    private final AuditService audit;

    public NursingChartService(AdmissionService admissions, VitalSignRepository vitals, FluidEntryRepository fluids,
                               NursingNoteRepository notes, UserDirectory userDirectory, AuditService audit) {
        this.admissions = admissions;
        this.vitals = vitals;
        this.fluids = fluids;
        this.notes = notes;
        this.userDirectory = userDirectory;
        this.audit = audit;
    }

    /** Measurement time: now if not given; up to 24 hours back (late charting) but never in the future. */
    static Instant measuredAt(Instant given) {
        Instant now = Instant.now();
        if (given == null) {
            return now;
        }
        if (given.isAfter(now.plus(Duration.ofMinutes(5))) || given.isBefore(now.minus(Duration.ofHours(24)))) {
            throw new FieldException("measuredAt", "وقت القياس لازم يكون في آخر 24 ساعة، ومش في المستقبل.");
        }
        return given;
    }

    static Map<String, String> flags(VitalSign v) {
        Map<String, String> f = new LinkedHashMap<>();
        if (v.getTemperature() != null) {
            if (v.getTemperature().compareTo(new BigDecimal("38.0")) >= 0) f.put("temperature", "HIGH");
            else if (v.getTemperature().compareTo(new BigDecimal("35.0")) < 0) f.put("temperature", "LOW");
        }
        flag(f, "pulse", v.getPulse(), 50, 100);
        flag(f, "respRate", v.getRespRate(), 10, 24);
        flag(f, "bpSystolic", v.getBpSystolic(), 90, 139);
        flag(f, "bpDiastolic", v.getBpDiastolic(), 50, 89);
        if (v.getSpo2() != null && v.getSpo2() < 92) f.put("spo2", "LOW");
        if (v.getPain() != null && v.getPain() >= 7) f.put("pain", "HIGH");
        flag(f, "bloodSugar", v.getBloodSugar(), 70, 200);
        return f;
    }

    private static void flag(Map<String, String> f, String name, Integer value, int low, int high) {
        if (value == null) return;
        if (value < low) f.put(name, "LOW");
        else if (value > high) f.put(name, "HIGH");
    }

    @Transactional
    public VitalsView addVitals(UUID admissionId, NewVitals in, String ip) {
        CurrentUser u = CurrentUser.require();
        Admission a = admissions.requireActive(admissionId);
        if (in.temperature() == null && in.pulse() == null && in.respRate() == null && in.bpSystolic() == null && in.spo2() == null
                && in.pain() == null && in.bloodSugar() == null) {
            throw new FieldException("temperature", "سجّل قياس واحد على الأقل.");
        }
        if ((in.bpSystolic() == null) != (in.bpDiastolic() == null)) {
            throw new FieldException("bpDiastolic", "اكتب الضغط الاتنين: الانقباضي والانبساطي.");
        }
        if (in.bpSystolic() != null && in.bpDiastolic() >= in.bpSystolic()) {
            throw new FieldException("bpDiastolic", "الضغط الانبساطي لازم يكون أقل من الانقباضي.");
        }
        VitalSign v = vitals.save(new VitalSign(u.hospitalId(), a.getId(), measuredAt(in.measuredAt()), in.temperature(), in.pulse(),
                in.respRate(), in.bpSystolic(), in.bpDiastolic(), in.spo2(), in.pain(), in.bloodSugar(), Text.clean(in.note()), u.userId()));
        audit.record(u.hospitalId(), u.userId(), "VITALS", "admission", admissionId.toString(), ip);
        return vitalsViews(List.of(v)).get(0);
    }

    @Transactional(readOnly = true)
    public List<VitalsView> vitals(UUID admissionId) {
        UUID h = CurrentUser.require().hospitalId();
        admissions.require(admissionId);
        return vitalsViews(vitals.findTop50ByHospitalIdAndAdmissionIdOrderByMeasuredAtDesc(h, admissionId));
    }

    private List<VitalsView> vitalsViews(List<VitalSign> list) {
        Map<UUID, String> names = userDirectory.names(list.stream().map(VitalSign::getRecordedBy).collect(Collectors.toSet()));
        return list.stream().map(v -> new VitalsView(v.getId().toString(), v.getMeasuredAt(), v.getTemperature(), v.getPulse(), v.getRespRate(),
                v.getBpSystolic(), v.getBpDiastolic(), v.getSpo2(), v.getPain(), v.getBloodSugar(), v.getNote(), names.get(v.getRecordedBy()),
                flags(v))).toList();
    }

    @Transactional
    public FluidView addFluid(UUID admissionId, FluidDirection direction, FluidKind kind, int amountMl, Instant measured, String note, String ip) {
        CurrentUser u = CurrentUser.require();
        Admission a = admissions.requireActive(admissionId);
        boolean intakeKind = kind == FluidKind.ORAL || kind == FluidKind.IV || kind == FluidKind.TUBE;
        boolean outputKind = kind == FluidKind.URINE || kind == FluidKind.DRAIN || kind == FluidKind.VOMIT || kind == FluidKind.STOOL;
        if ((direction == FluidDirection.INTAKE && outputKind) || (direction == FluidDirection.OUTPUT && intakeKind)) {
            throw new FieldException("kind", "النوع ده مش مناسب للداخل/الخارج.");
        }
        FluidEntry e = fluids.save(new FluidEntry(u.hospitalId(), a.getId(), direction, kind, amountMl, measuredAt(measured), Text.clean(note),
                u.userId()));
        audit.record(u.hospitalId(), u.userId(), "FLUID", "admission", admissionId.toString(), ip);
        return new FluidView(e.getId().toString(), e.getDirection(), e.getKind(), e.getAmountMl(), e.getMeasuredAt(), e.getNote(),
                userDirectory.names(List.of(u.userId())).get(u.userId()));
    }

    /** The 08:00-08:00 fluid balance for one day. */
    @Transactional(readOnly = true)
    public FluidDay fluidDay(UUID admissionId, LocalDate date) {
        UUID h = CurrentUser.require().hospitalId();
        admissions.require(admissionId);
        LocalDate d = date == null ? ShiftWindow.balanceDayOf(Instant.now()) : date;
        ShiftWindow w = ShiftWindow.balanceDay(d);
        List<FluidEntry> list = fluids.findByHospitalIdAndAdmissionIdAndMeasuredAtGreaterThanEqualAndMeasuredAtLessThanOrderByMeasuredAt(
                h, admissionId, w.from(), w.to());
        Map<UUID, String> names = userDirectory.names(list.stream().map(FluidEntry::getRecordedBy).collect(Collectors.toSet()));
        int in = list.stream().filter(e -> e.getDirection() == FluidDirection.INTAKE).mapToInt(FluidEntry::getAmountMl).sum();
        int out = list.stream().filter(e -> e.getDirection() == FluidDirection.OUTPUT).mapToInt(FluidEntry::getAmountMl).sum();
        return new FluidDay(d, w.from(), w.to(), in, out, in - out, list.stream().map(e -> new FluidView(e.getId().toString(), e.getDirection(),
                e.getKind(), e.getAmountMl(), e.getMeasuredAt(), e.getNote(), names.get(e.getRecordedBy()))).toList());
    }

    @Transactional
    public NoteView addNote(UUID admissionId, String note, String ip) {
        CurrentUser u = CurrentUser.require();
        Admission a = admissions.requireActive(admissionId);
        NursingNote n = notes.save(new NursingNote(u.hospitalId(), a.getId(), note.strip(), u.userId()));
        audit.record(u.hospitalId(), u.userId(), "NURSING_NOTE", "admission", admissionId.toString(), ip);
        return new NoteView(n.getId().toString(), n.getNote(), userDirectory.names(List.of(u.userId())).get(u.userId()), n.getCreatedAt());
    }

    @Transactional(readOnly = true)
    public List<NoteView> notes(UUID admissionId) {
        UUID h = CurrentUser.require().hospitalId();
        admissions.require(admissionId);
        List<NursingNote> list = notes.findTop50ByHospitalIdAndAdmissionIdOrderByCreatedAtDesc(h, admissionId);
        Map<UUID, String> names = userDirectory.names(list.stream().map(NursingNote::getAuthorId).collect(Collectors.toSet()));
        return list.stream().map(n -> new NoteView(n.getId().toString(), n.getNote(), names.get(n.getAuthorId()), n.getCreatedAt())).toList();
    }
}

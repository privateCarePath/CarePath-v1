package eg.wmsolutions.hospital.adt;

import eg.wmsolutions.hospital.audit.AuditService;
import eg.wmsolutions.hospital.common.ConflictException;
import eg.wmsolutions.hospital.common.Counters;
import eg.wmsolutions.hospital.common.FieldException;
import eg.wmsolutions.hospital.common.HospitalClock;
import eg.wmsolutions.hospital.common.NotFoundException;
import eg.wmsolutions.hospital.common.PageResponse;
import eg.wmsolutions.hospital.common.Text;
import eg.wmsolutions.hospital.patients.Patient;
import eg.wmsolutions.hospital.patients.PatientService;
import eg.wmsolutions.hospital.security.CurrentUser;
import java.time.Duration;
import java.time.Instant;
import java.time.Year;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admitting, cancelling and moving inpatients. Every change locks the beds involved, so the bed board
 * can never show two patients in one bed; partial unique indexes in the database are the second guard.
 */
@Service
public class AdmissionService {
    static final Duration CANCEL_WINDOW = Duration.ofHours(24);

    public record AdmitCommand(UUID patientId, UUID bedId, String attendingDoctor, String reason, PayerType payerType,
                               UUID contractId, UUID requestId) {
    }

    public record BedRef(String id, String code, String wardName) {
    }

    public record AdmissionView(String id, String admissionNo, PatientService.PatientView patient, BedRef bed, String attendingDoctor,
                                String reason, PayerType payerType, String contractName, AdmissionStatus status,
                                Instant admittedAt, Instant endedAt) {
    }

    public record TransferView(BedRef from, BedRef to, String reason, Instant at) {
    }

    public record AdmissionDetail(AdmissionView admission, List<TransferView> transfers) {
    }

    private final AdmissionRepository admissions;
    private final AdmissionRequestRepository requests;
    private final BedTransferRepository transfers;
    private final BedRepository beds;
    private final WardRepository wards;
    private final PatientService patients;
    private final Counters counters;
    private final AuditService audit;
    private final eg.wmsolutions.hospital.pricing.ContractService contracts;

    public AdmissionService(AdmissionRepository admissions, AdmissionRequestRepository requests, BedTransferRepository transfers,
                            BedRepository beds, WardRepository wards, PatientService patients, Counters counters, AuditService audit,
                            eg.wmsolutions.hospital.pricing.ContractService contracts) {
        this.admissions = admissions;
        this.requests = requests;
        this.transfers = transfers;
        this.beds = beds;
        this.wards = wards;
        this.patients = patients;
        this.counters = counters;
        this.audit = audit;
        this.contracts = contracts;
    }

    /**
     * Admit a patient to a free bed. Sending the same Idempotency-Key again returns the first result
     * instead of a second admission (a double tap, or a retry after a dropped connection).
     */
    @Transactional
    public AdmissionView admit(AdmitCommand c, String requestKey, String ip) {
        CurrentUser u = CurrentUser.require();
        UUID h = u.hospitalId();
        if (requestKey != null) {
            var earlier = admissions.findByHospitalIdAndRequestKey(h, requestKey);
            if (earlier.isPresent()) {
                return views(List.of(earlier.get())).get(0);
            }
        }
        eg.wmsolutions.hospital.pricing.Contract contract = null;
        if (c.payerType() == PayerType.CONTRACT) {
            if (c.contractId() == null) {
                throw new FieldException("contractId", "اختار الجهة المتعاقدة.");
            }
            contract = contracts.requireUsable(c.contractId());
        }
        Patient patient = patients.require(c.patientId());
        AdmissionRequest request = null;
        if (c.requestId() != null) {
            request = requests.findByIdAndHospitalId(c.requestId(), h).orElseThrow(NotFoundException::new);
            if (request.getStatus() != AdmissionRequestStatus.PENDING) {
                throw new ConflictException("REQUEST_CLOSED", "طلب الدخول ده اتقفل قبل كده.");
            }
            if (!request.getPatientId().equals(patient.getId())) {
                throw new FieldException("requestId", "طلب الدخول ده لمريض تاني.");
            }
        }
        Bed bed = beds.lockByIdAndHospitalId(c.bedId(), h).orElseThrow(NotFoundException::new);
        if (bed.getStatus() != BedStatus.FREE) {
            throw new ConflictException("BED_NOT_FREE", "السرير ده مش فاضي دلوقتي. اختار سرير تاني.");
        }
        if (admissions.existsByHospitalIdAndPatientIdAndStatus(h, patient.getId(), AdmissionStatus.ACTIVE)) {
            throw new ConflictException("PATIENT_ALREADY_ADMITTED", "المريض ده داخل المستشفى فعلاً. لو محتاج يغيّر سريره استخدم النقل.");
        }
        String number = "A" + Year.now(HospitalClock.ZONE) + "-" + String.format("%05d", counters.next(h, "ADMISSION"));
        Admission a = admissions.save(new Admission(h, number, patient.getId(), bed.getId(), c.attendingDoctor().strip(),
                c.reason().strip(), c.payerType(), contract == null ? null : contract.getName(), u.userId(),
                request == null ? null : request.getId(), requestKey));
        if (contract != null) {
            a.assignContract(contract.getId(), contract.getName());
        }
        bed.setStatus(BedStatus.OCCUPIED);
        if (request != null) {
            request.markAdmitted(a.getId(), Instant.now());
        }
        audit.record(h, u.userId(), "ADMITTED", "admission", a.getId().toString(), ip);
        return views(List.of(a)).get(0);
    }

    /** Undo an admission made by mistake, within 24 hours. After that the patient leaves through discharge. */
    @Transactional
    public AdmissionView cancel(UUID id, String reason, String ip) {
        CurrentUser u = CurrentUser.require();
        Admission a = admissions.findByIdAndHospitalId(id, u.hospitalId()).orElseThrow(NotFoundException::new);
        if (!a.isActive()) {
            throw new ConflictException("ADMISSION_CLOSED", "الدخول ده مقفول قبل كده.");
        }
        Instant now = Instant.now();
        if (a.getAdmittedAt().plus(CANCEL_WINDOW).isBefore(now)) {
            throw new ConflictException("CANCEL_WINDOW_PASSED", "إلغاء الدخول متاح أول 24 ساعة بس. بعد كده المريض بيخرج بإجراءات الخروج.");
        }
        Bed bed = beds.lockByIdAndHospitalId(a.getBedId(), u.hospitalId()).orElseThrow(NotFoundException::new);
        bed.setStatus(BedStatus.CLEANING);
        a.cancel(reason.strip(), now);
        audit.record(u.hospitalId(), u.userId(), "ADMISSION_CANCELLED", "admission", id.toString(), ip);
        return views(List.of(a)).get(0);
    }

    /** Move an inpatient to another free bed. The old bed goes to cleaning. */
    @Transactional
    public AdmissionView transfer(UUID id, UUID toBedId, String reason, String ip) {
        CurrentUser u = CurrentUser.require();
        UUID h = u.hospitalId();
        Admission a = admissions.findByIdAndHospitalId(id, h).orElseThrow(NotFoundException::new);
        if (!a.isActive()) {
            throw new ConflictException("ADMISSION_CLOSED", "المريض ده مش داخل المستشفى دلوقتي.");
        }
        UUID fromBedId = a.getBedId();
        if (fromBedId.equals(toBedId)) {
            throw new FieldException("bedId", "المريض في السرير ده فعلاً. اختار سرير تاني.");
        }
        // Lock both beds in a fixed order so two crossing transfers cannot deadlock.
        UUID first = fromBedId.compareTo(toBedId) < 0 ? fromBedId : toBedId;
        UUID second = first.equals(fromBedId) ? toBedId : fromBedId;
        Bed b1 = beds.lockByIdAndHospitalId(first, h).orElseThrow(NotFoundException::new);
        Bed b2 = beds.lockByIdAndHospitalId(second, h).orElseThrow(NotFoundException::new);
        Bed from = b1.getId().equals(fromBedId) ? b1 : b2;
        Bed to = from == b1 ? b2 : b1;
        if (to.getStatus() != BedStatus.FREE) {
            throw new ConflictException("BED_NOT_FREE", "السرير ده مش فاضي دلوقتي. اختار سرير تاني.");
        }
        from.setStatus(BedStatus.CLEANING);
        to.setStatus(BedStatus.OCCUPIED);
        a.moveTo(to.getId());
        transfers.save(new BedTransfer(h, a.getId(), from.getId(), to.getId(), reason.strip(), u.userId()));
        audit.record(h, u.userId(), "BED_TRANSFER", "admission", id.toString(), ip);
        return views(List.of(a)).get(0);
    }

    @Transactional(readOnly = true)
    public PageResponse<AdmissionView> active(int page, int size) {
        UUID h = CurrentUser.require().hospitalId();
        var pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200), Sort.by(Sort.Direction.DESC, "admittedAt"));
        Page<Admission> result = admissions.findByHospitalIdAndStatus(h, AdmissionStatus.ACTIVE, pageable);
        return new PageResponse<>(views(result.getContent()), result.getNumber(), result.getSize(), result.getTotalElements());
    }

    @Transactional(readOnly = true)
    public AdmissionDetail detail(UUID id) {
        UUID h = CurrentUser.require().hospitalId();
        Admission a = admissions.findByIdAndHospitalId(id, h).orElseThrow(NotFoundException::new);
        List<BedTransfer> moves = transfers.findByHospitalIdAndAdmissionIdOrderByTransferredAt(h, id);
        Set<UUID> bedIds = moves.stream().flatMap(m -> java.util.stream.Stream.of(m.getFromBedId(), m.getToBedId())).collect(Collectors.toSet());
        Map<UUID, BedRef> refs = bedRefs(bedIds);
        List<TransferView> history = moves.stream()
                .map(m -> new TransferView(refs.get(m.getFromBedId()), refs.get(m.getToBedId()), m.getReason(), m.getTransferredAt()))
                .toList();
        return new AdmissionDetail(views(List.of(a)).get(0), history);
    }

    /** For other modules: an admission of the caller's hospital, or 404. */
    @Transactional(readOnly = true)
    public Admission require(UUID id) {
        return admissions.findByIdAndHospitalId(id, CurrentUser.require().hospitalId()).orElseThrow(NotFoundException::new);
    }

    /** For other modules: orders, notes and prescriptions are only added while the patient is inside. */
    @Transactional(readOnly = true)
    public Admission requireActive(UUID id) {
        Admission a = require(id);
        if (!a.isActive()) {
            throw new ConflictException("ADMISSION_CLOSED", "المريض ده خرج من المستشفى. مينفعش تضيف عليه طلبات جديدة.");
        }
        return a;
    }

    @Transactional(readOnly = true)
    public Map<UUID, AdmissionView> viewsByIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<Admission> found = admissions.findByHospitalIdAndIdIn(CurrentUser.require().hospitalId(), ids);
        List<AdmissionView> v = views(found);
        Map<UUID, AdmissionView> out = new java.util.HashMap<>();
        for (int i = 0; i < found.size(); i++) {
            out.put(found.get(i).getId(), v.get(i));
        }
        return out;
    }

    /** For billing: active admissions and those discharged after {@code since}. */
    @Transactional(readOnly = true)
    public List<Admission> billable(Instant since) {
        return admissions.billable(CurrentUser.require().hospitalId(), since);
    }

    /** For billing: where each patient stayed, as (from, bed class) segments in time order. */
    @Transactional(readOnly = true)
    public Map<UUID, List<eg.wmsolutions.hospital.billing.BedNights.Segment>> staySegments(Collection<Admission> list) {
        if (list.isEmpty()) {
            return Map.of();
        }
        UUID h = list.iterator().next().getHospitalId();
        List<BedTransfer> moves = transfers.findByHospitalIdAndAdmissionIdInOrderByTransferredAt(h, list.stream().map(Admission::getId).toList());
        Map<UUID, List<BedTransfer>> byAdmission = moves.stream().collect(Collectors.groupingBy(BedTransfer::getAdmissionId));
        java.util.Set<UUID> bedIds = new java.util.HashSet<>();
        list.forEach(a -> bedIds.add(a.getBedId()));
        moves.forEach(m -> { bedIds.add(m.getFromBedId()); bedIds.add(m.getToBedId()); });
        Map<UUID, String> cls = beds.findByHospitalIdAndIdIn(h, bedIds).stream().collect(Collectors.toMap(Bed::getId, Bed::getBedClass));
        Map<UUID, List<eg.wmsolutions.hospital.billing.BedNights.Segment>> out = new java.util.HashMap<>();
        for (Admission a : list) {
            List<BedTransfer> m = byAdmission.getOrDefault(a.getId(), List.of());
            List<eg.wmsolutions.hospital.billing.BedNights.Segment> segs = new ArrayList<>();
            segs.add(new eg.wmsolutions.hospital.billing.BedNights.Segment(a.getAdmittedAt(),
                    cls.get(m.isEmpty() ? a.getBedId() : m.get(0).getFromBedId())));
            for (BedTransfer t : m) {
                segs.add(new eg.wmsolutions.hospital.billing.BedNights.Segment(t.getTransferredAt(), cls.get(t.getToBedId())));
            }
            out.put(a.getId(), segs);
        }
        return out;
    }

    /** Close the admission and send the bed to cleaning. Callers check that discharge is allowed. */
    @Transactional
    public void discharge(UUID admissionId, Instant now) {
        CurrentUser u = CurrentUser.require();
        Admission a = admissions.findByIdAndHospitalId(admissionId, u.hospitalId()).orElseThrow(NotFoundException::new);
        Bed bed = beds.lockByIdAndHospitalId(a.getBedId(), u.hospitalId()).orElseThrow(NotFoundException::new);
        bed.setStatus(BedStatus.CLEANING);
        a.discharge(now);
    }

    /** Patients currently in a ward, by bed. 404 for a ward of another hospital. */
    @Transactional(readOnly = true)
    public List<AdmissionView> activeInWard(UUID wardId) {
        UUID h = CurrentUser.require().hospitalId();
        if (wards.findByHospitalIdAndIdIn(h, List.of(wardId)).isEmpty()) {
            throw new NotFoundException();
        }
        return views(admissions.activeInWard(h, wardId));
    }

    /** Builds views for many admissions with three queries in total, whatever the list size. */
    private List<AdmissionView> views(List<Admission> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<UUID, Patient> people = patients.byIds(list.stream().map(Admission::getPatientId).collect(Collectors.toSet()));
        Map<UUID, BedRef> refs = bedRefs(list.stream().map(Admission::getBedId).collect(Collectors.toSet()));
        List<AdmissionView> out = new ArrayList<>(list.size());
        for (Admission a : list) {
            Patient p = people.get(a.getPatientId());
            out.add(new AdmissionView(a.getId().toString(), a.getAdmissionNo(), p == null ? null : PatientService.PatientView.of(p),
                    refs.get(a.getBedId()), a.getAttendingDoctor(), a.getReason(), a.getPayerType(), a.getContractName(),
                    a.getStatus(), a.getAdmittedAt(), a.getEndedAt()));
        }
        return out;
    }

    private Map<UUID, BedRef> bedRefs(Collection<UUID> bedIds) {
        if (bedIds.isEmpty()) {
            return Map.of();
        }
        UUID h = CurrentUser.require().hospitalId();
        List<Bed> found = beds.findByHospitalIdAndIdIn(h, bedIds);
        Map<UUID, Ward> wardById = wards.findByHospitalIdAndIdIn(h, found.stream().map(Bed::getWardId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(Ward::getId, Function.identity()));
        return found.stream().collect(Collectors.toMap(Bed::getId, b -> {
            Ward w = wardById.get(b.getWardId());
            return new BedRef(b.getId().toString(), b.getCode(), w == null ? null : w.getName());
        }));
    }
}

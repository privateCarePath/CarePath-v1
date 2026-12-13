package eg.wmsolutions.hospital.adt;

import eg.wmsolutions.hospital.audit.AuditService;
import eg.wmsolutions.hospital.common.ConflictException;
import eg.wmsolutions.hospital.common.NotFoundException;
import eg.wmsolutions.hospital.common.PageResponse;
import eg.wmsolutions.hospital.common.Text;
import eg.wmsolutions.hospital.identity.Department;
import eg.wmsolutions.hospital.patients.Patient;
import eg.wmsolutions.hospital.patients.PatientService;
import eg.wmsolutions.hospital.security.CurrentUser;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdmissionRequestService {
    public record RequestView(String id, PatientService.PatientView patient, Department requestedDepartment, String requestingDoctor,
                              String reason, AdmissionRequestStatus status, Instant createdAt) {
    }

    private final AdmissionRequestRepository requests;
    private final AdmissionRepository admissions;
    private final PatientService patients;
    private final AuditService audit;

    public AdmissionRequestService(AdmissionRequestRepository requests, AdmissionRepository admissions, PatientService patients,
                                   AuditService audit) {
        this.requests = requests;
        this.admissions = admissions;
        this.patients = patients;
        this.audit = audit;
    }

    @Transactional
    public RequestView create(UUID patientId, String reason, String requestingDoctor, String ip) {
        CurrentUser u = CurrentUser.require();
        UUID h = u.hospitalId();
        Patient p = patients.require(patientId);
        if (admissions.existsByHospitalIdAndPatientIdAndStatus(h, p.getId(), AdmissionStatus.ACTIVE)) {
            throw new ConflictException("PATIENT_ALREADY_ADMITTED", "المريض ده داخل المستشفى فعلاً.");
        }
        if (requests.existsByHospitalIdAndPatientIdAndStatus(h, p.getId(), AdmissionRequestStatus.PENDING)) {
            throw new ConflictException("REQUEST_EXISTS", "فيه طلب دخول مفتوح للمريض ده مستني الاستقبال.");
        }
        AdmissionRequest r = requests.save(new AdmissionRequest(h, p.getId(), u.userId(), u.department(), reason.strip(),
                Text.clean(requestingDoctor)));
        audit.record(h, u.userId(), "ADMISSION_REQUESTED", "admission_request", r.getId().toString(), ip);
        return view(r, p);
    }

    @Transactional(readOnly = true)
    public PageResponse<RequestView> pending(int page, int size) {
        UUID h = CurrentUser.require().hospitalId();
        Page<AdmissionRequest> result = requests.findByHospitalIdAndStatus(h, AdmissionRequestStatus.PENDING,
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100), Sort.by("createdAt")));
        Map<UUID, Patient> people = patients.byIds(result.getContent().stream().map(AdmissionRequest::getPatientId).collect(Collectors.toSet()));
        return new PageResponse<>(result.getContent().stream().map(r -> view(r, people.get(r.getPatientId()))).toList(),
                result.getNumber(), result.getSize(), result.getTotalElements());
    }

    @Transactional
    public RequestView cancel(UUID id, String ip) {
        CurrentUser u = CurrentUser.require();
        AdmissionRequest r = requests.findByIdAndHospitalId(id, u.hospitalId()).orElseThrow(NotFoundException::new);
        if (r.getStatus() != AdmissionRequestStatus.PENDING) {
            throw new ConflictException("REQUEST_CLOSED", "طلب الدخول ده اتقفل قبل كده.");
        }
        r.cancel(Instant.now());
        audit.record(u.hospitalId(), u.userId(), "ADMISSION_REQUEST_CANCELLED", "admission_request", id.toString(), ip);
        return view(r, patients.require(r.getPatientId()));
    }

    private static RequestView view(AdmissionRequest r, Patient p) {
        return new RequestView(r.getId().toString(), p == null ? null : PatientService.PatientView.of(p), r.getRequestedDepartment(),
                r.getRequestingDoctor(), r.getReason(), r.getStatus(), r.getCreatedAt());
    }
}

package eg.wmsolutions.hospital.patients;

import eg.wmsolutions.hospital.audit.AuditService;
import eg.wmsolutions.hospital.common.ConflictException;
import eg.wmsolutions.hospital.common.Counters;
import eg.wmsolutions.hospital.common.HospitalClock;
import eg.wmsolutions.hospital.common.NotFoundException;
import eg.wmsolutions.hospital.common.PageResponse;
import eg.wmsolutions.hospital.common.Text;
import eg.wmsolutions.hospital.security.CurrentUser;
import java.time.LocalDate;
import java.time.Period;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PatientService {
    public record NewPatient(String fullName, String nationalId, LocalDate birthDate, Gender gender, String phone) {
    }

    /** National id is shown masked: staff confirm identity by the last digits, the full number stays in the database. */
    public record PatientView(String id, String mrn, String fullName, String nationalIdMasked, LocalDate birthDate, Integer age,
                              Gender gender, String phone) {
        public static PatientView of(Patient p) {
            String nid = p.getNationalId();
            Integer age = p.getBirthDate() == null ? null : Period.between(p.getBirthDate(), LocalDate.now(HospitalClock.ZONE)).getYears();
            return new PatientView(p.getId().toString(), p.getMrn(), p.getFullName(),
                    nid == null ? null : "••••••••••" + nid.substring(nid.length() - 4),
                    p.getBirthDate(), age, p.getGender(), p.getPhone());
        }
    }

    private final PatientRepository patients;
    private final Counters counters;
    private final AuditService audit;

    public PatientService(PatientRepository patients, Counters counters, AuditService audit) {
        this.patients = patients;
        this.counters = counters;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public PageResponse<PatientView> search(String query, int page, int size) {
        UUID h = CurrentUser.require().hospitalId();
        String q = Text.latinDigits(Text.clean(query));
        if (q == null || q.length() < 2) {
            return new PageResponse<>(java.util.List.of(), 0, size, 0);
        }
        var pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 50), Sort.by("fullName"));
        return PageResponse.of(patients.search(h, Text.likeEscape(q), q, pageable), PatientView::of);
    }

    @Transactional
    public PatientView create(NewPatient in, String ip) {
        CurrentUser u = CurrentUser.require();
        String nationalId = Text.latinDigits(Text.clean(in.nationalId()));
        if (nationalId != null) {
            patients.findByHospitalIdAndNationalId(u.hospitalId(), nationalId).ifPresent(existing -> {
                throw new ConflictException("PATIENT_EXISTS",
                        "فيه مريض متسجل بنفس الرقم القومي، رقم ملفه " + existing.getMrn() + ". دوّر عليه واختاره.");
            });
        }
        String mrn = String.valueOf(counters.next(u.hospitalId(), "MRN"));
        Patient p = patients.save(new Patient(u.hospitalId(), mrn, in.fullName().strip().replaceAll("\\s+", " "), nationalId,
                in.birthDate(), in.gender(), Text.latinDigits(Text.clean(in.phone())), u.userId()));
        audit.record(u.hospitalId(), u.userId(), "PATIENT_CREATED", "patient", p.getId().toString(), ip);
        return PatientView.of(p);
    }

    /** For other modules: a patient of the caller's hospital, or 404. */
    @Transactional(readOnly = true)
    public Patient require(UUID id) {
        return patients.findByIdAndHospitalId(id, CurrentUser.require().hospitalId()).orElseThrow(NotFoundException::new);
    }

    @Transactional(readOnly = true)
    public Map<UUID, Patient> byIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return patients.findByHospitalIdAndIdIn(CurrentUser.require().hospitalId(), ids).stream()
                .collect(Collectors.toMap(Patient::getId, Function.identity()));
    }
}

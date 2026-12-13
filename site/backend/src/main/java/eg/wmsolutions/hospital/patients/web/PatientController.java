package eg.wmsolutions.hospital.patients.web;

import eg.wmsolutions.hospital.common.PageResponse;
import eg.wmsolutions.hospital.patients.Gender;
import eg.wmsolutions.hospital.patients.PatientService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/patients")
public class PatientController {
    public record CreatePatientRequest(
            @NotBlank @Size(min = 3, max = 200) String fullName,
            @Pattern(regexp = "^[23][0-9]{13}$") String nationalId,
            @Past LocalDate birthDate,
            @NotNull Gender gender,
            @Pattern(regexp = "^01[0125][0-9]{8}$") String phone) {
    }

    private final PatientService patients;

    public PatientController(PatientService patients) {
        this.patients = patients;
    }

    @GetMapping
    @PreAuthorize("@perm.can(authentication, 'ADT', 'VIEW') or @perm.can(authentication, 'ADMISSION_REQUEST', 'EDIT')")
    public PageResponse<PatientService.PatientView> search(@RequestParam(defaultValue = "") String q,
                                                           @RequestParam(defaultValue = "0") int page,
                                                           @RequestParam(defaultValue = "20") int size) {
        if (q.length() > 100) {
            throw new IllegalArgumentException("query too long");
        }
        return patients.search(q, page, size);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'ADT', 'EDIT') or @perm.can(authentication, 'ADMISSION_REQUEST', 'EDIT')")
    public PatientService.PatientView create(@Valid @RequestBody CreatePatientRequest body, HttpServletRequest req) {
        return patients.create(new PatientService.NewPatient(body.fullName(), body.nationalId(), body.birthDate(), body.gender(), body.phone()),
                req.getRemoteAddr());
    }
}

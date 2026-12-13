package eg.wmsolutions.hospital.adt.web;

import eg.wmsolutions.hospital.adt.AdmissionRequestService;
import eg.wmsolutions.hospital.common.PageResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Clinic → reception handoff: "this patient needs to be admitted". */
@RestController
@RequestMapping("/api/v1/admission-requests")
public class AdmissionRequestController {
    public record CreateRequest(@NotNull UUID patientId, @NotBlank @Size(min = 3, max = 500) String reason,
                                @Size(max = 200) String requestingDoctor) {
    }

    private final AdmissionRequestService service;

    public AdmissionRequestController(AdmissionRequestService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("@perm.can(authentication, 'ADMISSION_REQUEST', 'VIEW') or @perm.can(authentication, 'ADT', 'EDIT')")
    public PageResponse<AdmissionRequestService.RequestView> pending(@RequestParam(defaultValue = "0") int page,
                                                                     @RequestParam(defaultValue = "50") int size) {
        return service.pending(page, size);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'ADMISSION_REQUEST', 'EDIT')")
    public AdmissionRequestService.RequestView create(@Valid @RequestBody CreateRequest body, HttpServletRequest req) {
        return service.create(body.patientId(), body.reason(), body.requestingDoctor(), req.getRemoteAddr());
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("@perm.can(authentication, 'ADMISSION_REQUEST', 'EDIT') or @perm.can(authentication, 'ADT', 'EDIT')")
    public AdmissionRequestService.RequestView cancel(@PathVariable UUID id, HttpServletRequest req) {
        return service.cancel(id, req.getRemoteAddr());
    }
}

package eg.wmsolutions.hospital.adt.web;

import eg.wmsolutions.hospital.adt.AdmissionService;
import eg.wmsolutions.hospital.adt.PayerType;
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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admissions")
public class AdmissionController {
    public record AdmitRequest(
            @NotNull UUID patientId,
            @NotNull UUID bedId,
            @NotBlank @Size(max = 200) String attendingDoctor,
            @NotBlank @Size(max = 500) String reason,
            @NotNull PayerType payerType,
            @Size(max = 200) String contractName,
            UUID requestId) {
    }

    public record CancelRequest(@NotBlank @Size(min = 3, max = 500) String reason) {
    }

    public record TransferRequest(@NotNull UUID bedId, @NotBlank @Size(min = 3, max = 500) String reason) {
    }

    private final AdmissionService service;

    public AdmissionController(AdmissionService service) {
        this.service = service;
    }

    /** Current inpatients, newest first. */
    @GetMapping
    @PreAuthorize("@perm.can(authentication, 'ADT', 'VIEW') or @perm.can(authentication, 'TRANSFER', 'VIEW')")
    public PageResponse<AdmissionService.AdmissionView> active(@RequestParam(defaultValue = "0") int page,
                                                               @RequestParam(defaultValue = "50") int size) {
        return service.active(page, size);
    }

    @GetMapping("/{id}")
    @PreAuthorize("@perm.can(authentication, 'ADT', 'VIEW') or @perm.can(authentication, 'BEDS', 'VIEW')")
    public AdmissionService.AdmissionDetail detail(@PathVariable UUID id) {
        return service.detail(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'ADT', 'EDIT')")
    public AdmissionService.AdmissionView admit(@Valid @RequestBody AdmitRequest body,
                                                @RequestHeader(name = "Idempotency-Key", required = false) String key,
                                                HttpServletRequest req) {
        if (key != null && (key.isBlank() || key.length() > 64)) {
            throw new IllegalArgumentException("bad Idempotency-Key");
        }
        return service.admit(new AdmissionService.AdmitCommand(body.patientId(), body.bedId(), body.attendingDoctor(), body.reason(),
                body.payerType(), body.contractName(), body.requestId()), key, req.getRemoteAddr());
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("@perm.can(authentication, 'ADT', 'EDIT')")
    public AdmissionService.AdmissionView cancel(@PathVariable UUID id, @Valid @RequestBody CancelRequest body, HttpServletRequest req) {
        return service.cancel(id, body.reason(), req.getRemoteAddr());
    }

    @PostMapping("/{id}/transfers")
    @PreAuthorize("@perm.can(authentication, 'TRANSFER', 'EDIT')")
    public AdmissionService.AdmissionView transfer(@PathVariable UUID id, @Valid @RequestBody TransferRequest body, HttpServletRequest req) {
        return service.transfer(id, body.bedId(), body.reason(), req.getRemoteAddr());
    }
}

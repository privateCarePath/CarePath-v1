package eg.wmsolutions.hospital.operations.web;

import eg.wmsolutions.hospital.operations.OperationsService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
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

/** OPERATIONS: VIEW reads the schedule; EDIT books, starts, finishes and postpones; APPROVE signs reports. Times are Cairo local. */
@RestController
@RequestMapping("/api/v1/operations")
public class OperationsController {
    public record Book(@NotNull UUID admissionId, @NotNull UUID procedureId, @NotNull UUID roomId, @NotBlank @Size(max = 120) String surgeon,
                       @Size(max = 120) String anesthetist, @NotNull LocalDateTime startsAt, @Min(15) @Max(720) int minutes,
                       boolean surgeryConsent, boolean anesthesiaConsent) {
    }

    public record Consents(boolean surgeryConsent, boolean anesthesiaConsent) {
    }

    public record Postpone(@NotBlank @Size(max = 300) String reason, LocalDateTime newStartsAt) {
    }

    public record Report(@NotBlank @Size(max = 300) String preDiagnosis, @NotBlank @Size(max = 300) String postDiagnosis,
                         @NotBlank @Size(max = 5000) String steps, @Size(max = 2000) String complications) {
    }

    private final OperationsService service;

    public OperationsController(OperationsService service) {
        this.service = service;
    }

    @GetMapping("/rooms")
    @PreAuthorize("@perm.can(authentication, 'OPERATIONS', 'VIEW')")
    public List<OperationsService.RoomView> rooms() {
        return service.rooms();
    }

    @GetMapping("/procedures")
    @PreAuthorize("@perm.can(authentication, 'OPERATIONS', 'VIEW')")
    public List<OperationsService.ProcedureView> procedures() {
        return service.procedures();
    }

    @GetMapping
    @PreAuthorize("@perm.can(authentication, 'OPERATIONS', 'VIEW')")
    public List<OperationsService.SurgeryView> day(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.day(date);
    }

    @GetMapping("/postponed")
    @PreAuthorize("@perm.can(authentication, 'OPERATIONS', 'VIEW')")
    public List<OperationsService.SurgeryView> postponed() {
        return service.postponed();
    }

    @GetMapping("/{id}")
    @PreAuthorize("@perm.can(authentication, 'OPERATIONS', 'VIEW')")
    public OperationsService.SurgeryDetail detail(@PathVariable UUID id) {
        return service.detail(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'OPERATIONS', 'EDIT')")
    public OperationsService.SurgeryView book(@Valid @RequestBody Book b, @RequestHeader(name = "Idempotency-Key", required = false) String key,
                                              HttpServletRequest req) {
        if (key != null && (key.isBlank() || key.length() > 64)) {
            throw new IllegalArgumentException("bad Idempotency-Key");
        }
        return service.book(new OperationsService.BookCommand(b.admissionId(), b.procedureId(), b.roomId(), b.surgeon(), b.anesthetist(),
                b.startsAt(), b.minutes(), b.surgeryConsent(), b.anesthesiaConsent()), key, req.getRemoteAddr());
    }

    @PostMapping("/{id}/consents")
    @PreAuthorize("@perm.can(authentication, 'OPERATIONS', 'EDIT')")
    public OperationsService.SurgeryView consents(@PathVariable UUID id, @RequestBody Consents b, HttpServletRequest req) {
        return service.consents(id, b.surgeryConsent(), b.anesthesiaConsent(), req.getRemoteAddr());
    }

    @PostMapping("/{id}/start")
    @PreAuthorize("@perm.can(authentication, 'OPERATIONS', 'EDIT')")
    public OperationsService.SurgeryView start(@PathVariable UUID id, HttpServletRequest req) {
        return service.start(id, req.getRemoteAddr());
    }

    @PostMapping("/{id}/finish")
    @PreAuthorize("@perm.can(authentication, 'OPERATIONS', 'EDIT')")
    public OperationsService.SurgeryView finish(@PathVariable UUID id, HttpServletRequest req) {
        return service.finish(id, req.getRemoteAddr());
    }

    @PostMapping("/{id}/postpone")
    @PreAuthorize("@perm.can(authentication, 'OPERATIONS', 'EDIT')")
    public OperationsService.SurgeryView postpone(@PathVariable UUID id, @Valid @RequestBody Postpone b, HttpServletRequest req) {
        return service.postpone(id, b.reason(), b.newStartsAt(), req.getRemoteAddr());
    }

    @PostMapping("/{id}/reports")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'OPERATIONS', 'APPROVE')")
    public OperationsService.SurgeryDetail report(@PathVariable UUID id, @Valid @RequestBody Report b, HttpServletRequest req) {
        return service.report(id, new OperationsService.ReportInput(b.preDiagnosis(), b.postDiagnosis(), b.steps(), b.complications()),
                req.getRemoteAddr());
    }
}

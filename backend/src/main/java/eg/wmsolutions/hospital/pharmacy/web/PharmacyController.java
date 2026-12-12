package eg.wmsolutions.hospital.pharmacy.web;

import eg.wmsolutions.hospital.pharmacy.PharmacyService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** PHARMACY: VIEW reads; EDIT (wards) requests medicines and sends returns; APPROVE (the pharmacy) dispenses, receives and keeps stock. */
@RestController
@RequestMapping("/api/v1")
public class PharmacyController {
    public record Receive(@NotBlank @Size(max = 40) String batchNo, @NotNull LocalDate expiryDate, @Min(1) @Max(100000) int quantity,
                          @Size(max = 120) String supplier) {
    }

    public record Adjust(@Min(0) @Max(100000) int quantity, @NotBlank @Size(max = 300) String reason) {
    }

    public record RequestLine(@NotNull UUID prescriptionId, @Min(0) @Max(200) int quantity) {
    }

    public record NewRequest(@NotEmpty @Size(max = 50) List<@Valid RequestLine> lines, @Size(max = 300) String note) {
    }

    public record DispenseLine(@NotNull UUID lineId, @Min(0) @Max(200) int quantity) {
    }

    public record Dispense(@NotEmpty @Size(max = 50) List<@Valid DispenseLine> lines) {
    }

    public record Return(@Min(1) @Max(200) int quantity, @Size(max = 300) String reason) {
    }

    private final PharmacyService service;

    public PharmacyController(PharmacyService service) {
        this.service = service;
    }

    @GetMapping("/pharmacy/drugs")
    @PreAuthorize("@perm.can(authentication, 'PHARMACY', 'VIEW') or @perm.can(authentication, 'ROUND', 'EDIT')")
    public List<PharmacyService.DrugView> drugs() {
        return service.formulary();
    }

    @GetMapping("/pharmacy/stock")
    @PreAuthorize("@perm.can(authentication, 'PHARMACY', 'VIEW')")
    public List<PharmacyService.StockRow> stock() {
        return service.stock();
    }

    @PostMapping("/pharmacy/drugs/{id}/batches")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'PHARMACY', 'APPROVE')")
    public PharmacyService.BatchView receive(@PathVariable UUID id, @Valid @RequestBody Receive b, HttpServletRequest req) {
        return service.receive(id, b.batchNo(), b.expiryDate(), b.quantity(), b.supplier(), req.getRemoteAddr());
    }

    @PostMapping("/pharmacy/batches/{id}/adjust")
    @PreAuthorize("@perm.can(authentication, 'PHARMACY', 'APPROVE')")
    public ResponseEntity<Void> adjust(@PathVariable UUID id, @Valid @RequestBody Adjust b, HttpServletRequest req) {
        service.adjust(id, b.quantity(), b.reason(), req.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/admissions/{id}/dispense-proposal")
    @PreAuthorize("@perm.can(authentication, 'PHARMACY', 'EDIT')")
    public PharmacyService.Proposal proposal(@PathVariable UUID id) {
        return service.proposal(id);
    }

    @PostMapping("/admissions/{id}/dispense-requests")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'PHARMACY', 'EDIT')")
    public PharmacyService.RequestDetail request(@PathVariable UUID id, @Valid @RequestBody NewRequest b,
                                                 @RequestHeader(name = "Idempotency-Key", required = false) String key, HttpServletRequest req) {
        if (key != null && (key.isBlank() || key.length() > 64)) {
            throw new IllegalArgumentException("bad Idempotency-Key");
        }
        return service.createRequest(id, b.lines().stream().map(l -> new PharmacyService.LineInput(l.prescriptionId(), l.quantity())).toList(),
                b.note(), key, req.getRemoteAddr());
    }

    @GetMapping("/admissions/{id}/dispensed")
    @PreAuthorize("@perm.can(authentication, 'PHARMACY', 'EDIT')")
    public List<PharmacyService.DispensedLine> dispensed(@PathVariable UUID id) {
        return service.dispensed(id);
    }

    @GetMapping("/pharmacy/requests")
    @PreAuthorize("@perm.can(authentication, 'PHARMACY', 'VIEW')")
    public List<PharmacyService.RequestRow> queue() {
        return service.queue();
    }

    @GetMapping("/pharmacy/requests/{id}")
    @PreAuthorize("@perm.can(authentication, 'PHARMACY', 'VIEW')")
    public PharmacyService.RequestDetail detail(@PathVariable UUID id) {
        return service.detail(id);
    }

    @PostMapping("/pharmacy/requests/{id}/dispense")
    @PreAuthorize("@perm.can(authentication, 'PHARMACY', 'APPROVE')")
    public PharmacyService.RequestDetail dispense(@PathVariable UUID id, @Valid @RequestBody Dispense b, HttpServletRequest req) {
        return service.dispense(id, b.lines().stream().map(l -> new PharmacyService.DispenseInput(l.lineId(), l.quantity())).toList(),
                req.getRemoteAddr());
    }

    @PostMapping("/pharmacy/requests/{id}/cancel")
    @PreAuthorize("@perm.can(authentication, 'PHARMACY', 'EDIT')")
    public ResponseEntity<Void> cancel(@PathVariable UUID id, HttpServletRequest req) {
        service.cancelRequest(id, req.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/pharmacy/lines/{id}/returns")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'PHARMACY', 'EDIT')")
    public void requestReturn(@PathVariable UUID id, @Valid @RequestBody Return b, HttpServletRequest req) {
        service.requestReturn(id, b.quantity(), b.reason(), req.getRemoteAddr());
    }

    @GetMapping("/pharmacy/returns")
    @PreAuthorize("@perm.can(authentication, 'PHARMACY', 'VIEW')")
    public List<PharmacyService.ReturnView> returns() {
        return service.pendingReturns();
    }

    @PostMapping("/pharmacy/returns/{id}/receive")
    @PreAuthorize("@perm.can(authentication, 'PHARMACY', 'APPROVE')")
    public ResponseEntity<Void> receiveReturn(@PathVariable UUID id, HttpServletRequest req) {
        service.receiveReturn(id, req.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }
}

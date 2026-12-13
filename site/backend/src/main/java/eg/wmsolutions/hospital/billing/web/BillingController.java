package eg.wmsolutions.hospital.billing.web;

import eg.wmsolutions.hospital.billing.BillingService;
import eg.wmsolutions.hospital.billing.DiscountKind;
import eg.wmsolutions.hospital.billing.PaymentMethod;
import eg.wmsolutions.hospital.billing.PaymentType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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

/** Patient account (ACCOUNT) and payments (PAYMENTS). */
@RestController
@RequestMapping("/api/v1")
public class BillingController {
    public record NewCharge(@NotBlank @Size(max = 200) String description, @Min(1) @Max(1000) int quantity,
                            @NotNull @DecimalMin("0.00") @DecimalMax("1000000.00") @Digits(integer = 9, fraction = 2) BigDecimal unitPrice,
                            boolean patientOnly) {
    }

    public record Reason(@NotBlank @Size(min = 3, max = 300) String reason) {
    }

    public record NewPayment(@NotNull PaymentType type, @NotNull PaymentMethod method,
                             @NotNull @DecimalMin("0.01") @DecimalMax("10000000.00") @Digits(integer = 9, fraction = 2) BigDecimal amount,
                             @Size(max = 100) String reference, @Size(max = 300) String note) {
    }

    public record NewDiscount(@NotNull DiscountKind kind,
                              @NotNull @DecimalMin("0.01") @DecimalMax("10000000.00") @Digits(integer = 9, fraction = 2) BigDecimal value,
                              @NotBlank @Size(min = 3, max = 300) String reason) {
    }

    private final BillingService billing;

    public BillingController(BillingService billing) {
        this.billing = billing;
    }

    @GetMapping("/accounts")
    @PreAuthorize("@perm.can(authentication, 'ACCOUNT', 'VIEW') or @perm.can(authentication, 'PAYMENTS', 'EDIT')")
    public List<BillingService.AccountRow> accounts() {
        return billing.accounts();
    }

    @GetMapping("/admissions/{id}/account")
    @PreAuthorize("@perm.can(authentication, 'ACCOUNT', 'VIEW') or @perm.can(authentication, 'PAYMENTS', 'EDIT')")
    public BillingService.Account account(@PathVariable UUID id) {
        return billing.account(id);
    }

    @PostMapping("/admissions/{id}/charges")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'ACCOUNT', 'EDIT')")
    public BillingService.ChargeView addCharge(@PathVariable UUID id, @Valid @RequestBody NewCharge b, HttpServletRequest req) {
        return billing.addCharge(id, b.description(), b.quantity(), b.unitPrice(), b.patientOnly(), req.getRemoteAddr());
    }

    @PostMapping("/charges/{id}/void")
    @PreAuthorize("@perm.can(authentication, 'PAYMENTS', 'APPROVE')")
    public ResponseEntity<Void> voidCharge(@PathVariable UUID id, @Valid @RequestBody Reason b, HttpServletRequest req) {
        billing.voidCharge(id, b.reason(), req.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/admissions/{id}/payments")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'PAYMENTS', 'EDIT')")
    public BillingService.PaymentView pay(@PathVariable UUID id, @Valid @RequestBody NewPayment b,
                                          @RequestHeader(name = "Idempotency-Key", required = false) String key, HttpServletRequest req) {
        if (key != null && (key.isBlank() || key.length() > 64)) {
            throw new IllegalArgumentException("bad Idempotency-Key");
        }
        return billing.pay(id, b.type(), b.method(), b.amount(), b.reference(), b.note(), key, req.getRemoteAddr());
    }

    @PostMapping("/payments/{id}/void")
    @PreAuthorize("@perm.can(authentication, 'PAYMENTS', 'APPROVE')")
    public ResponseEntity<Void> voidPayment(@PathVariable UUID id, @Valid @RequestBody Reason b, HttpServletRequest req) {
        billing.voidPayment(id, b.reason(), req.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/admissions/{id}/discounts")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'PAYMENTS', 'EDIT')")
    public BillingService.DiscountView discount(@PathVariable UUID id, @Valid @RequestBody NewDiscount b, HttpServletRequest req) {
        return billing.requestDiscount(id, b.kind(), b.value(), b.reason(), req.getRemoteAddr());
    }

    @GetMapping("/discounts/pending")
    @PreAuthorize("@perm.can(authentication, 'PAYMENTS', 'APPROVE')")
    public List<BillingService.DiscountView> pendingDiscounts() {
        return billing.pendingDiscounts();
    }

    @PostMapping("/discounts/{id}/approve")
    @PreAuthorize("@perm.can(authentication, 'PAYMENTS', 'APPROVE')")
    public ResponseEntity<Void> approve(@PathVariable UUID id, HttpServletRequest req) {
        billing.decideDiscount(id, true, req.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/discounts/{id}/reject")
    @PreAuthorize("@perm.can(authentication, 'PAYMENTS', 'APPROVE')")
    public ResponseEntity<Void> reject(@PathVariable UUID id, HttpServletRequest req) {
        billing.decideDiscount(id, false, req.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/cashier/day")
    @PreAuthorize("@perm.can(authentication, 'PAYMENTS', 'VIEW') or @perm.can(authentication, 'PAYMENTS', 'EDIT')")
    public BillingService.CashierDay cashierDay(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return billing.cashierDay(date);
    }
}

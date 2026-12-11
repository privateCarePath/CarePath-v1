package eg.wmsolutions.hospital.pricing.web;

import eg.wmsolutions.hospital.adt.Admission;
import eg.wmsolutions.hospital.adt.AdmissionService;
import eg.wmsolutions.hospital.clinical.CatalogService;
import eg.wmsolutions.hospital.clinical.ServiceItem;
import eg.wmsolutions.hospital.pricing.ContractService;
import eg.wmsolutions.hospital.pricing.ItemType;
import eg.wmsolutions.hospital.pricing.PayerKind;
import eg.wmsolutions.hospital.pricing.PricingService;
import eg.wmsolutions.hospital.pricing.Terms;
import eg.wmsolutions.hospital.security.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Price lists (PRICE_LISTS), contracts and claims (CONTRACTS), and the price preview used when ordering. */
@RestController
@RequestMapping("/api/v1")
public class PricingController {
    public record NewList(@NotBlank @Size(max = 100) String name) {
    }

    public record LineEntry(@NotNull ItemType itemType, @NotBlank @Size(max = 32) String itemKey,
                            @NotNull @DecimalMin("0.00") @DecimalMax("10000000.00") @Digits(integer = 9, fraction = 2) BigDecimal price) {
    }

    public record NewVersion(@NotNull LocalDate validFrom, @Size(max = 300) String note, @NotEmpty @Size(max = 2000) List<@Valid LineEntry> lines) {
    }

    public record ItemRefEntry(@NotNull ItemType itemType, @NotBlank @Size(max = 32) String itemKey) {
    }

    public record ContractEntry(@NotBlank @Size(max = 150) String name, @NotNull PayerKind payerKind, @NotNull UUID priceListId,
                                @NotNull @DecimalMin("0.00") @DecimalMax("100.00") BigDecimal coveragePercent,
                                @NotNull @DecimalMin("0.00") @DecimalMax("100.00") BigDecimal discountPercent,
                                @DecimalMin("0.01") @DecimalMax("100000000.00") BigDecimal maxPerAdmission,
                                @NotNull LocalDate validFrom, LocalDate validTo, boolean active, @Size(max = 500) String note,
                                @Size(max = 200) List<@Valid ItemRefEntry> exclusions) {
        ContractService.TermsInput toInput() {
            return new ContractService.TermsInput(name, payerKind, priceListId, coveragePercent, discountPercent, maxPerAdmission, validFrom,
                    validTo, active, note, exclusions == null ? List.of()
                    : exclusions.stream().map(e -> new ContractService.ItemRef(e.itemType(), e.itemKey())).toList());
        }
    }

    public record Settle(@NotNull @DecimalMin("0.00") @Digits(integer = 9, fraction = 2) BigDecimal amount, @Size(max = 100) String reference) {
    }

    public record QuoteRequest(@NotNull UUID admissionId, @NotEmpty @Size(max = 30) List<@NotNull UUID> serviceIds) {
    }

    public record QuoteLine(String serviceId, String nameAr, BigDecimal price, BigDecimal contractDiscount, BigDecimal payer, BigDecimal patient,
                            boolean excluded) {
    }

    public record Quote(String contractName, List<QuoteLine> lines, BigDecimal patientTotal, BigDecimal payerTotal) {
    }

    private final PricingService pricing;
    private final ContractService contracts;
    private final AdmissionService admissions;
    private final CatalogService catalog;

    public PricingController(PricingService pricing, ContractService contracts, AdmissionService admissions, CatalogService catalog) {
        this.pricing = pricing;
        this.contracts = contracts;
        this.admissions = admissions;
        this.catalog = catalog;
    }

    // ---- price lists ----
    @GetMapping("/price-lists")
    @PreAuthorize("@perm.can(authentication, 'PRICE_LISTS', 'VIEW') or @perm.can(authentication, 'CONTRACTS', 'EDIT')")
    public List<PricingService.ListView> lists() {
        return pricing.lists();
    }

    @GetMapping("/price-lists/{id}")
    @PreAuthorize("@perm.can(authentication, 'PRICE_LISTS', 'VIEW')")
    public PricingService.ListDetail list(@PathVariable UUID id, @RequestParam(required = false) UUID version) {
        return pricing.detail(id, version);
    }

    @PostMapping("/price-lists")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'PRICE_LISTS', 'EDIT')")
    public PricingService.ListView createList(@Valid @RequestBody NewList b, HttpServletRequest req) {
        return pricing.createList(b.name(), req.getRemoteAddr());
    }

    @PostMapping("/price-lists/{id}/versions")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'PRICE_LISTS', 'EDIT')")
    public PricingService.VersionView newVersion(@PathVariable UUID id, @Valid @RequestBody NewVersion b, HttpServletRequest req) {
        return pricing.newVersion(id, b.validFrom(), b.note(),
                b.lines().stream().map(l -> new PricingService.LineInput(l.itemType(), l.itemKey(), l.price())).toList(), req.getRemoteAddr());
    }

    @PostMapping("/price-list-versions/{id}/approve")
    @PreAuthorize("@perm.can(authentication, 'PRICE_LISTS', 'APPROVE')")
    public ResponseEntity<Void> approveVersion(@PathVariable UUID id, HttpServletRequest req) {
        pricing.decide(id, true, req.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/price-list-versions/{id}/reject")
    @PreAuthorize("@perm.can(authentication, 'PRICE_LISTS', 'APPROVE')")
    public ResponseEntity<Void> rejectVersion(@PathVariable UUID id, HttpServletRequest req) {
        pricing.decide(id, false, req.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }

    // ---- contracts ----
    @GetMapping("/contracts")
    @PreAuthorize("@perm.can(authentication, 'CONTRACTS', 'VIEW') or @perm.can(authentication, 'ADT', 'EDIT')")
    public List<ContractService.ContractView> contracts() {
        return contracts.list();
    }

    @GetMapping("/contracts/{id}")
    @PreAuthorize("@perm.can(authentication, 'CONTRACTS', 'VIEW')")
    public ContractService.ContractView contract(@PathVariable UUID id) {
        return contracts.get(id);
    }

    @PostMapping("/contracts")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'CONTRACTS', 'EDIT')")
    public ContractService.ContractView create(@Valid @RequestBody ContractEntry b, HttpServletRequest req) {
        return contracts.create(b.toInput(), req.getRemoteAddr());
    }

    @PutMapping("/contracts/{id}")
    @PreAuthorize("@perm.can(authentication, 'CONTRACTS', 'EDIT')")
    public ContractService.ContractView update(@PathVariable UUID id, @Valid @RequestBody ContractEntry b, HttpServletRequest req) {
        return contracts.update(id, b.toInput(), req.getRemoteAddr());
    }

    @GetMapping("/claims")
    @PreAuthorize("@perm.can(authentication, 'CONTRACTS', 'APPROVE')")
    public List<ContractService.ClaimView> claims() {
        return contracts.claims();
    }

    @PostMapping("/claims/{id}/settle")
    @PreAuthorize("@perm.can(authentication, 'CONTRACTS', 'APPROVE')")
    public ResponseEntity<Void> settle(@PathVariable UUID id, @Valid @RequestBody Settle b, HttpServletRequest req) {
        contracts.settle(id, b.amount(), b.reference(), req.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }

    // ---- price preview while ordering ----
    @PostMapping("/pricing/quote")
    @PreAuthorize("@perm.can(authentication, 'ORDERS', 'EDIT') or @perm.can(authentication, 'CONTRACTS', 'VIEW')")
    public Quote quote(@Valid @RequestBody QuoteRequest b) {
        UUID h = CurrentUser.require().hospitalId();
        Admission a = admissions.require(b.admissionId());
        Terms t = pricing.terms(a);
        Instant now = Instant.now();
        List<QuoteLine> lines = b.serviceIds().stream().distinct().map(id -> {
            ServiceItem s = catalog.requireService(id);
            if (!s.getHospitalId().equals(h)) {
                throw new eg.wmsolutions.hospital.common.NotFoundException();
            }
            BigDecimal price = pricing.price(h, t.priceListId(), ItemType.SERVICE, s.getCode(), now);
            Terms.Split sp = t.split(price, ItemType.SERVICE, s.getCode(), false);
            return new QuoteLine(s.getId().toString(), s.getNameAr(), sp.amount(), sp.contractDiscount(), sp.payer(), sp.patient(),
                    t.isContract() && t.excludes(ItemType.SERVICE, s.getCode()));
        }).toList();
        return new Quote(t.contractName(), lines, lines.stream().map(QuoteLine::patient).reduce(BigDecimal.ZERO, BigDecimal::add),
                lines.stream().map(QuoteLine::payer).reduce(BigDecimal.ZERO, BigDecimal::add));
    }
}

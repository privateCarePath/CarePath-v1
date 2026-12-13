package eg.wmsolutions.hospital.clinical.web;

import eg.wmsolutions.hospital.clinical.CatalogService;
import eg.wmsolutions.hospital.clinical.DrugRoute;
import eg.wmsolutions.hospital.clinical.FrequencyCode;
import eg.wmsolutions.hospital.clinical.OrderPriority;
import eg.wmsolutions.hospital.clinical.OrderService;
import eg.wmsolutions.hospital.clinical.OrderStatus;
import eg.wmsolutions.hospital.clinical.RoundService;
import eg.wmsolutions.hospital.clinical.ServiceCategory;
import eg.wmsolutions.hospital.common.PageResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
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

/** Rounds (ROUND), orders (ORDERS) and results (RESULTS). Every endpoint names the screen and action it needs. */
@RestController
@RequestMapping("/api/v1")
public class ClinicalController {
    public record PlaceOrders(@NotEmpty @Size(max = 30) List<@NotNull UUID> serviceIds, @NotNull OrderPriority priority,
                              @Size(max = 500) String note) {
    }

    public record Reason(@NotBlank @Size(min = 3, max = 500) String reason) {
    }

    public record ValueEntry(@NotNull UUID parameterId, @Size(max = 100) String value) {
    }

    public record EnterResults(@Size(max = 60) List<@Valid ValueEntry> values, @Size(max = 4000) String comment, boolean critical) {
    }

    public record AddNote(@NotBlank @Size(max = 4000) String note, @Size(max = 2000) String plan) {
    }

    public record Prescribe(UUID drugId, @Size(max = 200) String drugName, @NotBlank @Size(max = 50) String dose, @NotNull DrugRoute route,
                            @NotNull FrequencyCode frequencyCode, @Size(max = 50) String frequency, @Min(1) @Max(90) Integer durationDays,
                            @Size(max = 500) String instructions) {
    }

    private final CatalogService catalog;
    private final OrderService orders;
    private final RoundService rounds;

    public ClinicalController(CatalogService catalog, OrderService orders, RoundService rounds) {
        this.catalog = catalog;
        this.orders = orders;
        this.rounds = rounds;
    }

    // ---- catalog ----
    @GetMapping("/catalog/services")
    @PreAuthorize("@perm.can(authentication, 'ORDERS', 'VIEW') or @perm.can(authentication, 'RESULTS', 'VIEW')")
    public List<CatalogService.ServiceView> services(@RequestParam(required = false) ServiceCategory category,
                                                     @RequestParam(defaultValue = "") String q) {
        if (q.length() > 100) {
            throw new IllegalArgumentException("query too long");
        }
        return catalog.search(category, q);
    }

    // ---- orders ----
    @PostMapping("/admissions/{id}/orders")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'ORDERS', 'EDIT')")
    public List<OrderService.OrderView> place(@PathVariable UUID id, @Valid @RequestBody PlaceOrders body,
                                              @RequestHeader(name = "Idempotency-Key", required = false) String key, HttpServletRequest req) {
        if (key != null && (key.isBlank() || key.length() > 64)) {
            throw new IllegalArgumentException("bad Idempotency-Key");
        }
        return orders.place(id, body.serviceIds(), body.priority(), body.note(), key, req.getRemoteAddr());
    }

    @GetMapping("/admissions/{id}/orders")
    @PreAuthorize("@perm.can(authentication, 'ORDERS', 'VIEW') or @perm.can(authentication, 'RESULTS', 'VIEW')")
    public List<OrderService.OrderView> forAdmission(@PathVariable UUID id) {
        return orders.forAdmission(id);
    }

    @PostMapping("/orders/{id}/cancel")
    @PreAuthorize("@perm.can(authentication, 'ORDERS', 'EDIT')")
    public OrderService.OrderView cancel(@PathVariable UUID id, @Valid @RequestBody Reason body, HttpServletRequest req) {
        return orders.cancel(id, body.reason(), req.getRemoteAddr());
    }

    // ---- results (lab / radiology) ----
    @GetMapping("/orders/queue")
    @PreAuthorize("@perm.can(authentication, 'RESULTS', 'EDIT') or @perm.can(authentication, 'RESULTS', 'APPROVE')")
    public PageResponse<OrderService.OrderView> queue(@RequestParam ServiceCategory category,
                                                      @RequestParam(required = false) OrderStatus status,
                                                      @RequestParam(defaultValue = "0") int page,
                                                      @RequestParam(defaultValue = "100") int size) {
        return orders.queue(category, status, page, size);
    }

    @PostMapping("/orders/{id}/sample-received")
    @PreAuthorize("@perm.can(authentication, 'RESULTS', 'EDIT')")
    public OrderService.OrderView sampleReceived(@PathVariable UUID id, HttpServletRequest req) {
        return orders.receiveSample(id, req.getRemoteAddr());
    }

    @PostMapping("/orders/{id}/results")
    @PreAuthorize("@perm.can(authentication, 'RESULTS', 'EDIT')")
    public OrderService.OrderView results(@PathVariable UUID id, @Valid @RequestBody EnterResults body, HttpServletRequest req) {
        List<OrderService.ValueInput> values = body.values() == null ? List.of()
                : body.values().stream().map(v -> new OrderService.ValueInput(v.parameterId(), v.value())).toList();
        return orders.enterResults(id, values, body.comment(), body.critical(), req.getRemoteAddr());
    }

    @PostMapping("/orders/{id}/results/approve")
    @PreAuthorize("@perm.can(authentication, 'RESULTS', 'APPROVE')")
    public OrderService.OrderView approve(@PathVariable UUID id, HttpServletRequest req) {
        return orders.approve(id, req.getRemoteAddr());
    }

    // ---- doctor: new results ----
    @GetMapping("/results/unacknowledged")
    @PreAuthorize("@perm.can(authentication, 'ROUND', 'EDIT')")
    public List<OrderService.OrderView> unacknowledged() {
        return orders.unacknowledged();
    }

    @PostMapping("/orders/{id}/acknowledge")
    @PreAuthorize("@perm.can(authentication, 'ROUND', 'EDIT')")
    public OrderService.OrderView acknowledge(@PathVariable UUID id, HttpServletRequest req) {
        return orders.acknowledge(id, req.getRemoteAddr());
    }

    // ---- rounds ----
    @GetMapping("/admissions/{id}/rounds")
    @PreAuthorize("@perm.can(authentication, 'ROUND', 'VIEW')")
    public List<RoundService.NoteView> notes(@PathVariable UUID id) {
        return rounds.notes(id);
    }

    @PostMapping("/admissions/{id}/rounds")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'ROUND', 'EDIT')")
    public RoundService.NoteView addNote(@PathVariable UUID id, @Valid @RequestBody AddNote body, HttpServletRequest req) {
        return rounds.addNote(id, body.note(), body.plan(), req.getRemoteAddr());
    }

    @GetMapping("/admissions/{id}/prescriptions")
    @PreAuthorize("@perm.can(authentication, 'ROUND', 'VIEW')")
    public List<RoundService.PrescriptionView> prescriptions(@PathVariable UUID id) {
        return rounds.prescriptions(id);
    }

    @PostMapping("/admissions/{id}/prescriptions")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'ROUND', 'EDIT')")
    public RoundService.PrescriptionView prescribe(@PathVariable UUID id, @Valid @RequestBody Prescribe body, HttpServletRequest req) {
        return rounds.prescribe(id, new RoundService.NewPrescription(body.drugId(), body.drugName(), body.dose(), body.route(), body.frequencyCode(), body.frequency(),
                body.durationDays(), body.instructions()), req.getRemoteAddr());
    }

    @PostMapping("/prescriptions/{id}/stop")
    @PreAuthorize("@perm.can(authentication, 'ROUND', 'EDIT')")
    public RoundService.PrescriptionView stop(@PathVariable UUID id, @Valid @RequestBody Reason body, HttpServletRequest req) {
        return rounds.stop(id, body.reason(), req.getRemoteAddr());
    }
}

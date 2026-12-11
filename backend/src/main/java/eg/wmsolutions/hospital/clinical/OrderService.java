package eg.wmsolutions.hospital.clinical;

import eg.wmsolutions.hospital.adt.Admission;
import eg.wmsolutions.hospital.adt.AdmissionService;
import eg.wmsolutions.hospital.audit.AuditService;
import eg.wmsolutions.hospital.common.FieldException;
import eg.wmsolutions.hospital.common.NotFoundException;
import eg.wmsolutions.hospital.common.PageResponse;
import eg.wmsolutions.hospital.common.Text;
import eg.wmsolutions.hospital.identity.Action;
import eg.wmsolutions.hospital.identity.PermissionService;
import eg.wmsolutions.hospital.identity.Screen;
import eg.wmsolutions.hospital.identity.UserDirectory;
import eg.wmsolutions.hospital.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orders from doctors to the lab / radiology, and their results.
 * Doctors and nurses only ever see results after the lab approves them (FINAL).
 */
@Service
public class OrderService {
    public record ServiceRef(String id, String code, String nameAr, ServiceCategory category, String specimen) {
    }

    public record ResultValue(String name, String value, String unit, BigDecimal refLow, BigDecimal refHigh, ResultFlag flag) {
    }

    public record OrderView(String id, String admissionId, String patientName, String patientMrn, String bedCode, String wardName,
                            ServiceRef service, OrderPriority priority, String note, OrderStatus status, Instant orderedAt,
                            String orderedBy, Instant collectedAt, Instant resultedAt, String resultedBy, Instant approvedAt,
                            String approvedBy, boolean critical, String comment, List<ResultValue> results, Instant acknowledgedAt,
                            String cancelReason) {
    }

    public record ValueInput(UUID parameterId, String value) {
    }

    private final ClinicalOrderRepository orders;
    private final OrderResultRepository results;
    private final ServiceItemRepository services;
    private final ServiceParameterRepository parameters;
    private final AdmissionService admissions;
    private final UserDirectory userDirectory;
    private final PermissionService permissions;
    private final AuditService audit;
    private final ApplicationEventPublisher events;

    public OrderService(ClinicalOrderRepository orders, OrderResultRepository results, ServiceItemRepository services,
                        ServiceParameterRepository parameters, AdmissionService admissions, UserDirectory userDirectory,
                        PermissionService permissions, AuditService audit, ApplicationEventPublisher events) {
        this.orders = orders;
        this.results = results;
        this.services = services;
        this.parameters = parameters;
        this.admissions = admissions;
        this.userDirectory = userDirectory;
        this.permissions = permissions;
        this.audit = audit;
        this.events = events;
    }

    /** Several tests in one go. The same Idempotency-Key returns the first batch instead of ordering twice. */
    @Transactional
    public List<OrderView> place(UUID admissionId, List<UUID> serviceIds, OrderPriority priority, String note, String requestKey, String ip) {
        CurrentUser u = CurrentUser.require();
        UUID h = u.hospitalId();
        if (requestKey != null) {
            List<ClinicalOrder> earlier = orders.findByHospitalIdAndRequestKey(h, requestKey);
            if (!earlier.isEmpty()) {
                return views(earlier);
            }
        }
        Admission a = admissions.requireActive(admissionId);
        Set<UUID> unique = new LinkedHashSet<>(serviceIds);
        Map<UUID, ServiceItem> found = services.findByHospitalIdAndIdIn(h, unique).stream()
                .filter(ServiceItem::isActive).collect(Collectors.toMap(ServiceItem::getId, Function.identity()));
        if (found.size() != unique.size()) {
            throw new FieldException("serviceIds", "فيه تحليل أو أشعة مش موجودة في قايمة المستشفى.");
        }
        String cleanNote = Text.clean(note);
        List<ClinicalOrder> created = new ArrayList<>();
        for (UUID id : unique) {
            created.add(orders.save(new ClinicalOrder(h, a.getId(), a.getPatientId(), found.get(id), priority, cleanNote, u.userId(), requestKey)));
        }
        audit.record(h, u.userId(), "ORDERS_PLACED", "admission", admissionId.toString(), ip);
        return views(created);
    }

    @Transactional
    public OrderView cancel(UUID orderId, String reason, String ip) {
        CurrentUser u = CurrentUser.require();
        ClinicalOrder o = require(orderId);
        o.cancel(u.userId(), Instant.now(), reason.strip());
        audit.record(u.hospitalId(), u.userId(), "ORDER_CANCELLED", "order", orderId.toString(), ip);
        return views(List.of(o)).get(0);
    }

    @Transactional(readOnly = true)
    public List<OrderView> forAdmission(UUID admissionId) {
        UUID h = CurrentUser.require().hospitalId();
        admissions.require(admissionId);
        return views(orders.findByHospitalIdAndAdmissionIdOrderByOrderedAtDesc(h, admissionId));
    }

    /** Lab / radiology worklist. STAT first, then URGENT, then oldest. */
    @Transactional(readOnly = true)
    public PageResponse<OrderView> queue(ServiceCategory category, OrderStatus status, int page, int size) {
        UUID h = CurrentUser.require().hospitalId();
        Set<OrderStatus> statuses = status == null
                ? Set.of(OrderStatus.ORDERED, OrderStatus.COLLECTED, OrderStatus.RESULTED) : Set.of(status);
        Page<ClinicalOrder> result = orders.findByHospitalIdAndCategoryAndStatusIn(h, category, statuses,
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200),
                        Sort.by(Sort.Order.desc("priorityRank"), Sort.Order.asc("orderedAt"))));
        return new PageResponse<>(views(result.getContent()), result.getNumber(), result.getSize(), result.getTotalElements());
    }

    @Transactional
    public OrderView receiveSample(UUID orderId, String ip) {
        CurrentUser u = CurrentUser.require();
        ClinicalOrder o = require(orderId);
        o.collect(u.userId(), Instant.now());
        audit.record(u.hospitalId(), u.userId(), "SAMPLE_RECEIVED", "order", orderId.toString(), ip);
        events.publishEvent(new OrderPerformedEvent(u.hospitalId(), o.getId(), o.getAdmissionId(), o.getServiceId(), u.userId()));
        return views(List.of(o)).get(0);
    }

    /** Enter (or correct, before approval) the results. Numeric values are flagged LOW / HIGH against the reference range. */
    @Transactional
    public OrderView enterResults(UUID orderId, List<ValueInput> values, String comment, boolean critical, String ip) {
        CurrentUser u = CurrentUser.require();
        UUID h = u.hospitalId();
        ClinicalOrder o = require(orderId);
        Map<UUID, ServiceParameter> params = parameters.findByHospitalIdAndServiceIdInOrderBySortOrder(h, List.of(o.getServiceId()))
                .stream().collect(Collectors.toMap(ServiceParameter::getId, Function.identity()));
        String cleanComment = Text.clean(comment);
        List<ValueInput> given = values == null ? List.of() : values.stream().filter(v -> Text.clean(v.value()) != null).toList();
        if (given.isEmpty() && cleanComment == null) {
            throw new FieldException("values", "اكتب النتيجة أو التقرير قبل الحفظ.");
        }
        Set<UUID> seen = new HashSet<>();
        for (ValueInput v : given) {
            if (!params.containsKey(v.parameterId()) || !seen.add(v.parameterId())) {
                throw new FieldException("values", "فيه قيمة مش تابعة للتحليل ده.");
            }
        }
        o.enterResults(u.userId(), Instant.now(), cleanComment, critical);
        results.deleteForOrder(o.getId());
        for (ValueInput v : given) {
            ServiceParameter p = params.get(v.parameterId());
            String value = Text.latinDigits(v.value().strip());
            results.save(new OrderResult(h, o.getId(), p, value, flag(value, p.getRefLow(), p.getRefHigh())));
        }
        audit.record(h, u.userId(), "RESULTS_ENTERED", "order", orderId.toString(), ip);
        return views(List.of(o)).get(0);
    }

    @Transactional
    public OrderView approve(UUID orderId, String ip) {
        CurrentUser u = CurrentUser.require();
        ClinicalOrder o = require(orderId);
        o.approve(u.userId(), Instant.now());
        audit.record(u.hospitalId(), u.userId(), "RESULTS_APPROVED", "order", orderId.toString(), ip);
        return views(List.of(o)).get(0);
    }

    /** The doctor confirms they have seen a final result; it leaves the "new results" list. */
    @Transactional
    public OrderView acknowledge(UUID orderId, String ip) {
        CurrentUser u = CurrentUser.require();
        ClinicalOrder o = require(orderId);
        o.acknowledge(u.userId(), Instant.now());
        audit.record(u.hospitalId(), u.userId(), "RESULT_ACKNOWLEDGED", "order", orderId.toString(), ip);
        return views(List.of(o)).get(0);
    }

    /** Final results nobody has confirmed seeing yet, critical first. */
    @Transactional(readOnly = true)
    public List<OrderView> unacknowledged() {
        UUID h = CurrentUser.require().hospitalId();
        List<ClinicalOrder> list = orders.findByHospitalIdAndStatusAndAcknowledgedAtIsNull(h, OrderStatus.FINAL,
                PageRequest.of(0, 200, Sort.by(Sort.Order.desc("critical"), Sort.Order.desc("approvedAt")))).getContent();
        return views(list);
    }

    /** Orders still in the lab or radiology for this admission (blocks discharge). */
    @Transactional(readOnly = true)
    public long pendingCount(UUID admissionId) {
        return orders.countByHospitalIdAndAdmissionIdAndStatusIn(CurrentUser.require().hospitalId(), admissionId,
                List.of(OrderStatus.ORDERED, OrderStatus.COLLECTED, OrderStatus.RESULTED));
    }

    static ResultFlag flag(String value, BigDecimal low, BigDecimal high) {
        if (value == null || (low == null && high == null)) {
            return null;
        }
        BigDecimal v;
        try {
            v = new BigDecimal(value.replace('٫', '.').replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
        if (low != null && v.compareTo(low) < 0) {
            return ResultFlag.LOW;
        }
        if (high != null && v.compareTo(high) > 0) {
            return ResultFlag.HIGH;
        }
        return ResultFlag.NORMAL;
    }

    private ClinicalOrder require(UUID id) {
        return orders.findByIdAndHospitalId(id, CurrentUser.require().hospitalId()).orElseThrow(NotFoundException::new);
    }

    /** Builds views with a fixed number of queries, whatever the list size. */
    private List<OrderView> views(List<ClinicalOrder> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        CurrentUser u = CurrentUser.require();
        UUID h = u.hospitalId();
        // The lab sees results while drafting; everyone else only once approved.
        boolean seesDrafts = permissions.can(h, u.department(), Screen.RESULTS, Action.EDIT);
        Map<UUID, ServiceItem> svc = services.findByHospitalIdAndIdIn(h, list.stream().map(ClinicalOrder::getServiceId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(ServiceItem::getId, Function.identity()));
        Map<UUID, List<OrderResult>> values = results.findByHospitalIdAndOrderIdInOrderBySortOrder(h,
                list.stream().map(ClinicalOrder::getId).toList()).stream().collect(Collectors.groupingBy(OrderResult::getOrderId));
        Map<UUID, AdmissionService.AdmissionView> adm = admissions.viewsByIds(list.stream().map(ClinicalOrder::getAdmissionId).collect(Collectors.toSet()));
        Collection<UUID> userIds = list.stream().flatMap(o -> Stream.of(o.getOrderedBy(), o.getResultedBy(), o.getApprovedBy()))
                .filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, String> names = userDirectory.names(userIds);
        List<OrderView> out = new ArrayList<>(list.size());
        for (ClinicalOrder o : list) {
            ServiceItem s = svc.get(o.getServiceId());
            AdmissionService.AdmissionView a = adm.get(o.getAdmissionId());
            boolean show = o.getStatus() == OrderStatus.FINAL || (seesDrafts && o.getStatus() == OrderStatus.RESULTED);
            List<ResultValue> shown = show ? values.getOrDefault(o.getId(), List.of()).stream()
                    .map(r -> new ResultValue(r.getName(), r.getValue(), r.getUnit(), r.getRefLow(), r.getRefHigh(), r.getFlag())).toList()
                    : List.of();
            out.add(new OrderView(o.getId().toString(), o.getAdmissionId().toString(),
                    a == null || a.patient() == null ? null : a.patient().fullName(),
                    a == null || a.patient() == null ? null : a.patient().mrn(),
                    a == null || a.bed() == null ? null : a.bed().code(),
                    a == null || a.bed() == null ? null : a.bed().wardName(),
                    s == null ? null : new ServiceRef(s.getId().toString(), s.getCode(), s.getNameAr(), s.getCategory(), s.getSpecimen()),
                    o.getPriority(), o.getNote(), o.getStatus(), o.getOrderedAt(), names.get(o.getOrderedBy()), o.getCollectedAt(),
                    show ? o.getResultedAt() : null, show ? names.get(o.getResultedBy()) : null, o.getApprovedAt(),
                    names.get(o.getApprovedBy()), show && o.isCritical(), show ? o.getResultComment() : null, shown,
                    o.getAcknowledgedAt(), o.getCancelReason()));
        }
        return out;
    }
}

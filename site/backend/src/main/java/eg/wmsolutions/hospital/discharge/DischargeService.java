package eg.wmsolutions.hospital.discharge;

import eg.wmsolutions.hospital.adt.Admission;
import eg.wmsolutions.hospital.adt.AdmissionService;
import eg.wmsolutions.hospital.adt.AdmissionStatus;
import eg.wmsolutions.hospital.adt.PayerType;
import eg.wmsolutions.hospital.audit.AuditService;
import eg.wmsolutions.hospital.billing.BillingService;
import eg.wmsolutions.hospital.billing.Money;
import eg.wmsolutions.hospital.clinical.OrderService;
import eg.wmsolutions.hospital.clinical.RoundService;
import eg.wmsolutions.hospital.common.ConflictException;
import eg.wmsolutions.hospital.common.NotFoundException;
import eg.wmsolutions.hospital.common.Text;
import eg.wmsolutions.hospital.identity.UserDirectory;
import eg.wmsolutions.hospital.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Discharge in two steps: the doctor writes the discharge order, then reception completes the discharge once
 * every blocking item on the checklist is done. Completing it writes the bed nights down, stops the medicines,
 * frees the bed for cleaning and closes the admission.
 */
@Service
public class DischargeService {
    public record Item(String key, String label, boolean done, boolean blocking, String detail) {
    }

    public record OrderView(DischargeType type, String summary, String followUp, String orderedBy, Instant orderedAt, String dischargedBy,
                            Instant dischargedAt) {
    }

    public record Checklist(String admissionId, AdmissionStatus status, OrderView order, List<Item> items, boolean ready,
                            BillingService.Totals totals) {
    }

    public record Row(AdmissionService.AdmissionView admission, boolean orderWritten, Instant orderedAt) {
    }

    private final AdmissionService admissions;
    private final BillingService billing;
    private final OrderService orders;
    private final RoundService rounds;
    private final DischargeOrderRepository dischargeOrders;
    private final eg.wmsolutions.hospital.pricing.ContractService contracts;
    private final eg.wmsolutions.hospital.operations.OperationsService operations;
    private final eg.wmsolutions.hospital.pharmacy.PharmacyService pharmacy;
    private final UserDirectory userDirectory;
    private final AuditService audit;

    public DischargeService(AdmissionService admissions, BillingService billing, OrderService orders, RoundService rounds,
                            DischargeOrderRepository dischargeOrders, UserDirectory userDirectory, AuditService audit,
                            eg.wmsolutions.hospital.pricing.ContractService contracts,
                            eg.wmsolutions.hospital.operations.OperationsService operations,
                            eg.wmsolutions.hospital.pharmacy.PharmacyService pharmacy) {
        this.admissions = admissions;
        this.billing = billing;
        this.orders = orders;
        this.rounds = rounds;
        this.dischargeOrders = dischargeOrders;
        this.contracts = contracts;
        this.operations = operations;
        this.pharmacy = pharmacy;
        this.userDirectory = userDirectory;
        this.audit = audit;
    }

    /** Inpatients, those with a written discharge order first. */
    @Transactional(readOnly = true)
    public List<Row> inpatients() {
        UUID h = CurrentUser.require().hospitalId();
        List<AdmissionService.AdmissionView> active = admissions.active(0, 200).items();
        Map<UUID, DischargeOrder> written = dischargeOrders.findByHospitalIdAndAdmissionIdIn(h,
                active.stream().map(a -> UUID.fromString(a.id())).toList()).stream()
                .collect(Collectors.toMap(DischargeOrder::getAdmissionId, o -> o));
        List<Row> out = new ArrayList<>();
        for (AdmissionService.AdmissionView a : active) {
            DischargeOrder o = written.get(UUID.fromString(a.id()));
            out.add(new Row(a, o != null && o.getOrderedAt() != null, o == null ? null : o.getOrderedAt()));
        }
        out.sort((x, y) -> Boolean.compare(y.orderWritten(), x.orderWritten()));
        return out;
    }

    @Transactional
    public OrderView writeOrder(UUID admissionId, DischargeType type, String summary, String followUp, String ip) {
        CurrentUser u = CurrentUser.require();
        Admission a = admissions.requireActive(admissionId);
        DischargeOrder o = dischargeOrders.findByHospitalIdAndAdmissionId(u.hospitalId(), a.getId())
                .orElseGet(() -> new DischargeOrder(u.hospitalId(), a.getId()));
        o.write(type, summary.strip(), Text.clean(followUp), u.userId(), Instant.now());
        dischargeOrders.save(o);
        audit.record(u.hospitalId(), u.userId(), "DISCHARGE_ORDER", "admission", admissionId.toString(), ip);
        return view(o);
    }

    @Transactional(readOnly = true)
    public Checklist checklist(UUID admissionId) {
        UUID h = CurrentUser.require().hospitalId();
        Admission a = admissions.require(admissionId);
        DischargeOrder o = dischargeOrders.findByHospitalIdAndAdmissionId(h, a.getId()).orElse(null);
        BillingService.Totals t = billing.totalsNow(a);
        List<Item> items = new ArrayList<>();
        boolean ordered = o != null && o.getOrderedAt() != null;
        items.add(new Item("DOCTOR_ORDER", "أمر الخروج من الطبيب", ordered, true, null));
        long pending = orders.pendingCount(a.getId());
        items.add(new Item("PENDING_ORDERS", "مفيش تحاليل أو أشعة لسه شغالة", pending == 0, true,
                pending == 0 ? null : pending + " طلب لسه في المعمل أو الأشعة: كمّلها أو الغيها"));
        boolean pendingDiscount = billing.hasPendingDiscount(a.getId());
        long surgeries = operations.openCount(a.getId());
        items.add(new Item("SURGERY", "مفيش عملية محجوزة أو شغالة", surgeries == 0, true,
                surgeries == 0 ? null : "فيه " + surgeries + " عملية: تتعمل أو تتأجل الأول"));
        items.add(new Item("PENDING_DISCOUNT", "مفيش خصم مستني اعتماد", !pendingDiscount, true, null));
        boolean settled = t.balance().compareTo(BigDecimal.ZERO) <= 0;
        items.add(new Item("BALANCE", a.getPayerType() == PayerType.CASH ? "الحساب متسدد" : "نصيب المريض متسدد", settled, true,
                settled ? (t.balance().signum() < 0 ? "فيه " + Money.of(t.balance().negate()) + " ج.م مرتجع للمريض" : null)
                        : "باقي " + t.balance() + " ج.م"));
        if (a.getPayerType() == PayerType.CONTRACT) {
            items.add(new Item("PAYER", "نصيب الجهة المتعاقدة (" + a.getContractName() + ")", true, false,
                    t.payer() + " ج.م، هيتسجل مطالبة على الجهة"));
        }
        boolean ready = a.getStatus() == AdmissionStatus.ACTIVE && items.stream().allMatch(i -> i.done() || !i.blocking());
        return new Checklist(a.getId().toString(), a.getStatus(), o == null || o.getOrderedAt() == null ? null : view(o), items, ready, t);
    }

    @Transactional
    public Checklist discharge(UUID admissionId, String ip) {
        CurrentUser u = CurrentUser.require();
        Admission a = admissions.requireActive(admissionId);
        Checklist c = checklist(a.getId());
        if (!c.ready()) {
            String missing = c.items().stream().filter(i -> i.blocking() && !i.done()).map(Item::label).collect(Collectors.joining("، "));
            throw new ConflictException("DISCHARGE_NOT_READY", "لسه فاضل: " + missing + ".");
        }
        Instant now = Instant.now();
        billing.freezeBedNights(a, now);
        contracts.openClaim(a, billing.totalsNow(a).payer());
        rounds.stopAllActive(a.getId(), "خروج المريض", u.userId(), now);
        pharmacy.cancelOpen(a.getId());
        admissions.discharge(a.getId(), now);
        DischargeOrder o = dischargeOrders.findByHospitalIdAndAdmissionId(u.hospitalId(), a.getId()).orElseThrow(NotFoundException::new);
        o.completed(u.userId(), now);
        audit.record(u.hospitalId(), u.userId(), "DISCHARGED", "admission", admissionId.toString(), ip);
        return checklist(a.getId());
    }

    private OrderView view(DischargeOrder o) {
        Map<UUID, String> names = userDirectory.names(java.util.stream.Stream.of(o.getOrderedBy(), o.getDischargedBy())
                .filter(java.util.Objects::nonNull).collect(Collectors.toSet()));
        return new OrderView(o.getDischargeType(), o.getSummary(), o.getFollowUp(), names.get(o.getOrderedBy()), o.getOrderedAt(),
                o.getDischargedBy() == null ? null : names.get(o.getDischargedBy()), o.getDischargedAt());
    }
}

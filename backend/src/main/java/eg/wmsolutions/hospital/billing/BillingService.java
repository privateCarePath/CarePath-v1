package eg.wmsolutions.hospital.billing;

import eg.wmsolutions.hospital.adt.Admission;
import eg.wmsolutions.hospital.adt.AdmissionService;
import eg.wmsolutions.hospital.adt.AdmissionStatus;
import eg.wmsolutions.hospital.adt.PayerType;
import eg.wmsolutions.hospital.audit.AuditService;
import eg.wmsolutions.hospital.clinical.CatalogService;
import eg.wmsolutions.hospital.clinical.OrderPerformedEvent;
import eg.wmsolutions.hospital.clinical.ServiceItem;
import eg.wmsolutions.hospital.common.ConflictException;
import eg.wmsolutions.hospital.common.Counters;
import eg.wmsolutions.hospital.common.FieldException;
import eg.wmsolutions.hospital.common.HospitalClock;
import eg.wmsolutions.hospital.common.NotFoundException;
import eg.wmsolutions.hospital.common.Text;
import eg.wmsolutions.hospital.identity.Action;
import eg.wmsolutions.hospital.identity.HospitalCreatedEvent;
import eg.wmsolutions.hospital.identity.PermissionService;
import eg.wmsolutions.hospital.identity.Screen;
import eg.wmsolutions.hospital.identity.UserDirectory;
import eg.wmsolutions.hospital.patients.PatientService;
import eg.wmsolutions.hospital.pricing.ItemType;
import eg.wmsolutions.hospital.pricing.PricingService;
import eg.wmsolutions.hospital.pricing.Terms;
import eg.wmsolutions.hospital.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Year;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The patient account: charges (bed nights, performed orders, manual items), the split between payer and patient,
 * discounts and payments. Prices come from the price list in force when an item is charged; while the patient is
 * inside, bed nights are computed as if they left now, and are written down at discharge.
 */
@Service
public class BillingService {
    public record ChargeView(String id, ChargeKind kind, String description, int quantity, BigDecimal unitPrice, BigDecimal amount,
                             BigDecimal contractDiscount, BigDecimal payerAmount, BigDecimal patientAmount,
                             Instant chargedAt, String chargedBy, boolean voided, String voidReason, boolean estimated) {
    }

    public record DiscountView(String id, DiscountKind kind, BigDecimal value, BigDecimal amount, String reason, DiscountStatus status,
                               String requestedBy, Instant requestedAt, String decidedBy, String admissionId, String patientName) {
    }

    public record PaymentView(String id, String receiptNo, PaymentType type, PaymentMethod method, BigDecimal amount, String reference,
                              String note, String receivedBy, Instant receivedAt, boolean voided, String voidReason,
                              String admissionId, String patientName) {
    }

    /**
     * gross: list prices. contractDiscount: the contract's discount. payer: what the insurer / company owes (after its cap).
     * discount: hospital discounts on the patient's share. net: what the patient owes. paid and balance: the patient's.
     */
    public record Totals(BigDecimal gross, BigDecimal contractDiscount, BigDecimal payer, BigDecimal discount, BigDecimal net,
                         BigDecimal paid, BigDecimal balance) {
    }

    public record Account(String admissionId, String admissionNo, PatientService.PatientView patient, String bedCode, String wardName,
                          PayerType payerType, String contractName, AdmissionStatus status, Instant admittedAt, Instant endedAt,
                          List<ChargeView> charges, List<DiscountView> discounts, List<PaymentView> payments, Totals totals) {
    }

    public record AccountRow(String admissionId, String admissionNo, String patientName, String patientMrn, String bedCode,
                             PayerType payerType, String contractName, AdmissionStatus status, Instant admittedAt, Totals totals,
                             boolean pendingDiscount) {
    }

    public record CashierDay(LocalDate date, Map<PaymentMethod, BigDecimal> byMethod, BigDecimal received, BigDecimal refunded,
                             BigDecimal net, List<PaymentView> payments) {
    }

    private final AdmissionService admissions;
    private final CatalogService catalog;
    private final PricingService pricing;
    private final AccountChargeRepository charges;
    private final PaymentRepository payments;
    private final AccountDiscountRepository discounts;
    private final Counters counters;
    private final PermissionService permissions;
    private final UserDirectory userDirectory;
    private final AuditService audit;
    private final BillingProperties props;
    private final JdbcTemplate jdbc;

    public BillingService(AdmissionService admissions, CatalogService catalog, PricingService pricing, AccountChargeRepository charges,
                          PaymentRepository payments, AccountDiscountRepository discounts, Counters counters, PermissionService permissions,
                          UserDirectory userDirectory, AuditService audit, BillingProperties props, JdbcTemplate jdbc) {
        this.admissions = admissions;
        this.catalog = catalog;
        this.pricing = pricing;
        this.charges = charges;
        this.payments = payments;
        this.discounts = discounts;
        this.counters = counters;
        this.permissions = permissions;
        this.userDirectory = userDirectory;
        this.audit = audit;
        this.props = props;
        this.jdbc = jdbc;
    }

    // ---------- seeding and automatic charges ----------

    @EventListener
    @Order(2)
    public void onHospitalCreated(HospitalCreatedEvent event) {
        jdbc.update("insert into bed_class_rates (hospital_id, bed_class, daily_rate) select ?, bed_class, daily_rate from default_bed_class_rates",
                event.hospitalId());
    }

    /** A test or procedure is charged when it is performed (sample received / patient arrived), once, at that moment's price. */
    @EventListener
    public void onOrderPerformed(OrderPerformedEvent e) {
        if (charges.existsByHospitalIdAndKindAndSourceId(e.hospitalId(), ChargeKind.ORDER, e.orderId())) {
            return;
        }
        Admission a = admissions.require(e.admissionId());
        Terms t = pricing.terms(a);
        ServiceItem s = catalog.requireService(e.serviceId());
        BigDecimal price = pricing.price(e.hospitalId(), t.priceListId(), ItemType.SERVICE, s.getCode(), Instant.now());
        charges.save(new AccountCharge(e.hospitalId(), e.admissionId(), ChargeKind.ORDER, e.orderId(), ItemType.SERVICE.name(), s.getCode(),
                s.getNameAr(), 1, price, t.split(price, ItemType.SERVICE, s.getCode(), false), e.performedBy()));
    }

    /**
     * A surgery or a dispensed medicine: charged once per source at the price list in force now, split by the admission's terms.
     * Returns the charge id, or null when the source was already charged.
     */
    @Transactional
    public UUID chargeItem(Admission a, ChargeKind kind, UUID sourceId, ItemType type, String key, String description, int quantity, UUID by) {
        if (charges.existsByHospitalIdAndKindAndSourceId(a.getHospitalId(), kind, sourceId)) {
            return null;
        }
        Terms t = pricing.terms(a);
        BigDecimal price = Money.of(pricing.price(a.getHospitalId(), t.priceListId(), type, key, Instant.now()));
        BigDecimal amount = price.multiply(BigDecimal.valueOf(quantity));
        return charges.save(new AccountCharge(a.getHospitalId(), a.getId(), kind, sourceId, type.name(), key, description, quantity, price,
                t.split(amount, type, key, false), by)).getId();
    }

    /** Medicines sent back: the line is voided with the reason and, if any units remain, recharged for them at the same unit price. */
    @Transactional
    public UUID replaceQuantity(UUID chargeId, int newQuantity, UUID newSourceId, String reason, UUID by) {
        UUID h = CurrentUser.require().hospitalId();
        AccountCharge c = charges.findByIdAndHospitalId(chargeId, h).orElseThrow(NotFoundException::new);
        c.voidBy(by, Instant.now(), reason);
        if (newQuantity <= 0) {
            return null;
        }
        Admission a = admissions.require(c.getAdmissionId());
        ItemType type = c.getItemType() == null ? null : ItemType.valueOf(c.getItemType());
        BigDecimal amount = c.getUnitPrice().multiply(BigDecimal.valueOf(newQuantity));
        return charges.save(new AccountCharge(h, a.getId(), c.getKind(), newSourceId, c.getItemType(), c.getItemKey(), c.getDescription(), newQuantity,
                c.getUnitPrice(), pricing.terms(a).split(amount, type, c.getItemKey(), false), by)).getId();
    }

    /** Bed-night lines for a stay ending at {@code end}, priced on the admission's list at that moment. */
    private List<ChargeView> bedLines(Admission a, Terms t, List<BedNights.Segment> segments, Instant end) {
        List<ChargeView> out = new ArrayList<>();
        for (BedNights.Line l : BedNights.lines(a.getAdmittedAt(), end, segments, HospitalClock.ZONE)) {
            BigDecimal rate = Money.of(pricing.price(a.getHospitalId(), t.priceListId(), ItemType.BED, l.bedClass(), end));
            BigDecimal amount = Money.of(rate.multiply(BigDecimal.valueOf(l.nights())));
            Terms.Split sp = t.split(amount, ItemType.BED, l.bedClass(), false);
            out.add(new ChargeView(null, ChargeKind.BED_DAY, "إقامة " + PricingService.bedClassAr(l.bedClass()), l.nights(), rate, amount,
                    sp.contractDiscount(), sp.payer(), sp.patient(), null, null, false, null, true));
        }
        return out;
    }

    /** At discharge: write the bed nights down so the bill no longer changes with time. */
    @Transactional
    public void freezeBedNights(Admission a, Instant end) {
        UUID h = a.getHospitalId();
        if (charges.existsByHospitalIdAndAdmissionIdAndKind(h, a.getId(), ChargeKind.BED_DAY)) {
            return;
        }
        Terms t = pricing.terms(a);
        List<BedNights.Segment> segs = admissions.staySegments(List.of(a)).get(a.getId());
        for (BedNights.Line l : BedNights.lines(a.getAdmittedAt(), end, segs, HospitalClock.ZONE)) {
            BigDecimal rate = Money.of(pricing.price(h, t.priceListId(), ItemType.BED, l.bedClass(), end));
            BigDecimal amount = rate.multiply(BigDecimal.valueOf(l.nights()));
            charges.save(new AccountCharge(h, a.getId(), ChargeKind.BED_DAY, null, ItemType.BED.name(), l.bedClass(),
                    "إقامة " + PricingService.bedClassAr(l.bedClass()), l.nights(), rate, t.split(amount, ItemType.BED, l.bedClass(), false), null));
        }
    }

    // ---------- reading accounts ----------

    private record Raw(Map<UUID, List<AccountCharge>> charges, Map<UUID, List<AccountDiscount>> discounts, Map<UUID, List<Payment>> payments,
                       Map<UUID, List<BedNights.Segment>> segments, Map<UUID, Terms> terms) {
    }

    private Raw load(UUID h, List<Admission> list) {
        List<UUID> ids = list.stream().map(Admission::getId).toList();
        Map<UUID, Terms> terms = new HashMap<>();
        for (Admission a : list) {
            terms.put(a.getId(), pricing.terms(a));
        }
        return new Raw(
                charges.findByHospitalIdAndAdmissionIdInOrderByChargedAt(h, ids).stream().collect(Collectors.groupingBy(AccountCharge::getAdmissionId)),
                discounts.findByHospitalIdAndAdmissionIdInOrderByRequestedAt(h, ids).stream().collect(Collectors.groupingBy(AccountDiscount::getAdmissionId)),
                payments.findByHospitalIdAndAdmissionIdInOrderByReceivedAt(h, ids).stream().collect(Collectors.groupingBy(Payment::getAdmissionId)),
                admissions.staySegments(list),
                terms);
    }

    private List<ChargeView> chargeLines(Admission a, Raw raw, Map<UUID, String> names, Instant now) {
        List<ChargeView> out = new ArrayList<>();
        List<AccountCharge> stored = raw.charges().getOrDefault(a.getId(), List.of());
        boolean frozen = stored.stream().anyMatch(c -> c.getKind() == ChargeKind.BED_DAY);
        if (!frozen && a.getStatus() == AdmissionStatus.ACTIVE) {
            out.addAll(bedLines(a, raw.terms().get(a.getId()), raw.segments().get(a.getId()), now));
        }
        for (AccountCharge c : stored) {
            out.add(new ChargeView(c.getId().toString(), c.getKind(), c.getDescription(), c.getQuantity(), c.getUnitPrice(), c.getAmount(),
                    c.getContractDiscount(), c.getPayerAmount(), c.getPatientAmount(), c.getChargedAt(),
                    c.getChargedBy() == null ? null : names.get(c.getChargedBy()), c.isVoided(), c.getVoidReason(), false));
        }
        return out;
    }

    static BigDecimal discountAmount(AccountDiscount d, BigDecimal base) {
        return d.getKind() == DiscountKind.PERCENT ? Money.percentOf(base, d.getValue()) : d.getValue();
    }

    private static BigDecimal sum(List<ChargeView> lines, java.util.function.Function<ChargeView, BigDecimal> f) {
        return Money.of(lines.stream().filter(c -> !c.voided()).map(f).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    /** The payer's share is capped per admission; anything above the cap moves to the patient. Hospital discounts reduce the patient's share. */
    private Totals totals(List<ChargeView> lines, Terms t, List<AccountDiscount> ds, List<Payment> ps) {
        BigDecimal gross = sum(lines, ChargeView::amount);
        BigDecimal contractDiscount = sum(lines, ChargeView::contractDiscount);
        BigDecimal payer = sum(lines, ChargeView::payerAmount);
        BigDecimal patient = sum(lines, ChargeView::patientAmount);
        if (t.maxPerAdmission() != null && payer.compareTo(t.maxPerAdmission()) > 0) {
            patient = patient.add(payer.subtract(t.maxPerAdmission()));
            payer = Money.of(t.maxPerAdmission());
        }
        BigDecimal base = patient;
        BigDecimal disc = ds.stream().filter(d -> d.getStatus() == DiscountStatus.APPROVED).map(d -> discountAmount(d, base))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        disc = Money.of(disc.min(base));
        BigDecimal net = Money.of(base.subtract(disc));
        BigDecimal paid = Money.of(ps.stream().filter(p -> !p.isVoided()).map(Payment::signedAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
        return new Totals(gross, contractDiscount, payer, disc, net, paid, Money.of(net.subtract(paid)));
    }

    private Map<UUID, String> names(Raw raw) {
        return userDirectory.names(Stream.of(
                raw.charges().values().stream().flatMap(List::stream).map(AccountCharge::getChargedBy),
                raw.discounts().values().stream().flatMap(List::stream).flatMap(d -> Stream.of(d.getRequestedBy(), d.getDecidedBy())),
                raw.payments().values().stream().flatMap(List::stream).map(Payment::getReceivedBy))
                .flatMap(s -> s).filter(Objects::nonNull).collect(Collectors.toSet()));
    }

    private Totals totalsFor(Admission a, Raw raw, Map<UUID, String> names, Instant now) {
        return totals(chargeLines(a, raw, names, now), raw.terms().get(a.getId()), raw.discounts().getOrDefault(a.getId(), List.of()),
                raw.payments().getOrDefault(a.getId(), List.of()));
    }

    @Transactional(readOnly = true)
    public Account account(UUID admissionId) {
        UUID h = CurrentUser.require().hospitalId();
        Admission a = admissions.require(admissionId);
        Raw raw = load(h, List.of(a));
        Map<UUID, String> names = names(raw);
        Instant now = Instant.now();
        List<ChargeView> lines = chargeLines(a, raw, names, now);
        List<AccountDiscount> ds = raw.discounts().getOrDefault(a.getId(), List.of());
        List<Payment> ps = raw.payments().getOrDefault(a.getId(), List.of());
        Totals t = totals(lines, raw.terms().get(a.getId()), ds, ps);
        BigDecimal base = Money.of(t.net().add(t.discount()));
        AdmissionService.AdmissionView v = admissions.viewsByIds(List.of(a.getId())).get(a.getId());
        return new Account(a.getId().toString(), a.getAdmissionNo(), v.patient(), v.bed() == null ? null : v.bed().code(),
                v.bed() == null ? null : v.bed().wardName(), a.getPayerType(), a.getContractName(), a.getStatus(), a.getAdmittedAt(), a.getEndedAt(),
                lines, ds.stream().map(d -> discountView(d, base, names, null)).toList(),
                ps.stream().map(p -> paymentView(p, names, null)).toList(), t);
    }

    /** Totals as they would stand if the patient left now (discharge checklist, refunds, claims). */
    @Transactional(readOnly = true)
    public Totals totalsNow(Admission a) {
        Raw raw = load(a.getHospitalId(), List.of(a));
        return totalsFor(a, raw, Map.of(), Instant.now());
    }

    @Transactional(readOnly = true)
    public boolean hasPendingDiscount(UUID admissionId) {
        UUID h = CurrentUser.require().hospitalId();
        return discounts.findByHospitalIdAndAdmissionIdInOrderByRequestedAt(h, List.of(admissionId)).stream()
                .anyMatch(d -> d.getStatus() == DiscountStatus.PENDING);
    }

    /** Inpatients plus patients discharged in the last 7 days, with their balances. */
    @Transactional(readOnly = true)
    public List<AccountRow> accounts() {
        UUID h = CurrentUser.require().hospitalId();
        Instant now = Instant.now();
        List<Admission> list = admissions.billable(now.minus(Duration.ofDays(7)));
        Raw raw = load(h, list);
        Map<UUID, AdmissionService.AdmissionView> views = admissions.viewsByIds(list.stream().map(Admission::getId).toList());
        List<AccountRow> out = new ArrayList<>();
        for (Admission a : list) {
            Totals t = totalsFor(a, raw, Map.of(), now);
            AdmissionService.AdmissionView v = views.get(a.getId());
            out.add(new AccountRow(a.getId().toString(), a.getAdmissionNo(), v.patient() == null ? null : v.patient().fullName(),
                    v.patient() == null ? null : v.patient().mrn(), v.bed() == null ? null : v.bed().code(), a.getPayerType(), a.getContractName(),
                    a.getStatus(), a.getAdmittedAt(), t,
                    raw.discounts().getOrDefault(a.getId(), List.of()).stream().anyMatch(d -> d.getStatus() == DiscountStatus.PENDING)));
        }
        return out;
    }

    private DiscountView discountView(AccountDiscount d, BigDecimal base, Map<UUID, String> names, String patientName) {
        return new DiscountView(d.getId().toString(), d.getKind(), d.getValue(), discountAmount(d, base), d.getReason(), d.getStatus(),
                names.get(d.getRequestedBy()), d.getRequestedAt(), d.getDecidedBy() == null ? null : names.get(d.getDecidedBy()),
                d.getAdmissionId().toString(), patientName);
    }

    private PaymentView paymentView(Payment p, Map<UUID, String> names, String patientName) {
        return new PaymentView(p.getId().toString(), p.getReceiptNo(), p.getType(), p.getMethod(), p.getAmount(), p.getReference(), p.getNote(),
                names.get(p.getReceivedBy()), p.getReceivedAt(), p.isVoided(), p.getVoidReason(), p.getAdmissionId().toString(), patientName);
    }

    // ---------- changing accounts ----------

    /** A manual item is split like any other unless marked as the patient's alone (e.g. a private room upgrade). */
    @Transactional
    public ChargeView addCharge(UUID admissionId, String description, int quantity, BigDecimal unitPrice, boolean patientOnly, String ip) {
        CurrentUser u = CurrentUser.require();
        Admission a = admissions.require(admissionId);
        if (a.getStatus() == AdmissionStatus.CANCELLED) {
            throw new ConflictException("ADMISSION_CLOSED", "الدخول ده اتلغى.");
        }
        BigDecimal amount = Money.of(unitPrice).multiply(BigDecimal.valueOf(quantity));
        AccountCharge c = charges.save(new AccountCharge(u.hospitalId(), a.getId(), ChargeKind.MANUAL, null, null, null, description.strip(),
                quantity, unitPrice, pricing.terms(a).split(amount, null, null, patientOnly), u.userId()));
        audit.record(u.hospitalId(), u.userId(), "CHARGE_ADDED", "admission", admissionId.toString(), ip);
        return new ChargeView(c.getId().toString(), c.getKind(), c.getDescription(), c.getQuantity(), c.getUnitPrice(), c.getAmount(),
                c.getContractDiscount(), c.getPayerAmount(), c.getPatientAmount(), c.getChargedAt(),
                userDirectory.names(List.of(u.userId())).get(u.userId()), false, null, false);
    }

    @Transactional
    public void voidCharge(UUID chargeId, String reason, String ip) {
        CurrentUser u = CurrentUser.require();
        AccountCharge c = charges.findByIdAndHospitalId(chargeId, u.hospitalId()).orElseThrow(NotFoundException::new);
        c.voidBy(u.userId(), Instant.now(), reason.strip());
        audit.record(u.hospitalId(), u.userId(), "CHARGE_VOIDED", "charge", chargeId.toString(), ip);
    }

    /** Deposits and payments by reception or finance; refunds by finance only and never above what was overpaid. */
    @Transactional
    public PaymentView pay(UUID admissionId, PaymentType type, PaymentMethod method, BigDecimal amount, String reference, String note,
                           String requestKey, String ip) {
        CurrentUser u = CurrentUser.require();
        UUID h = u.hospitalId();
        if (requestKey != null) {
            var earlier = payments.findByHospitalIdAndRequestKey(h, requestKey);
            if (earlier.isPresent()) {
                return paymentView(earlier.get(), userDirectory.names(List.of(earlier.get().getReceivedBy())), null);
            }
        }
        Admission a = admissions.require(admissionId);
        if (a.getStatus() == AdmissionStatus.CANCELLED) {
            throw new ConflictException("ADMISSION_CLOSED", "الدخول ده اتلغى.");
        }
        if (type == PaymentType.REFUND) {
            if (!permissions.can(h, u.department(), Screen.PAYMENTS, Action.APPROVE)) {
                throw new org.springframework.security.access.AccessDeniedException("refund needs PAYMENTS.APPROVE");
            }
            Totals t = totalsNow(a);
            BigDecimal overpaid = t.paid().subtract(t.net());
            if (amount.compareTo(overpaid) > 0) {
                throw new FieldException("amount", "المرتجع أكبر من المدفوع زيادة (" + Money.of(overpaid.max(BigDecimal.ZERO)) + " ج.م).");
            }
        }
        String receipt = "R" + Year.now(HospitalClock.ZONE) + "-" + String.format("%06d", counters.next(h, "RECEIPT"));
        Payment p = payments.save(new Payment(h, a.getId(), receipt, type, method, amount, Text.clean(reference), Text.clean(note), u.userId(), requestKey));
        audit.record(h, u.userId(), "PAYMENT_" + type, "payment", p.getId().toString(), ip);
        return paymentView(p, userDirectory.names(List.of(u.userId())), null);
    }

    @Transactional
    public void voidPayment(UUID paymentId, String reason, String ip) {
        CurrentUser u = CurrentUser.require();
        Payment p = payments.findByIdAndHospitalId(paymentId, u.hospitalId()).orElseThrow(NotFoundException::new);
        p.voidBy(u.userId(), Instant.now(), reason.strip());
        audit.record(u.hospitalId(), u.userId(), "PAYMENT_VOIDED", "payment", paymentId.toString(), ip);
    }

    /** Small discounts are approved at once; larger ones wait. Finance (PAYMENTS.APPROVE) approves its own requests. */
    @Transactional
    public DiscountView requestDiscount(UUID admissionId, DiscountKind kind, BigDecimal value, String reason, String ip) {
        CurrentUser u = CurrentUser.require();
        Admission a = admissions.require(admissionId);
        if (kind == DiscountKind.PERCENT && value.compareTo(new BigDecimal("100")) > 0) {
            throw new FieldException("value", "النسبة لازم تكون 100% أو أقل.");
        }
        boolean finance = permissions.can(u.hospitalId(), u.department(), Screen.PAYMENTS, Action.APPROVE);
        boolean small = kind == DiscountKind.PERCENT ? value.compareTo(props.autoApproveDiscountPercent()) <= 0
                : value.compareTo(props.autoApproveDiscountAmount()) <= 0;
        AccountDiscount d = discounts.save(new AccountDiscount(u.hospitalId(), a.getId(), kind, value, reason.strip(), finance || small, u.userId()));
        audit.record(u.hospitalId(), u.userId(), "DISCOUNT_" + d.getStatus(), "admission", admissionId.toString(), ip);
        Totals t = totalsNow(a);
        return discountView(d, Money.of(t.net().add(t.discount())), userDirectory.names(List.of(u.userId())), null);
    }

    @Transactional
    public void decideDiscount(UUID discountId, boolean approve, String ip) {
        CurrentUser u = CurrentUser.require();
        AccountDiscount d = discounts.findByIdAndHospitalId(discountId, u.hospitalId()).orElseThrow(NotFoundException::new);
        d.decide(approve, u.userId(), Instant.now());
        audit.record(u.hospitalId(), u.userId(), approve ? "DISCOUNT_APPROVED" : "DISCOUNT_REJECTED", "discount", discountId.toString(), ip);
    }

    @Transactional(readOnly = true)
    public List<DiscountView> pendingDiscounts() {
        UUID h = CurrentUser.require().hospitalId();
        List<AccountDiscount> list = discounts.findByHospitalIdAndStatusOrderByRequestedAt(h, DiscountStatus.PENDING);
        Map<UUID, AdmissionService.AdmissionView> views = admissions.viewsByIds(list.stream().map(AccountDiscount::getAdmissionId).collect(Collectors.toSet()));
        Map<UUID, String> names = userDirectory.names(list.stream().map(AccountDiscount::getRequestedBy).collect(Collectors.toSet()));
        return list.stream().map(d -> {
            AdmissionService.AdmissionView v = views.get(d.getAdmissionId());
            return discountView(d, BigDecimal.ZERO, names, v == null || v.patient() == null ? null : v.patient().fullName());
        }).toList();
    }

    /**
     * One cashier day (Cairo date). Finance (PAYMENTS.APPROVE) and view-only roles such as admin see every payment;
     * a cashier who takes payments (PAYMENTS.EDIT without APPROVE) sees only the money they handled themselves.
     */
    @Transactional(readOnly = true)
    public CashierDay cashierDay(LocalDate date) {
        CurrentUser u = CurrentUser.require();
        LocalDate d = date == null ? LocalDate.now(HospitalClock.ZONE) : date;
        Instant from = d.atStartOfDay(HospitalClock.ZONE).toInstant();
        Instant to = d.plusDays(1).atStartOfDay(HospitalClock.ZONE).toInstant();
        boolean approve = permissions.can(u.hospitalId(), u.department(), Screen.PAYMENTS, Action.APPROVE);
        boolean takes = permissions.can(u.hospitalId(), u.department(), Screen.PAYMENTS, Action.EDIT);
        boolean all = approve || !takes;
        List<Payment> list = payments.findByHospitalIdAndReceivedAtGreaterThanEqualAndReceivedAtLessThanOrderByReceivedAt(u.hospitalId(), from, to)
                .stream().filter(p -> all || p.getReceivedBy().equals(u.userId())).toList();
        Map<UUID, String> names = userDirectory.names(list.stream().map(Payment::getReceivedBy).collect(Collectors.toSet()));
        Map<UUID, AdmissionService.AdmissionView> views = admissions.viewsByIds(list.stream().map(Payment::getAdmissionId).collect(Collectors.toSet()));
        Map<PaymentMethod, BigDecimal> byMethod = new EnumMap<>(PaymentMethod.class);
        BigDecimal received = Money.ZERO;
        BigDecimal refunded = Money.ZERO;
        for (Payment p : list) {
            if (p.isVoided()) continue;
            byMethod.merge(p.getMethod(), p.signedAmount(), BigDecimal::add);
            if (p.getType() == PaymentType.REFUND) refunded = refunded.add(p.getAmount());
            else received = received.add(p.getAmount());
        }
        List<PaymentView> rows = list.stream().map(p -> {
            AdmissionService.AdmissionView v = views.get(p.getAdmissionId());
            return paymentView(p, names, v == null || v.patient() == null ? null : v.patient().fullName());
        }).toList();
        return new CashierDay(d, byMethod, Money.of(received), Money.of(refunded), Money.of(received.subtract(refunded)), rows);
    }
}

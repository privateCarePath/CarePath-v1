package eg.wmsolutions.hospital.pharmacy;

import eg.wmsolutions.hospital.adt.Admission;
import eg.wmsolutions.hospital.adt.AdmissionService;
import eg.wmsolutions.hospital.audit.AuditService;
import eg.wmsolutions.hospital.billing.BillingService;
import eg.wmsolutions.hospital.billing.ChargeKind;
import eg.wmsolutions.hospital.billing.Money;
import eg.wmsolutions.hospital.clinical.Prescription;
import eg.wmsolutions.hospital.clinical.PrescriptionStatus;
import eg.wmsolutions.hospital.clinical.RoundService;
import eg.wmsolutions.hospital.common.ConflictException;
import eg.wmsolutions.hospital.common.FieldException;
import eg.wmsolutions.hospital.common.HospitalClock;
import eg.wmsolutions.hospital.common.NotFoundException;
import eg.wmsolutions.hospital.common.Text;
import eg.wmsolutions.hospital.identity.HospitalCreatedEvent;
import eg.wmsolutions.hospital.identity.UserDirectory;
import eg.wmsolutions.hospital.pricing.ItemType;
import eg.wmsolutions.hospital.pricing.PricingService;
import eg.wmsolutions.hospital.pricing.Terms;
import eg.wmsolutions.hospital.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Inpatient pharmacy: the formulary, stock in batches, ward requests built from the doctor's prescriptions, dispensing
 * (earliest expiry first) that charges the patient's account, and returns that restock and credit it.
 */
@Service
public class PharmacyService {
    public record DrugView(String id, String code, String name, String form, String strength, int onHand) {
    }

    public record BatchView(String id, String batchNo, java.time.LocalDate expiryDate, int quantity, int receivedQty, String supplier,
                            Instant receivedAt, boolean expired) {
    }

    public record StockRow(String drugId, String code, String name, String form, String strength, int onHand, int expired,
                           java.time.LocalDate nearestExpiry, int reorderLevel, boolean short_, List<BatchView> batches) {
    }

    public record ProposalLine(String prescriptionId, String drugId, String drugName, String dose, String frequency, int suggested, int onWard,
                               int onHand) {
    }

    public record Proposal(boolean open, List<ProposalLine> lines, List<String> notInPharmacy) {
    }

    public record LineInput(UUID prescriptionId, int quantity) {
    }

    public record DispenseInput(UUID lineId, int quantity) {
    }

    public record RequestRow(String id, Instant requestedAt, String wardName, String bedCode, String patientName, String admissionId, int items,
                             RequestStatus status, String requestedBy) {
    }

    public record LineView(String id, String prescriptionId, String drugId, String drugName, String dose, String frequency, int requested,
                           int dispensed, int returned, int onHand, BigDecimal unitPrice, BigDecimal amount, BigDecimal patientAmount) {
    }

    public record RequestDetail(RequestRow request, String note, String contractName, String dispensedBy, Instant dispensedAt,
                                List<LineView> lines, BigDecimal total, BigDecimal patientTotal) {
    }

    public record ReturnView(String id, String lineId, String drugName, int quantity, String reason, ReturnStatus status, String requestedBy,
                             Instant requestedAt, String patientName, String wardName, String bedCode) {
    }

    public record DispensedLine(String lineId, String drugName, Instant dispensedAt, int dispensed, int returned, int pendingReturn, int canReturn) {
    }

    private final DrugRepository drugs;
    private final DrugBatchRepository batches;
    private final DispenseRequestRepository requests;
    private final DispenseLineRepository lines;
    private final DrugReturnRepository returns;
    private final AdmissionService admissions;
    private final RoundService rounds;
    private final BillingService billing;
    private final PricingService pricing;
    private final WardStock wardStock;
    private final UserDirectory userDirectory;
    private final AuditService audit;
    private final JdbcTemplate jdbc;

    public PharmacyService(DrugRepository drugs, DrugBatchRepository batches, DispenseRequestRepository requests, DispenseLineRepository lines,
                           DrugReturnRepository returns, AdmissionService admissions, RoundService rounds, BillingService billing,
                           PricingService pricing, WardStock wardStock, UserDirectory userDirectory, AuditService audit, JdbcTemplate jdbc) {
        this.drugs = drugs;
        this.batches = batches;
        this.requests = requests;
        this.lines = lines;
        this.returns = returns;
        this.admissions = admissions;
        this.rounds = rounds;
        this.billing = billing;
        this.pricing = pricing;
        this.wardStock = wardStock;
        this.userDirectory = userDirectory;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    @EventListener
    @Order(1)
    public void onHospitalCreated(HospitalCreatedEvent e) {
        jdbc.update("insert into drugs (id, hospital_id, code, name, form, strength, price, reorder_level, active, sort_order) "
                + "select gen_random_uuid(), ?, code, name, form, strength, price, reorder_level, true, sort_order from default_drugs", e.hospitalId());
    }

    private static LocalDate today() {
        return LocalDate.now(HospitalClock.ZONE);
    }

    /** Usable (not expired) units per drug. */
    private Map<UUID, Integer> onHand(UUID h) {
        Map<UUID, Integer> out = new HashMap<>();
        jdbc.query("select drug_id, sum(quantity) from drug_batches where hospital_id = ? and expiry_date > ? group by drug_id",
                rs -> { out.put(rs.getObject(1, UUID.class), rs.getInt(2)); }, h, today());
        return out;
    }

    private void movement(UUID h, UUID drugId, UUID batchId, String kind, int qty, UUID ref, String note, UUID by) {
        jdbc.update("insert into stock_movements (id, hospital_id, drug_id, batch_id, kind, quantity, ref_id, note, created_by) "
                + "values (gen_random_uuid(), ?, ?, ?, ?, ?, ?, ?, ?)", h, drugId, batchId, kind, qty, ref, note, by);
    }

    // ---------- formulary and stock ----------

    @Transactional(readOnly = true)
    public List<DrugView> formulary() {
        UUID h = CurrentUser.require().hospitalId();
        Map<UUID, Integer> stock = onHand(h);
        return drugs.findByHospitalIdAndActiveTrueOrderBySortOrder(h).stream()
                .map(d -> new DrugView(d.getId().toString(), d.getCode(), d.getName(), d.getForm(), d.getStrength(), stock.getOrDefault(d.getId(), 0)))
                .toList();
    }

    /** Every drug with its batches; short when usable units fall below the reorder level. */
    @Transactional(readOnly = true)
    public List<StockRow> stock() {
        UUID h = CurrentUser.require().hospitalId();
        LocalDate today = today();
        Map<UUID, List<DrugBatch>> byDrug = batches.findByHospitalIdAndQuantityGreaterThanOrderByExpiryDate(h, 0).stream()
                .collect(Collectors.groupingBy(DrugBatch::getDrugId));
        List<StockRow> out = new ArrayList<>();
        for (Drug d : drugs.findByHospitalIdAndActiveTrueOrderBySortOrder(h)) {
            List<DrugBatch> bs = byDrug.getOrDefault(d.getId(), List.of());
            int usable = bs.stream().filter(b -> b.getExpiryDate().isAfter(today)).mapToInt(DrugBatch::getQuantity).sum();
            int expired = bs.stream().filter(b -> !b.getExpiryDate().isAfter(today)).mapToInt(DrugBatch::getQuantity).sum();
            LocalDate nearest = bs.stream().filter(b -> b.getExpiryDate().isAfter(today)).map(DrugBatch::getExpiryDate).min(Comparator.naturalOrder())
                    .orElse(null);
            out.add(new StockRow(d.getId().toString(), d.getCode(), d.getName(), d.getForm(), d.getStrength(), usable, expired, nearest,
                    d.getReorderLevel(), usable < d.getReorderLevel(),
                    bs.stream().map(b -> new BatchView(b.getId().toString(), b.getBatchNo(), b.getExpiryDate(), b.getQuantity(), b.getReceivedQty(),
                            b.getSupplier(), b.getReceivedAt(), !b.getExpiryDate().isAfter(today))).toList()));
        }
        return out;
    }

    @Transactional
    public BatchView receive(UUID drugId, String batchNo, LocalDate expiry, int quantity, String supplier, String ip) {
        CurrentUser u = CurrentUser.require();
        Drug d = drugs.findByIdAndHospitalId(drugId, u.hospitalId()).orElseThrow(NotFoundException::new);
        if (!expiry.isAfter(today())) {
            throw new FieldException("expiryDate", "الصلاحية لازم تكون بعد النهارده.");
        }
        DrugBatch b = batches.save(new DrugBatch(u.hospitalId(), d.getId(), batchNo.strip(), expiry, quantity, Text.clean(supplier), u.userId()));
        batches.flush();
        movement(u.hospitalId(), d.getId(), b.getId(), "RECEIVE", quantity, null, Text.clean(supplier), u.userId());
        audit.record(u.hospitalId(), u.userId(), "STOCK_RECEIVED", "drug", d.getId().toString(), ip);
        return new BatchView(b.getId().toString(), b.getBatchNo(), b.getExpiryDate(), b.getQuantity(), b.getReceivedQty(), b.getSupplier(),
                b.getReceivedAt(), false);
    }

    /** A stock count correction (damaged, lost, counted wrong), always with a reason. */
    @Transactional
    public void adjust(UUID batchId, int newQuantity, String reason, String ip) {
        CurrentUser u = CurrentUser.require();
        DrugBatch b = batches.lockAll(u.hospitalId(), List.of(batchId)).stream().findFirst().orElseThrow(NotFoundException::new);
        int delta = newQuantity - b.getQuantity();
        if (delta == 0) {
            return;
        }
        b.setQuantity(newQuantity);
        movement(u.hospitalId(), b.getDrugId(), b.getId(), "ADJUST", delta, null, reason.strip(), u.userId());
        audit.record(u.hospitalId(), u.userId(), "STOCK_ADJUSTED", "batch", batchId.toString(), ip);
    }

    // ---------- ward requests ----------

    /** A day's supply for every active prescription that is on the formulary, with what is already on the ward. */
    @Transactional(readOnly = true)
    public Proposal proposal(UUID admissionId) {
        UUID h = CurrentUser.require().hospitalId();
        Admission a = admissions.requireActive(admissionId);
        List<Prescription> active = rounds.forAdmissions(List.of(a.getId())).stream().filter(p -> p.getStatus() == PrescriptionStatus.ACTIVE).toList();
        Map<UUID, Integer> balances = wardStock.balances(active.stream().map(Prescription::getId).toList());
        Map<UUID, Integer> stock = onHand(h);
        Map<UUID, Drug> ds = drugMap(h, active.stream().map(Prescription::getDrugId).filter(Objects::nonNull).collect(Collectors.toSet()));
        List<ProposalLine> out = new ArrayList<>();
        List<String> outside = new ArrayList<>();
        for (Prescription p : active) {
            Drug d = p.getDrugId() == null ? null : ds.get(p.getDrugId());
            if (d == null) {
                outside.add(p.getDrugName());
                continue;
            }
            int onWard = balances.getOrDefault(p.getId(), 0);
            out.add(new ProposalLine(p.getId().toString(), d.getId().toString(), d.label(), p.getDose(), p.getFrequencyCode().name(),
                    Math.max(0, DailyUnits.of(p.getFrequencyCode()) - onWard), onWard, stock.getOrDefault(d.getId(), 0)));
        }
        return new Proposal(requests.existsByHospitalIdAndAdmissionIdAndStatus(h, a.getId(), RequestStatus.NEW), out, outside);
    }

    private Map<UUID, Drug> drugMap(UUID h, Set<UUID> ids) {
        return ids.isEmpty() ? Map.of() : drugs.findByHospitalIdAndIdIn(h, ids).stream().collect(Collectors.toMap(Drug::getId, Function.identity()));
    }

    @Transactional
    public RequestDetail createRequest(UUID admissionId, List<LineInput> input, String note, String requestKey, String ip) {
        CurrentUser u = CurrentUser.require();
        UUID h = u.hospitalId();
        if (requestKey != null) {
            var earlier = requests.findByHospitalIdAndRequestKey(h, requestKey);
            if (earlier.isPresent()) {
                return detail(earlier.get().getId());
            }
        }
        Admission a = admissions.requireActive(admissionId);
        if (requests.existsByHospitalIdAndAdmissionIdAndStatus(h, a.getId(), RequestStatus.NEW)) {
            throw new ConflictException("REQUEST_OPEN", "فيه طلب صرف لسه مستني الصيدلية للمريض ده.");
        }
        List<LineInput> wanted = input.stream().filter(l -> l.quantity() > 0).toList();
        if (wanted.isEmpty()) {
            throw new FieldException("lines", "اكتب كمية لصنف واحد على الأقل.");
        }
        Set<UUID> seen = new HashSet<>();
        DispenseRequest r = requests.save(new DispenseRequest(h, a.getId(), Text.clean(note), u.userId(), requestKey));
        requests.flush();
        for (LineInput l : wanted) {
            Prescription p = rounds.requirePrescription(l.prescriptionId());
            if (!p.getAdmissionId().equals(a.getId()) || p.getStatus() != PrescriptionStatus.ACTIVE || p.getDrugId() == null || !seen.add(p.getId())) {
                throw new FieldException("lines", "الصنف ده مش من علاج المريض الشغال أو مش في الصيدلية.");
            }
            lines.save(new DispenseLine(h, r.getId(), p.getId(), p.getDrugId(), l.quantity()));
        }
        audit.record(h, u.userId(), "DISPENSE_REQUESTED", "admission", a.getId().toString(), ip);
        lines.flush();
        return detail(r.getId());
    }

    @Transactional
    public void cancelRequest(UUID id, String ip) {
        CurrentUser u = CurrentUser.require();
        DispenseRequest r = requests.findByIdAndHospitalId(id, u.hospitalId()).orElseThrow(NotFoundException::new);
        r.cancel();
        audit.record(u.hospitalId(), u.userId(), "DISPENSE_CANCELLED", "dispense_request", id.toString(), ip);
    }

    /** At discharge: requests the pharmacy hasn't dispensed yet are closed. */
    @Transactional
    public void cancelOpen(UUID admissionId) {
        UUID h = CurrentUser.require().hospitalId();
        requests.findByHospitalIdAndAdmissionIdAndStatus(h, admissionId, RequestStatus.NEW).forEach(DispenseRequest::cancel);
    }

    /** Waiting requests (oldest first), then the last 24 hours' dispensed and cancelled ones. */
    @Transactional(readOnly = true)
    public List<RequestRow> queue() {
        UUID h = CurrentUser.require().hospitalId();
        List<DispenseRequest> list = new ArrayList<>(requests.findByHospitalIdAndStatusOrderByRequestedAt(h, RequestStatus.NEW));
        list.addAll(requests.findByHospitalIdAndStatusInAndRequestedAtGreaterThanEqualOrderByRequestedAtDesc(h,
                EnumSet.of(RequestStatus.DISPENSED, RequestStatus.CANCELLED), Instant.now().minus(Duration.ofHours(24))));
        return rows(list);
    }

    private List<RequestRow> rows(List<DispenseRequest> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        UUID h = CurrentUser.require().hospitalId();
        Map<UUID, Long> counts = lines.findByHospitalIdAndRequestIdIn(h, list.stream().map(DispenseRequest::getId).toList()).stream()
                .collect(Collectors.groupingBy(DispenseLine::getRequestId, Collectors.counting()));
        Map<UUID, AdmissionService.AdmissionView> adm = admissions.viewsByIds(list.stream().map(DispenseRequest::getAdmissionId).collect(Collectors.toSet()));
        Map<UUID, String> names = userDirectory.names(list.stream().map(DispenseRequest::getRequestedBy).collect(Collectors.toSet()));
        return list.stream().map(r -> {
            AdmissionService.AdmissionView a = adm.get(r.getAdmissionId());
            return new RequestRow(r.getId().toString(), r.getRequestedAt(), a == null || a.bed() == null ? null : a.bed().wardName(),
                    a == null || a.bed() == null ? null : a.bed().code(), a == null || a.patient() == null ? null : a.patient().fullName(),
                    r.getAdmissionId().toString(), counts.getOrDefault(r.getId(), 0L).intValue(), r.getStatus(), names.get(r.getRequestedBy()));
        }).toList();
    }

    /** Lines with stock and the price the patient's list gives now; the totals show the payer / patient split before dispensing. */
    @Transactional(readOnly = true)
    public RequestDetail detail(UUID id) {
        UUID h = CurrentUser.require().hospitalId();
        DispenseRequest r = requests.findByIdAndHospitalId(id, h).orElseThrow(NotFoundException::new);
        Admission a = admissions.require(r.getAdmissionId());
        Terms t = pricing.terms(a);
        List<DispenseLine> ls = lines.findByHospitalIdAndRequestIdIn(h, List.of(r.getId()));
        Map<UUID, Drug> ds = drugMap(h, ls.stream().map(DispenseLine::getDrugId).collect(Collectors.toSet()));
        Map<UUID, Prescription> rx = rounds.forAdmissions(List.of(a.getId())).stream().collect(Collectors.toMap(Prescription::getId, Function.identity()));
        Map<UUID, Integer> stock = onHand(h);
        Instant now = Instant.now();
        List<LineView> out = new ArrayList<>();
        BigDecimal total = Money.ZERO;
        BigDecimal patient = Money.ZERO;
        for (DispenseLine l : ls) {
            Drug d = ds.get(l.getDrugId());
            Prescription p = rx.get(l.getPrescriptionId());
            BigDecimal unit = Money.of(pricing.price(h, t.priceListId(), ItemType.DRUG, d.getCode(), now));
            int qty = r.getStatus() == RequestStatus.DISPENSED ? l.getDispensedQty() - l.getReturnedQty() : l.getRequestedQty();
            Terms.Split sp = t.split(unit.multiply(BigDecimal.valueOf(qty)), ItemType.DRUG, d.getCode(), false);
            total = total.add(sp.amount());
            patient = patient.add(sp.patient());
            out.add(new LineView(l.getId().toString(), l.getPrescriptionId().toString(), d.getId().toString(), d.label(), p == null ? null : p.getDose(),
                    p == null ? null : p.getFrequencyCode().name(), l.getRequestedQty(), l.getDispensedQty(), l.getReturnedQty(),
                    stock.getOrDefault(d.getId(), 0), unit, sp.amount(), sp.patient()));
        }
        Map<UUID, String> names = userDirectory.names(Stream.of(r.getDispensedBy()).filter(Objects::nonNull).collect(Collectors.toSet()));
        return new RequestDetail(rows(List.of(r)).get(0), r.getNote(), t.contractName(), r.getDispensedBy() == null ? null : names.get(r.getDispensedBy()),
                r.getDispensedAt(), out, Money.of(total), Money.of(patient));
    }

    /** Takes units earliest-expiry first and charges each dispensed line to the account at the list price of this moment. */
    @Transactional
    public RequestDetail dispense(UUID id, List<DispenseInput> input, String ip) {
        CurrentUser u = CurrentUser.require();
        UUID h = u.hospitalId();
        DispenseRequest r = requests.findByIdAndHospitalId(id, h).orElseThrow(NotFoundException::new);
        if (r.getStatus() != RequestStatus.NEW) {
            throw new ConflictException("REQUEST_CLOSED", "الطلب ده اتقفل قبل كده.");
        }
        Admission a = admissions.requireActive(r.getAdmissionId());
        Map<UUID, DispenseLine> ls = lines.findByHospitalIdAndRequestIdIn(h, List.of(r.getId())).stream()
                .collect(Collectors.toMap(DispenseLine::getId, Function.identity()));
        Map<UUID, Integer> qty = new HashMap<>();
        for (DispenseInput in : input) {
            DispenseLine l = ls.get(in.lineId());
            if (l == null || in.quantity() < 0 || in.quantity() > l.getRequestedQty()) {
                throw new FieldException("lines", "الكمية المصروفة لازم تكون بين صفر والمطلوب.");
            }
            qty.put(l.getId(), in.quantity());
        }
        if (qty.values().stream().mapToInt(Integer::intValue).sum() == 0) {
            throw new FieldException("lines", "مفيش ولا صنف اتصرف. لو مش هيتصرف حاجة الغي الطلب.");
        }
        Map<UUID, Drug> ds = drugMap(h, ls.values().stream().map(DispenseLine::getDrugId).collect(Collectors.toSet()));
        LocalDate today = today();
        for (DispenseLine l : ls.values()) {
            int n = qty.getOrDefault(l.getId(), 0);
            if (n == 0) {
                continue;
            }
            Drug d = ds.get(l.getDrugId());
            List<DrugBatch> usable = batches.lockUsable(h, d.getId(), today);
            List<Fefo.Take> takes = Fefo.allocate(usable.stream().map(b -> new Fefo.Lot(b.getId(), b.getQuantity())).toList(), n);
            if (takes == null) {
                int have = usable.stream().mapToInt(DrugBatch::getQuantity).sum();
                throw new FieldException("lines", d.label() + ": المتاح " + have + " بس.");
            }
            Map<UUID, DrugBatch> byId = usable.stream().collect(Collectors.toMap(DrugBatch::getId, Function.identity()));
            for (Fefo.Take t : takes) {
                byId.get(t.batchId()).take(t.quantity());
                jdbc.update("insert into dispense_allocations (line_id, batch_id, quantity, returned) values (?, ?, ?, 0)", l.getId(), t.batchId(), t.quantity());
                movement(h, d.getId(), t.batchId(), "DISPENSE", -t.quantity(), l.getId(), null, u.userId());
            }
            UUID charge = billing.chargeItem(a, ChargeKind.DRUG, l.getId(), ItemType.DRUG, d.getCode(), d.label(), n, u.userId());
            l.dispensed(n, charge);
        }
        r.dispensed(u.userId(), Instant.now());
        audit.record(h, u.userId(), "DISPENSED", "dispense_request", id.toString(), ip);
        lines.flush();
        return detail(id);
    }

    // ---------- returns ----------

    /** What was dispensed to this patient and can still be sent back. */
    @Transactional(readOnly = true)
    public List<DispensedLine> dispensed(UUID admissionId) {
        UUID h = CurrentUser.require().hospitalId();
        Admission a = admissions.require(admissionId);
        List<DispenseRequest> rs = requests.findByHospitalIdAndAdmissionIdAndStatusOrderByDispensedAtDesc(h, a.getId(), RequestStatus.DISPENSED);
        Map<UUID, Instant> at = rs.stream().collect(Collectors.toMap(DispenseRequest::getId, DispenseRequest::getDispensedAt));
        List<DispenseLine> ls = lines.findByHospitalIdAndRequestIdIn(h, at.keySet()).stream().filter(l -> l.getDispensedQty() > 0).toList();
        Map<UUID, Integer> pending = pendingReturns(h, ls.stream().map(DispenseLine::getId).toList());
        Map<UUID, Drug> ds = drugMap(h, ls.stream().map(DispenseLine::getDrugId).collect(Collectors.toSet()));
        return ls.stream().map(l -> {
            int p = pending.getOrDefault(l.getId(), 0);
            return new DispensedLine(l.getId().toString(), ds.get(l.getDrugId()).label(), at.get(l.getRequestId()), l.getDispensedQty(),
                    l.getReturnedQty(), p, l.getDispensedQty() - l.getReturnedQty() - p);
        }).sorted(Comparator.comparing(DispensedLine::dispensedAt).reversed()).toList();
    }

    private Map<UUID, Integer> pendingReturns(UUID h, List<UUID> lineIds) {
        if (lineIds.isEmpty()) {
            return Map.of();
        }
        return returns.findByHospitalIdAndLineIdIn(h, lineIds).stream().filter(x -> x.getStatus() == ReturnStatus.PENDING)
                .collect(Collectors.groupingBy(DrugReturn::getLineId, Collectors.summingInt(DrugReturn::getQuantity)));
    }

    @Transactional
    public void requestReturn(UUID lineId, int quantity, String reason, String ip) {
        CurrentUser u = CurrentUser.require();
        DispenseLine l = lines.findByIdAndHospitalId(lineId, u.hospitalId()).orElseThrow(NotFoundException::new);
        int pending = pendingReturns(u.hospitalId(), List.of(l.getId())).getOrDefault(l.getId(), 0);
        int can = l.getDispensedQty() - l.getReturnedQty() - pending;
        if (quantity < 1 || quantity > can) {
            throw new FieldException("quantity", "ممكن ترجع لحد " + Math.max(can, 0) + " بس.");
        }
        returns.save(new DrugReturn(u.hospitalId(), l.getId(), quantity, Text.clean(reason), u.userId()));
        audit.record(u.hospitalId(), u.userId(), "RETURN_REQUESTED", "dispense_line", lineId.toString(), ip);
    }

    @Transactional(readOnly = true)
    public List<ReturnView> pendingReturns() {
        UUID h = CurrentUser.require().hospitalId();
        List<DrugReturn> rs = returns.findByHospitalIdAndStatusOrderByRequestedAt(h, ReturnStatus.PENDING);
        if (rs.isEmpty()) {
            return List.of();
        }
        Map<UUID, DispenseLine> ls = lines.findByHospitalIdAndIdIn(h, rs.stream().map(DrugReturn::getLineId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(DispenseLine::getId, Function.identity()));
        Map<UUID, UUID> admissionOfRequest = new HashMap<>();
        for (DispenseLine l : ls.values()) {
            requests.findByIdAndHospitalId(l.getRequestId(), h).ifPresent(r -> admissionOfRequest.put(l.getRequestId(), r.getAdmissionId()));
        }
        Map<UUID, AdmissionService.AdmissionView> adm = admissions.viewsByIds(new HashSet<>(admissionOfRequest.values()));
        Map<UUID, Drug> ds = drugMap(h, ls.values().stream().map(DispenseLine::getDrugId).collect(Collectors.toSet()));
        Map<UUID, String> names = userDirectory.names(rs.stream().map(DrugReturn::getRequestedBy).collect(Collectors.toSet()));
        return rs.stream().map(x -> {
            DispenseLine l = ls.get(x.getLineId());
            AdmissionService.AdmissionView a = adm.get(admissionOfRequest.get(l.getRequestId()));
            return new ReturnView(x.getId().toString(), l.getId().toString(), ds.get(l.getDrugId()).label(), x.getQuantity(), x.getReason(),
                    x.getStatus(), names.get(x.getRequestedBy()), x.getRequestedAt(), a == null || a.patient() == null ? null : a.patient().fullName(),
                    a == null || a.bed() == null ? null : a.bed().wardName(), a == null || a.bed() == null ? null : a.bed().code());
        }).toList();
    }

    /** Receiving puts the units back (latest-expiring batch first) and reduces the dispensed line on the bill. */
    @Transactional
    public void receiveReturn(UUID returnId, String ip) {
        CurrentUser u = CurrentUser.require();
        UUID h = u.hospitalId();
        DrugReturn x = returns.findByIdAndHospitalId(returnId, h).orElseThrow(NotFoundException::new);
        x.receive(u.userId(), Instant.now());
        DispenseLine l = lines.findByIdAndHospitalId(x.getLineId(), h).orElseThrow(NotFoundException::new);
        record Alloc(UUID batchId, int quantity, int returned) {
        }
        List<Alloc> allocs = jdbc.query("select a.batch_id, a.quantity, a.returned from dispense_allocations a join drug_batches b on b.id = a.batch_id "
                + "where a.line_id = ? order by b.expiry_date desc", (rs, i) -> new Alloc(rs.getObject(1, UUID.class), rs.getInt(2), rs.getInt(3)), l.getId());
        Map<UUID, DrugBatch> locked = batches.lockAll(h, allocs.stream().map(Alloc::batchId).toList()).stream()
                .collect(Collectors.toMap(DrugBatch::getId, Function.identity()));
        int left = x.getQuantity();
        for (Alloc al : allocs) {
            int n = Math.min(left, al.quantity() - al.returned());
            if (n <= 0) {
                continue;
            }
            locked.get(al.batchId()).putBack(n);
            jdbc.update("update dispense_allocations set returned = returned + ? where line_id = ? and batch_id = ?", n, l.getId(), al.batchId());
            movement(h, l.getDrugId(), al.batchId(), "RETURN", n, x.getId(), x.getReason(), u.userId());
            left -= n;
            if (left == 0) {
                break;
            }
        }
        int remaining = l.getDispensedQty() - l.getReturnedQty() - x.getQuantity();
        UUID newCharge = billing.replaceQuantity(l.getChargeId(), remaining, x.getId(), "مرتجع " + x.getQuantity(), u.userId());
        l.returned(x.getQuantity(), newCharge);
        audit.record(h, u.userId(), "RETURN_RECEIVED", "drug_return", returnId.toString(), ip);
    }
}

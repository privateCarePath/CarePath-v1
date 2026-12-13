package eg.wmsolutions.hospital.pricing;

import eg.wmsolutions.hospital.adt.Admission;
import eg.wmsolutions.hospital.audit.AuditService;
import eg.wmsolutions.hospital.billing.Money;
import eg.wmsolutions.hospital.common.ConflictException;
import eg.wmsolutions.hospital.common.FieldException;
import eg.wmsolutions.hospital.common.HospitalClock;
import eg.wmsolutions.hospital.common.NotFoundException;
import eg.wmsolutions.hospital.common.Text;
import eg.wmsolutions.hospital.identity.UserDirectory;
import eg.wmsolutions.hospital.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ContractService {
    public record ItemRef(ItemType itemType, String itemKey) {
    }

    public record TermsInput(String name, PayerKind payerKind, UUID priceListId, BigDecimal coveragePercent, BigDecimal discountPercent,
                             BigDecimal maxPerAdmission, LocalDate validFrom, LocalDate validTo, boolean active, String note,
                             List<ItemRef> exclusions) {
    }

    public record ContractView(String id, String name, PayerKind payerKind, String priceListId, String priceListName, BigDecimal coveragePercent,
                               BigDecimal discountPercent, BigDecimal maxPerAdmission, LocalDate validFrom, LocalDate validTo, boolean active,
                               boolean usableToday, String note, List<ItemRef> exclusions) {
    }

    public record ClaimView(String id, String contractId, String contractName, String admissionId, String admissionNo, String patientName,
                            BigDecimal amount, ClaimStatus status, Instant createdAt, BigDecimal settledAmount, Instant settledAt,
                            String settledBy, String reference) {
    }

    private final ContractRepository contracts;
    private final PriceListRepository lists;
    private final ContractClaimRepository claims;
    private final JdbcTemplate jdbc;
    private final UserDirectory userDirectory;
    private final AuditService audit;

    public ContractService(ContractRepository contracts, PriceListRepository lists, ContractClaimRepository claims, JdbcTemplate jdbc,
                           UserDirectory userDirectory, AuditService audit) {
        this.contracts = contracts;
        this.lists = lists;
        this.claims = claims;
        this.jdbc = jdbc;
        this.userDirectory = userDirectory;
        this.audit = audit;
    }

    private Map<UUID, List<ItemRef>> exclusions(List<UUID> contractIds) {
        Map<UUID, List<ItemRef>> out = new HashMap<>();
        if (contractIds.isEmpty()) {
            return out;
        }
        String in = contractIds.stream().map(x -> "?").collect(Collectors.joining(","));
        jdbc.query("select contract_id, item_type, item_key from contract_exclusions where contract_id in (" + in + ") order by item_key",
                rs -> {
                    out.computeIfAbsent(rs.getObject(1, UUID.class), k -> new java.util.ArrayList<>())
                            .add(new ItemRef(ItemType.valueOf(rs.getString(2)), rs.getString(3)));
                }, contractIds.toArray());
        return out;
    }

    private List<ContractView> views(List<Contract> list) {
        UUID h = CurrentUser.require().hospitalId();
        Map<UUID, String> listNames = lists.findByHospitalIdOrderByCashDescNameAsc(h).stream()
                .collect(Collectors.toMap(PriceList::getId, PriceList::getName));
        Map<UUID, List<ItemRef>> ex = exclusions(list.stream().map(Contract::getId).toList());
        LocalDate today = LocalDate.now(HospitalClock.ZONE);
        return list.stream().map(c -> new ContractView(c.getId().toString(), c.getName(), c.getPayerKind(), c.getPriceListId().toString(),
                listNames.get(c.getPriceListId()), c.getCoveragePercent(), c.getDiscountPercent(), c.getMaxPerAdmission(), c.getValidFrom(),
                c.getValidTo(), c.isActive(), c.isUsableOn(today), c.getNote(), ex.getOrDefault(c.getId(), List.of()))).toList();
    }

    @Transactional(readOnly = true)
    public List<ContractView> list() {
        return views(contracts.findByHospitalIdOrderByName(CurrentUser.require().hospitalId()));
    }

    @Transactional(readOnly = true)
    public ContractView get(UUID id) {
        return views(List.of(require(id))).get(0);
    }

    private Contract require(UUID id) {
        return contracts.findByIdAndHospitalId(id, CurrentUser.require().hospitalId()).orElseThrow(NotFoundException::new);
    }

    /** For admission: the contract must belong to this hospital, be active and be valid today. */
    @Transactional(readOnly = true)
    public Contract requireUsable(UUID id) {
        Contract c = contracts.findByIdAndHospitalId(id, CurrentUser.require().hospitalId())
                .orElseThrow(() -> new FieldException("contractId", "اختار جهة متعاقدة من القايمة."));
        if (!c.isUsableOn(LocalDate.now(HospitalClock.ZONE))) {
            throw new FieldException("contractId", "التعاقد ده موقوف أو منتهي.");
        }
        return c;
    }

    @Transactional
    public ContractView create(TermsInput in, String ip) {
        CurrentUser u = CurrentUser.require();
        if (contracts.existsByHospitalIdAndName(u.hospitalId(), in.name().strip())) {
            throw new ConflictException("CONTRACT_EXISTS", "فيه تعاقد بنفس الاسم.");
        }
        Contract c = new Contract(u.hospitalId(), in.name().strip());
        apply(c, in);
        contracts.saveAndFlush(c);
        saveExclusions(c.getId(), in.exclusions());
        audit.record(u.hospitalId(), u.userId(), "CONTRACT_CREATED", "contract", c.getId().toString(), ip);
        return get(c.getId());
    }

    /** New terms apply to items charged from now on; lines already on bills keep their split. */
    @Transactional
    public ContractView update(UUID id, TermsInput in, String ip) {
        CurrentUser u = CurrentUser.require();
        Contract c = require(id);
        apply(c, in);
        jdbc.update("delete from contract_exclusions where contract_id = ?", c.getId());
        saveExclusions(c.getId(), in.exclusions());
        audit.record(u.hospitalId(), u.userId(), "CONTRACT_UPDATED", "contract", id.toString(), ip);
        return get(id);
    }

    private void apply(Contract c, TermsInput in) {
        UUID h = CurrentUser.require().hospitalId();
        lists.findByIdAndHospitalId(in.priceListId(), h).orElseThrow(() -> new FieldException("priceListId", "اختار قايمة أسعار."));
        if (in.validTo() != null && in.validTo().isBefore(in.validFrom())) {
            throw new FieldException("validTo", "تاريخ النهاية قبل تاريخ البداية.");
        }
        c.setTerms(in.name().strip(), in.payerKind(), in.priceListId(), Money.of(in.coveragePercent()), Money.of(in.discountPercent()),
                in.maxPerAdmission() == null ? null : Money.of(in.maxPerAdmission()), in.validFrom(), in.validTo(), in.active(), Text.clean(in.note()));
    }

    private void saveExclusions(UUID contractId, List<ItemRef> refs) {
        UUID h = CurrentUser.require().hospitalId();
        Set<String> known = new HashSet<>(jdbc.queryForList("select 'SERVICE:' || code from services where hospital_id = ?", String.class, h));
        known.addAll(jdbc.queryForList("select 'SURGERY:' || code from procedures where hospital_id = ?", String.class, h));
        known.addAll(jdbc.queryForList("select 'DRUG:' || code from drugs where hospital_id = ?", String.class, h));
        List.of("FIRST", "SECOND", "ICU", "SUITE").forEach(cls -> known.add("BED:" + cls));
        Set<String> seen = new HashSet<>();
        for (ItemRef r : refs == null ? List.<ItemRef>of() : refs) {
            String k = r.itemType() + ":" + r.itemKey();
            if (!known.contains(k)) {
                throw new FieldException("exclusions", "بند مش معروف: " + r.itemKey());
            }
            if (seen.add(k)) {
                jdbc.update("insert into contract_exclusions (contract_id, item_type, item_key) values (?, ?, ?)", contractId, r.itemType().name(), r.itemKey());
            }
        }
    }

    // ---------- claims ----------

    /** At discharge: what the payer owes for this admission. */
    @Transactional
    public void openClaim(Admission a, BigDecimal amount) {
        if (a.getContractId() == null || amount.signum() <= 0 || claims.existsByHospitalIdAndAdmissionId(a.getHospitalId(), a.getId())) {
            return;
        }
        claims.save(new ContractClaim(a.getHospitalId(), a.getContractId(), a.getId(), Money.of(amount)));
    }

    @Transactional(readOnly = true)
    public List<ClaimView> claims() {
        UUID h = CurrentUser.require().hospitalId();
        List<ContractClaim> list = claims.findByHospitalIdOrderByCreatedAtDesc(h);
        Map<UUID, String> contractNames = contracts.findByHospitalIdOrderByName(h).stream().collect(Collectors.toMap(Contract::getId, Contract::getName));
        Map<UUID, String[]> adm = new HashMap<>();
        if (!list.isEmpty()) {
            String in = list.stream().map(x -> "?").collect(Collectors.joining(","));
            jdbc.query("select a.id, a.admission_no, p.full_name from admissions a join patients p on p.id = a.patient_id where a.id in (" + in + ")",
                    rs -> { adm.put(rs.getObject(1, UUID.class), new String[] {rs.getString(2), rs.getString(3)}); },
                    list.stream().map(ContractClaim::getAdmissionId).toArray());
        }
        Map<UUID, String> names = userDirectory.names(list.stream().map(ContractClaim::getSettledBy).filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet()));
        return list.stream().map(c -> {
            String[] a = adm.getOrDefault(c.getAdmissionId(), new String[2]);
            return new ClaimView(c.getId().toString(), c.getContractId().toString(), contractNames.get(c.getContractId()), c.getAdmissionId().toString(),
                    a[0], a[1], c.getAmount(), c.getStatus(), c.getCreatedAt(), c.getSettledAmount(), c.getSettledAt(),
                    c.getSettledBy() == null ? null : names.get(c.getSettledBy()), c.getReference());
        }).toList();
    }

    @Transactional
    public void settle(UUID claimId, BigDecimal received, String reference, String ip) {
        CurrentUser u = CurrentUser.require();
        ContractClaim c = claims.findByIdAndHospitalId(claimId, u.hospitalId()).orElseThrow(NotFoundException::new);
        if (received.compareTo(c.getAmount()) > 0) {
            throw new FieldException("amount", "المبلغ المستلم أكبر من المطالبة.");
        }
        c.settle(Money.of(received), Text.clean(reference), u.userId(), Instant.now());
        audit.record(u.hospitalId(), u.userId(), "CLAIM_SETTLED", "claim", claimId.toString(), ip);
    }
}

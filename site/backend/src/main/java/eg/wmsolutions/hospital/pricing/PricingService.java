package eg.wmsolutions.hospital.pricing;

import eg.wmsolutions.hospital.adt.Admission;
import eg.wmsolutions.hospital.audit.AuditService;
import eg.wmsolutions.hospital.common.ConflictException;
import eg.wmsolutions.hospital.common.FieldException;
import eg.wmsolutions.hospital.common.HospitalClock;
import eg.wmsolutions.hospital.common.NotFoundException;
import eg.wmsolutions.hospital.common.Text;
import eg.wmsolutions.hospital.identity.HospitalCreatedEvent;
import eg.wmsolutions.hospital.identity.UserDirectory;
import eg.wmsolutions.hospital.security.CurrentUser;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Price lists and their versions, and the price of an item on a list at a moment. */
@Service
public class PricingService {
    public record Line(ItemType itemType, String itemKey, String name, String group, BigDecimal price) {
    }

    public record LineInput(ItemType itemType, String itemKey, BigDecimal price) {
    }

    public record VersionView(String id, int versionNo, Instant validFrom, VersionStatus status, String note, String createdBy,
                              Instant createdAt, String decidedBy) {
    }

    public record ListView(String id, String name, boolean cash, boolean active, VersionView current, VersionView pending) {
    }

    public record ListDetail(ListView list, List<VersionView> versions, String shownVersionId, List<Line> lines) {
    }

    private final PriceListRepository lists;
    private final PriceListVersionRepository versions;
    private final ContractRepository contracts;
    private final JdbcTemplate jdbc;
    private final UserDirectory userDirectory;
    private final AuditService audit;

    public PricingService(PriceListRepository lists, PriceListVersionRepository versions, ContractRepository contracts, JdbcTemplate jdbc,
                          UserDirectory userDirectory, AuditService audit) {
        this.lists = lists;
        this.versions = versions;
        this.contracts = contracts;
        this.jdbc = jdbc;
        this.userDirectory = userDirectory;
        this.audit = audit;
    }

    /** Runs after the catalog and bed rates are seeded (Order 1 and 2): the cash list starts from those prices. */
    @EventListener
    @Order(3)
    public void onHospitalCreated(HospitalCreatedEvent e) {
        PriceList cash = lists.save(new PriceList(e.hospitalId(), "قائمة أسعار النقدي", true));
        PriceListVersion v = new PriceListVersion(e.hospitalId(), cash.getId(), 1, Instant.EPOCH, "الأسعار الأولية", null);
        v.decide(true, null, Instant.EPOCH);
        versions.save(v);
        versions.flush();
        jdbc.update("insert into price_list_lines (version_id, item_type, item_key, price) "
                + "select ?, 'SERVICE', code, price from services where hospital_id = ?", v.getId(), e.hospitalId());
        jdbc.update("insert into price_list_lines (version_id, item_type, item_key, price) "
                + "select ?, 'BED', bed_class, daily_rate from bed_class_rates where hospital_id = ?", v.getId(), e.hospitalId());
        jdbc.update("insert into price_list_lines (version_id, item_type, item_key, price) "
                + "select ?, 'SURGERY', code, price from procedures where hospital_id = ?", v.getId(), e.hospitalId());
        jdbc.update("insert into price_list_lines (version_id, item_type, item_key, price) "
                + "select ?, 'DRUG', code, price from drugs where hospital_id = ?", v.getId(), e.hospitalId());
    }

    /** Every item a price list can hold in this hospital, as TYPE:KEY. */
    public Set<String> knownKeys(UUID hospitalId) {
        Set<String> known = new HashSet<>(jdbc.queryForList("select 'SERVICE:' || code from services where hospital_id = ?", String.class, hospitalId));
        known.addAll(jdbc.queryForList("select 'SURGERY:' || code from procedures where hospital_id = ?", String.class, hospitalId));
        known.addAll(jdbc.queryForList("select 'DRUG:' || code from drugs where hospital_id = ?", String.class, hospitalId));
        List.of("FIRST", "SECOND", "ICU", "SUITE").forEach(c -> known.add("BED:" + c));
        return known;
    }

    // ---------- prices ----------

    UUID cashListId(UUID hospitalId) {
        return lists.findByHospitalIdAndCashTrue(hospitalId).map(PriceList::getId)
                .orElseThrow(() -> new IllegalStateException("hospital without cash price list"));
    }

    private Optional<UUID> versionAt(UUID listId, Instant at) {
        List<UUID> ids = jdbc.queryForList("select id from price_list_versions where price_list_id = ? and status = 'ACTIVE' and valid_from <= ? "
                + "order by valid_from desc, version_no desc limit 1", UUID.class, listId, Timestamp.from(at));
        return ids.stream().findFirst();
    }

    private Optional<BigDecimal> lineIn(UUID versionId, ItemType type, String key) {
        List<BigDecimal> p = jdbc.queryForList("select price from price_list_lines where version_id = ? and item_type = ? and item_key = ?",
                BigDecimal.class, versionId, type.name(), key);
        return p.stream().findFirst();
    }

    /** The price on a list at a moment; an item the list does not have falls back to the cash list, then to zero. */
    @Transactional(readOnly = true)
    public BigDecimal price(UUID hospitalId, UUID listId, ItemType type, String key, Instant at) {
        UUID cash = cashListId(hospitalId);
        UUID list = listId == null ? cash : listId;
        Optional<BigDecimal> found = versionAt(list, at).flatMap(v -> lineIn(v, type, key));
        if (found.isEmpty() && !list.equals(cash)) {
            found = versionAt(cash, at).flatMap(v -> lineIn(v, type, key));
        }
        return found.orElse(BigDecimal.ZERO);
    }

    /** The terms that apply to an admission now: its contract, or cash. */
    @Transactional(readOnly = true)
    public Terms terms(Admission a) {
        if (a.getContractId() == null) {
            return Terms.CASH;
        }
        Contract c = contracts.findByIdAndHospitalId(a.getContractId(), a.getHospitalId()).orElseThrow(NotFoundException::new);
        Set<String> ex = new HashSet<>(jdbc.queryForList("select item_type || ':' || item_key from contract_exclusions where contract_id = ?",
                String.class, c.getId()));
        return new Terms(c.getId(), c.getName(), c.getPriceListId(), c.getCoveragePercent(), c.getDiscountPercent(), c.getMaxPerAdmission(), ex);
    }

    // ---------- lists and versions ----------

    private VersionView view(PriceListVersion v, Map<UUID, String> names) {
        return v == null ? null : new VersionView(v.getId().toString(), v.getVersionNo(), v.getValidFrom(), v.getStatus(), v.getNote(),
                v.getCreatedBy() == null ? null : names.get(v.getCreatedBy()), v.getCreatedAt(),
                v.getDecidedBy() == null ? null : names.get(v.getDecidedBy()));
    }

    private ListView listView(PriceList l, List<PriceListVersion> vs, Map<UUID, String> names, Instant now) {
        PriceListVersion current = vs.stream().filter(v -> v.getStatus() == VersionStatus.ACTIVE && !v.getValidFrom().isAfter(now))
                .max((x, y) -> x.getValidFrom().equals(y.getValidFrom()) ? Integer.compare(x.getVersionNo(), y.getVersionNo())
                        : x.getValidFrom().compareTo(y.getValidFrom())).orElse(null);
        PriceListVersion pending = vs.stream().filter(v -> v.getStatus() == VersionStatus.PENDING
                || (v.getStatus() == VersionStatus.ACTIVE && v.getValidFrom().isAfter(now))).findFirst().orElse(null);
        return new ListView(l.getId().toString(), l.getName(), l.isCash(), l.isActive(), view(current, names), view(pending, names));
    }

    private Map<UUID, String> names(List<PriceListVersion> vs) {
        return userDirectory.names(vs.stream().flatMap(v -> java.util.stream.Stream.of(v.getCreatedBy(), v.getDecidedBy()))
                .filter(Objects::nonNull).collect(Collectors.toSet()));
    }

    @Transactional(readOnly = true)
    public List<ListView> lists() {
        UUID h = CurrentUser.require().hospitalId();
        Instant now = Instant.now();
        List<ListView> out = new ArrayList<>();
        for (PriceList l : lists.findByHospitalIdOrderByCashDescNameAsc(h)) {
            List<PriceListVersion> vs = versions.findByHospitalIdAndPriceListIdOrderByVersionNoDesc(h, l.getId());
            out.add(listView(l, vs, names(vs), now));
        }
        return out;
    }

    /** Lines of one version (default: the one in force now) with readable names, grouped stay / lab / radiology / procedures. */
    @Transactional(readOnly = true)
    public ListDetail detail(UUID listId, UUID versionId) {
        UUID h = CurrentUser.require().hospitalId();
        PriceList l = lists.findByIdAndHospitalId(listId, h).orElseThrow(NotFoundException::new);
        List<PriceListVersion> vs = versions.findByHospitalIdAndPriceListIdOrderByVersionNoDesc(h, l.getId());
        Map<UUID, String> names = names(vs);
        ListView lv = listView(l, vs, names, Instant.now());
        UUID shown = versionId != null ? versionId
                : lv.current() != null ? UUID.fromString(lv.current().id()) : vs.isEmpty() ? null : vs.get(0).getId();
        if (shown != null && vs.stream().noneMatch(v -> v.getId().equals(shown))) {
            throw new NotFoundException();
        }
        return new ListDetail(lv, vs.stream().map(v -> view(v, names)).toList(), shown == null ? null : shown.toString(),
                shown == null ? List.of() : lines(h, shown));
    }

    List<Line> lines(UUID hospitalId, UUID versionId) {
        Map<String, BigDecimal> prices = new LinkedHashMap<>();
        jdbc.query("select item_type, item_key, price from price_list_lines where version_id = ?",
                rs -> { prices.put(rs.getString(1) + ":" + rs.getString(2), rs.getBigDecimal(3)); }, versionId);
        List<Line> out = new ArrayList<>();
        for (String cls : List.of("FIRST", "SECOND", "ICU", "SUITE")) {
            out.add(new Line(ItemType.BED, cls, "إقامة " + bedClassAr(cls) + " (الليلة)", "BED", prices.get("BED:" + cls)));
        }
        jdbc.query("select code, name_ar, category from services where hospital_id = ? and active order by sort_order",
                rs -> {
                    out.add(new Line(ItemType.SERVICE, rs.getString(1), rs.getString(2), rs.getString(3), prices.get("SERVICE:" + rs.getString(1))));
                }, hospitalId);
        jdbc.query("select code, name_ar from procedures where hospital_id = ? and active order by sort_order",
                rs -> {
                    out.add(new Line(ItemType.SURGERY, rs.getString(1), rs.getString(2), "SURGERY", prices.get("SURGERY:" + rs.getString(1))));
                }, hospitalId);
        jdbc.query("select code, name || ' ' || strength from drugs where hospital_id = ? and active order by sort_order",
                rs -> {
                    out.add(new Line(ItemType.DRUG, rs.getString(1), rs.getString(2), "DRUG", prices.get("DRUG:" + rs.getString(1))));
                }, hospitalId);
        return out;
    }

    public static String bedClassAr(String cls) {
        return switch (cls) {
            case "FIRST" -> "درجة أولى";
            case "SECOND" -> "درجة تانية";
            case "ICU" -> "رعاية مركزة";
            case "SUITE" -> "جناح";
            default -> cls;
        };
    }

    /** A new list starts as a copy of the cash prices in force, waiting for approval. */
    @Transactional
    public ListView createList(String name, String ip) {
        CurrentUser u = CurrentUser.require();
        String clean = name.strip();
        if (lists.existsByHospitalIdAndName(u.hospitalId(), clean)) {
            throw new ConflictException("LIST_EXISTS", "فيه قايمة أسعار بنفس الاسم.");
        }
        PriceList l = lists.save(new PriceList(u.hospitalId(), clean, false));
        PriceListVersion v = versions.save(new PriceListVersion(u.hospitalId(), l.getId(), 1, Instant.now(), "نسخة من أسعار النقدي", u.userId()));
        versions.flush();
        versionAt(cashListId(u.hospitalId()), Instant.now()).ifPresent(src -> jdbc.update(
                "insert into price_list_lines (version_id, item_type, item_key, price) select ?, item_type, item_key, price from price_list_lines where version_id = ?",
                v.getId(), src));
        audit.record(u.hospitalId(), u.userId(), "PRICE_LIST_CREATED", "price_list", l.getId().toString(), ip);
        List<PriceListVersion> vs = List.of(v);
        return listView(l, vs, names(vs), Instant.now());
    }

    /** A new price table, effective from a date (Cairo midnight) once approved, never in the past. Items left out keep their price. */
    @Transactional
    public VersionView newVersion(UUID listId, LocalDate validFrom, String note, List<LineInput> input, String ip) {
        CurrentUser u = CurrentUser.require();
        UUID h = u.hospitalId();
        PriceList l = lists.findByIdAndHospitalId(listId, h).orElseThrow(NotFoundException::new);
        LocalDate today = LocalDate.now(HospitalClock.ZONE);
        if (validFrom.isBefore(today)) {
            throw new FieldException("validFrom", "الأسعار الجديدة تبدأ من النهارده أو بعد كده، مش بأثر رجعي.");
        }
        Set<String> known = knownKeys(h);
        Set<String> seen = new HashSet<>();
        for (LineInput in : input) {
            String k = in.itemType() + ":" + in.itemKey();
            if (!known.contains(k) || !seen.add(k)) {
                throw new FieldException("lines", "فيه بند مش معروف أو متكرر: " + in.itemKey());
            }
        }
        int next = versions.findByHospitalIdAndPriceListIdOrderByVersionNoDesc(h, l.getId()).stream()
                .mapToInt(PriceListVersion::getVersionNo).max().orElse(0) + 1;
        PriceListVersion v = versions.save(new PriceListVersion(h, l.getId(), next, validFrom.atStartOfDay(HospitalClock.ZONE).toInstant(),
                Text.clean(note), u.userId()));
        versions.flush();
        for (LineInput in : input) {
            jdbc.update("insert into price_list_lines (version_id, item_type, item_key, price) values (?, ?, ?, ?)",
                    v.getId(), in.itemType().name(), in.itemKey(), in.price());
        }
        // Items not in the new table keep the price they have now, so a version is always a complete list.
        versionAt(l.getId(), Instant.now()).ifPresent(current -> jdbc.update(
                "insert into price_list_lines (version_id, item_type, item_key, price) select ?, c.item_type, c.item_key, c.price "
                        + "from price_list_lines c where c.version_id = ? and not exists (select 1 from price_list_lines n "
                        + "where n.version_id = ? and n.item_type = c.item_type and n.item_key = c.item_key)",
                v.getId(), current, v.getId()));
        audit.record(h, u.userId(), "PRICE_VERSION_CREATED", "price_list", listId.toString(), ip);
        return view(v, userDirectory.names(List.of(u.userId())));
    }

    @Transactional
    public void decide(UUID versionId, boolean approve, String ip) {
        CurrentUser u = CurrentUser.require();
        PriceListVersion v = versions.findByIdAndHospitalId(versionId, u.hospitalId()).orElseThrow(NotFoundException::new);
        v.decide(approve, u.userId(), Instant.now());
        audit.record(u.hospitalId(), u.userId(), approve ? "PRICE_VERSION_APPROVED" : "PRICE_VERSION_REJECTED", "price_version",
                versionId.toString(), ip);
    }
}

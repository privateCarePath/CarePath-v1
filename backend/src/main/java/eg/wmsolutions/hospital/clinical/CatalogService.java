package eg.wmsolutions.hospital.clinical;

import eg.wmsolutions.hospital.identity.HospitalCreatedEvent;
import eg.wmsolutions.hospital.security.CurrentUser;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The hospital's list of tests and procedures. New hospitals start from the default catalog (Flyway V5). */
@Service
public class CatalogService {
    public record ParameterView(String id, String name, String unit, BigDecimal refLow, BigDecimal refHigh) {
    }

    public record ServiceView(String id, String code, String nameAr, String nameEn, ServiceCategory category, String specimen,
                              BigDecimal price, List<ParameterView> parameters) {
    }

    private final ServiceItemRepository services;
    private final ServiceParameterRepository parameters;
    private final JdbcTemplate jdbc;

    public CatalogService(ServiceItemRepository services, ServiceParameterRepository parameters, JdbcTemplate jdbc) {
        this.services = services;
        this.parameters = parameters;
        this.jdbc = jdbc;
    }

    /** Runs inside the hospital-creation transaction, so a hospital never exists without its catalog. */
    @EventListener
    @org.springframework.core.annotation.Order(1)
    public void onHospitalCreated(HospitalCreatedEvent event) {
        jdbc.update("insert into services (id, hospital_id, code, name_ar, name_en, category, specimen, active, sort_order, price) "
                + "select gen_random_uuid(), ?, code, name_ar, name_en, category, specimen, true, sort_order, price from default_services",
                event.hospitalId());
        jdbc.update("insert into service_parameters (id, hospital_id, service_id, name, unit, ref_low, ref_high, sort_order) "
                + "select gen_random_uuid(), s.hospital_id, s.id, p.name, p.unit, p.ref_low, p.ref_high, p.sort_order "
                + "from services s join default_service_parameters p on p.service_code = s.code where s.hospital_id = ?",
                event.hospitalId());
    }

    /** For billing: a service of the given order's hospital (no user context needed: called from an event). */
    @Transactional(readOnly = true)
    public ServiceItem requireService(UUID id) {
        return services.findById(id).orElseThrow(eg.wmsolutions.hospital.common.NotFoundException::new);
    }

    /** The catalog is small (tens of items), so it is filtered in memory. */
    @Transactional(readOnly = true)
    public List<ServiceView> search(ServiceCategory category, String query) {
        UUID h = CurrentUser.require().hospitalId();
        String q = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        List<ServiceItem> found = services.findByHospitalIdAndActiveTrueOrderBySortOrder(h).stream()
                .filter(s -> category == null || s.getCategory() == category)
                .filter(s -> q.isEmpty() || s.getCode().toLowerCase(Locale.ROOT).contains(q) || s.getNameAr().contains(q)
                        || (s.getNameEn() != null && s.getNameEn().toLowerCase(Locale.ROOT).contains(q)))
                .toList();
        Map<UUID, List<ParameterView>> params = parameters
                .findByHospitalIdAndServiceIdInOrderBySortOrder(h, found.stream().map(ServiceItem::getId).toList()).stream()
                .collect(Collectors.groupingBy(ServiceParameter::getServiceId, Collectors.mapping(
                        p -> new ParameterView(p.getId().toString(), p.getName(), p.getUnit(), p.getRefLow(), p.getRefHigh()),
                        Collectors.toList())));
        return found.stream().map(s -> new ServiceView(s.getId().toString(), s.getCode(), s.getNameAr(), s.getNameEn(), s.getCategory(),
                s.getSpecimen(), s.getPrice(), params.getOrDefault(s.getId(), List.of()))).toList();
    }
}

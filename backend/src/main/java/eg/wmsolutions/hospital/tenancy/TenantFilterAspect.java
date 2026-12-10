package eg.wmsolutions.hospital.tenancy;

import eg.wmsolutions.hospital.security.CurrentUser;
import jakarta.persistence.EntityManager;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.hibernate.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Turns the tenant filter on inside every transactional service call made by a signed-in user. */
@Aspect
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class TenantFilterAspect {
    private static final Logger log = LoggerFactory.getLogger(TenantFilterAspect.class);
    private final EntityManager entityManager;
    private volatile boolean warned;

    public TenantFilterAspect(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Before("@within(org.springframework.transaction.annotation.Transactional) || @annotation(org.springframework.transaction.annotation.Transactional)")
    public void enableTenantFilter() {
        CurrentUser.current().ifPresent(u -> {
            try {
                entityManager.unwrap(Session.class)
                        .enableFilter(TenantScopedEntity.FILTER)
                        .setParameter("hospitalId", u.hospitalId());
            } catch (RuntimeException e) {
                // Queries stay scoped explicitly by hospital_id; the filter is the second guard. Say so loudly, once.
                if (!warned) {
                    warned = true;
                    log.warn("Tenant filter could not be enabled; relying on explicit hospital_id scoping", e);
                }
            }
        });
    }
}

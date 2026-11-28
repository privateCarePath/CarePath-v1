package com.carepath.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.support.JpaEntityInformation;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;

/**
 * Default implementation behind every Spring Data repository in this
 * application (wired via {@code @EnableJpaRepositories(repositoryBaseClass = ...)}).
 * Its whole job is to close a specific hole in tenant isolation.
 *
 * <p><strong>Why this exists.</strong> Hibernate's {@code @Filter} is applied to
 * queries (HQL/JPQL/Criteria) and collection loads, but <em>not</em> to a direct
 * primary-key load via {@link EntityManager#find}. Spring Data's stock
 * {@code findById}/{@code existsById} use {@code find}, so with only the filter
 * enabled a call like {@code findById(otherFacilitysRowId)} would return the
 * other facility's row — a cross-facility leak, and exactly the case the
 * isolation tests assert against.
 *
 * <p>These overrides re-express by-id lookups as criteria queries, which the
 * enabled filter <em>does</em> rewrite with {@code facility_id = :facilityId}.
 * A cross-tenant id therefore matches no row and yields {@link Optional#empty()}.
 * The filter itself is switched on per call by
 * {@link com.carepath.tenant.TenantFilterAspect}.
 */
public class TenantAwareJpaRepository<T, ID> extends SimpleJpaRepository<T, ID> {

    private final EntityManager entityManager;
    private final JpaEntityInformation<T, ?> entityInformation;

    public TenantAwareJpaRepository(JpaEntityInformation<T, ?> entityInformation, EntityManager entityManager) {
        super(entityInformation, entityManager);
        this.entityManager = entityManager;
        this.entityInformation = entityInformation;
    }

    @Override
    public Optional<T> findById(ID id) {
        if (id == null) {
            return Optional.empty();
        }
        CriteriaBuilder builder = entityManager.getCriteriaBuilder();
        CriteriaQuery<T> query = builder.createQuery(getDomainClass());
        Root<T> root = query.from(getDomainClass());
        String idAttribute = entityInformation.getIdAttribute().getName();
        query.select(root).where(builder.equal(root.get(idAttribute), id));
        return entityManager.createQuery(query).getResultList().stream().findFirst();
    }

    @Override
    public boolean existsById(ID id) {
        return findById(id).isPresent();
    }
}

package com.carepath.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.support.JpaEntityInformation;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;

import com.carepath.tenant.TenantIsolationException;

import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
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
/*
 * Id rule: tenant-scoped entities must use a generated id ({@code @GeneratedValue})
 * or implement {@code Persistable}/a nullable {@code @Version}, so that
 * {@code isNew} is true on insert. {@link #save} treats a non-new entity as an
 * update and requires it to be visible, so an app-assigned id would be refused.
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

    /**
     * Reference loads bypass the filter in Hibernate; route them through the filtered lookup.
     *
     * <p><strong>Eager, unlike the JPA contract.</strong> Spring Data's default returns
     * a lazy proxy and never touches the database. This override runs one SELECT
     * immediately and, when the row is missing or belongs to another facility, throws
     * {@link EntityNotFoundException} at once, which Spring's repository exception
     * translation surfaces as {@code JpaObjectRetrievalFailureException}. Callers that
     * used {@code getReferenceById} only to set a foreign key pay a query, and get a
     * translated "not found" instead of a constraint violation at flush.
     */
    @Override
    public T getReferenceById(ID id) {
        return findById(id).orElseThrow(() -> new EntityNotFoundException(
                getDomainClass().getSimpleName() + " not found: " + id));
    }

    @Override
    @SuppressWarnings("deprecation")
    public T getById(ID id) {
        return getReferenceById(id);
    }

    @Override
    @SuppressWarnings("deprecation")
    public T getOne(ID id) {
        return getReferenceById(id);
    }

    /**
     * SimpleJpaRepository.delete uses em.find, which ignores the filter. An entity
     * not visible to the current tenant is refused, and the row is left alone.
     * deleteAll(Iterable) delegates here.
     */
    @Override
    @Transactional
    public void delete(T entity) {
        if (entityInformation.isNew(entity)) {
            return;
        }
        requireVisible(entity);
        super.delete(entity);
    }

    /**
     * A detached entity carrying another facility's id and a spoofed facility_id
     * would otherwise be merged into that row (merge loads by primary key, ignoring
     * the filter, and the spoofed value then satisfies the @PreUpdate guard).
     */
    @Override
    @Transactional
    public <S extends T> S save(S entity) {
        if (!entityInformation.isNew(entity)) {
            if (findById(idOf(entity)).isEmpty()) {
                throw new TenantIsolationException("Refusing to save " + getDomainClass().getSimpleName()
                        + " " + idOf(entity) + ": not visible to the current tenant");
            }
        }
        return super.save(entity);
    }

    private void requireVisible(T entity) {
        ID id = idOf(entity);
        if (findById(id).isEmpty()) {
            throw new EntityNotFoundException(getDomainClass().getSimpleName() + " not found: " + id);
        }
    }

    @SuppressWarnings("unchecked")
    private ID idOf(T entity) {
        return (ID) entityInformation.getId(entity);
    }

    @Override
    public boolean existsById(ID id) {
        return findById(id).isPresent();
    }
}

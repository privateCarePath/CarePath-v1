package com.carepath.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.repository.NoRepositoryBean;

/**
 * Marker base interface for every repository whose entity is scoped to a
 * facility. It exists so that:
 *
 * <ul>
 *   <li>{@link com.carepath.tenant.TenantFilterAspect} can pick out exactly the
 *       tenant-scoped repositories with a single pointcut and enable the
 *       Hibernate tenant filter around their calls; and</li>
 *   <li>they inherit the by-id behaviour of
 *       {@link TenantAwareJpaRepository}, which keeps {@code findById}/{@code
 *       existsById} honouring the filter (see that class for why the default
 *       implementation would not).</li>
 * </ul>
 *
 * Annotated {@link NoRepositoryBean} so Spring Data does not try to instantiate
 * it directly.
 */
@NoRepositoryBean
public interface TenantScopedRepository<T, ID> extends JpaRepository<T, ID> {
}

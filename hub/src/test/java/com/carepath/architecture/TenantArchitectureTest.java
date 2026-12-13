package com.carepath.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import com.carepath.domain.TenantProbe;
import com.carepath.domain.TenantScopedEntity;
import com.carepath.repository.TenantScopedRepository;

import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Version;

import org.hibernate.annotations.Filter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.domain.Persistable;
import org.springframework.data.repository.Repository;

/**
 * Guards future entities and repositories: a new tenant-scoped table cannot
 * silently ship without the filter, or behind an unscoped repository.
 */
class TenantArchitectureTest {

    private static List<Class<?>> scan(Class<?> assignableTo) {
        var provider = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition definition) {
                return true; // include interfaces and abstract classes
            }
        };
        provider.addIncludeFilter(new AssignableTypeFilter(assignableTo));
        List<Class<?>> classes = new ArrayList<>();
        for (var bd : provider.findCandidateComponents("com.carepath")) {
            try {
                Class<?> c = Class.forName(bd.getBeanClassName());
                if (c.getEnclosingClass() != TenantArchitectureTest.class) { // skip rule fixtures
                    classes.add(c);
                }
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException(e);
            }
        }
        return classes;
    }

    private static List<Class<?>> tenantEntities() {
        return scan(TenantScopedEntity.class).stream()
                .filter(c -> c != TenantScopedEntity.class)
                .toList();
    }

    @Test
    void everyTenantScopedEntityDeclaresTheFacilityFilter() {
        var entities = tenantEntities();
        assertThat(entities).as("at least the probe entity is found").isNotEmpty();
        for (Class<?> entity : entities) {
            Filter[] filters = entity.getAnnotationsByType(Filter.class);
            assertThat(filters).as(entity.getName() + " must carry @Filter(facilityFilter)")
                    .anyMatch(f -> f.name().equals(TenantScopedEntity.FILTER_NAME)
                            && f.condition().equals(TenantScopedEntity.TENANT_FILTER_CONDITION));
        }
    }

    @Test
    void everyRepositoryOfATenantScopedEntityIsTenantScoped() {
        var repositories = scan(Repository.class).stream()
                .filter(Class::isInterface)
                .filter(c -> c != TenantScopedRepository.class)
                .toList();
        int checked = 0;
        for (Class<?> repo : repositories) {
            Class<?> domain = ResolvableType.forClass(repo).as(Repository.class).getGeneric(0).resolve();
            if (domain != null && TenantScopedEntity.class.isAssignableFrom(domain)) {
                checked++;
                assertThat(TenantScopedRepository.class.isAssignableFrom(repo))
                        .as(repo.getName() + " manages tenant-scoped " + domain.getSimpleName()
                                + " and must extend TenantScopedRepository")
                        .isTrue();
            }
        }
        assertThat(checked).as("at least the probe repository is checked").isPositive();
    }

    /** Rule checker, exposed so a fixture can prove it catches meta-annotated native queries. */
    static List<String> nativeQueryViolations(Class<?> repo) {
        List<String> violations = new ArrayList<>();
        for (Method m : repo.getMethods()) { // includes inherited interface methods
            Query q = AnnotatedElementUtils.findMergedAnnotation(m, Query.class);
            if (q != null && q.nativeQuery()) {
                violations.add(repo.getName() + "#" + m.getName());
            }
        }
        return violations;
    }

    @Test
    void noNativeQueryOnTenantScopedRepositories() {
        // Native SQL bypasses the Hibernate filter. Banned for now; A1/A2 revisit with
        // the rule "native SQL must carry an explicit facility predicate".
        for (Class<?> repo : scan(TenantScopedRepository.class)) {
            assertThat(nativeQueryViolations(repo)).as("native queries on " + repo.getName()).isEmpty();
        }
    }

    /** Never a bean: lives outside Spring's repository scanning because it is a nested test type. */
    interface BadNativeFixture extends TenantScopedRepository<TenantProbe, Long> {
        @NativeQuery("select * from tenant_probe")
        List<TenantProbe> everything();
    }

    interface BadQueryFixture extends TenantScopedRepository<TenantProbe, Long> {
        @Query(value = "select * from tenant_probe", nativeQuery = true)
        List<TenantProbe> everything();
    }

    interface InheritingFixture extends BadNativeFixture {
    }

    @Test
    void nativeQueryRuleCatchesNativeQueryAnnotationAndInheritedMethods() {
        assertThat(nativeQueryViolations(BadNativeFixture.class)).isNotEmpty();
        assertThat(nativeQueryViolations(BadQueryFixture.class)).isNotEmpty();
        assertThat(nativeQueryViolations(InheritingFixture.class)).isNotEmpty();
    }

    /**
     * Rule checker: a tenant entity's {@code isNew} must be reliable, or a save of a
     * spoofed id becomes a merge into another facility's row. Accepted: a generated
     * {@code @Id} on a field or a getter, a {@code @Version} attribute (Spring Data
     * uses it for {@code isNew}), or {@link Persistable}. Exposed for the fixtures.
     */
    static boolean hasReliableIsNew(Class<?> entity) {
        if (Persistable.class.isAssignableFrom(entity)) {
            return true;
        }
        for (Class<?> c = entity; c != null; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if ((f.isAnnotationPresent(Id.class) && f.isAnnotationPresent(GeneratedValue.class))
                        || f.isAnnotationPresent(Version.class)) {
                    return true;
                }
            }
            for (Method m : c.getDeclaredMethods()) {
                if ((m.isAnnotationPresent(Id.class) && m.isAnnotationPresent(GeneratedValue.class))
                        || m.isAnnotationPresent(Version.class)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Test
    void everyTenantScopedEntityHasAGeneratedIdOrIsPersistable() {
        for (Class<?> entity : tenantEntities()) {
            assertThat(hasReliableIsNew(entity))
                    .as(entity.getName() + " needs a generated @Id (field or getter), @Version, or Persistable")
                    .isTrue();
        }
    }

    /** Fixtures (A0 carry): the id rule accepts a getter-placed id and a @Version. */
    static class GetterIdFixture {
        private Long id;

        @Id
        @GeneratedValue
        Long getId() {
            return id;
        }
    }

    static class VersionFixture {
        @Id
        private Long id;

        @Version
        private Long version;
    }

    static class AssignedIdFixture {
        @Id
        private Long id;
    }

    @Test
    void idRuleAcceptsGetterIdAndVersion_andRejectsAnAssignedId() {
        assertThat(hasReliableIsNew(GetterIdFixture.class)).isTrue();
        assertThat(hasReliableIsNew(VersionFixture.class)).isTrue();
        assertThat(hasReliableIsNew(AssignedIdFixture.class)).isFalse();
    }
}

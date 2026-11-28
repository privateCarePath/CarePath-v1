package com.carepath.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import com.carepath.domain.TenantScopedEntity;
import com.carepath.repository.TenantScopedRepository;

import org.hibernate.annotations.Filter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.ResolvableType;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.data.jpa.repository.Query;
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
                classes.add(Class.forName(bd.getBeanClassName()));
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
                    .anyMatch(f -> f.name().equals(TenantScopedEntity.FILTER_NAME));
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

    @Test
    void noNativeQueryOnTenantScopedRepositories() {
        // Native SQL bypasses the Hibernate filter. Banned for now; A1/A2 revisit with
        // the rule "native SQL must carry an explicit facility predicate".
        for (Class<?> repo : scan(TenantScopedRepository.class)) {
            for (Method m : repo.getDeclaredMethods()) {
                Query q = m.getAnnotation(Query.class);
                assertThat(q != null && q.nativeQuery())
                        .as(repo.getName() + "#" + m.getName() + " uses a native query")
                        .isFalse();
            }
        }
    }
}

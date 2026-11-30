package com.carepath.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.scheduling.annotation.Scheduled;

/** Scheduled jobs must be cluster-safe: every one takes a named ShedLock. */
class ArchitectureTest {

    /** Every class under com.carepath on the test classpath (main and test), minus this class's fixtures. */
    private static List<Class<?>> carepathClasses() {
        var provider = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition definition) {
                return true;
            }
        };
        provider.addIncludeFilter((reader, factory) -> true);
        List<Class<?>> classes = new ArrayList<>();
        for (var bd : provider.findCandidateComponents("com.carepath")) {
            try {
                Class<?> c = Class.forName(bd.getBeanClassName(), false, ArchitectureTest.class.getClassLoader());
                if (c.getEnclosingClass() != ArchitectureTest.class) { // skip rule fixtures
                    classes.add(c);
                }
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException(e);
            }
        }
        return classes;
    }

    /** Rule checker, exposed so fixtures can prove it catches violations. */
    static List<String> scheduledLockViolations(Class<?> type) {
        List<String> violations = new ArrayList<>();
        for (Method m : type.getDeclaredMethods()) {
            if (!AnnotatedElementUtils.hasAnnotation(m, Scheduled.class)
                    && !AnnotatedElementUtils.hasAnnotation(m, org.springframework.scheduling.annotation.Schedules.class)) {
                continue;
            }
            String id = type.getName() + "#" + m.getName();
            SchedulerLock lock = AnnotatedElementUtils.findMergedAnnotation(m, SchedulerLock.class);
            if (lock == null) {
                violations.add(id + " lacks @SchedulerLock");
            } else if (lock.name().isBlank()) {
                violations.add(id + " has a blank lock name");
            } else if (!lock.name().equals(type.getSimpleName() + "." + m.getName())) {
                violations.add(id + " lock name must be " + type.getSimpleName() + "." + m.getName()
                        + " but is " + lock.name());
            }
        }
        return violations;
    }

    @Test
    void scanSeesMainClasses() {
        assertThat(carepathClasses()).extracting(Class::getName).contains("com.carepath.CarePathApplication");
    }

    @Test
    void everyScheduledMethodHasSchedulerLock() {
        for (Class<?> c : carepathClasses()) {
            assertThat(scheduledLockViolations(c)).as("scheduled methods of " + c.getName()).isEmpty();
        }
    }

    /** Never a bean: nested test type, skipped by the scan. */
    static class MissingLockFixture {
        @Scheduled(fixedRate = 1000)
        void job() {
        }
    }

    static class WrongNameFixture {
        @Scheduled(fixedRate = 1000)
        @SchedulerLock(name = "somethingElse")
        void job() {
        }
    }

    static class GoodFixture {
        @Scheduled(fixedRate = 1000)
        @SchedulerLock(name = "GoodFixture.job")
        void job() {
        }
    }

    @Test
    void ruleCatchesMissingAndWronglyNamedLocks() {
        assertThat(scheduledLockViolations(MissingLockFixture.class)).hasSize(1);
        assertThat(scheduledLockViolations(WrongNameFixture.class)).hasSize(1);
        assertThat(scheduledLockViolations(GoodFixture.class)).isEmpty();
    }

    // --- A0 carry: no EntityManager outside repository and tenant -------------------

    private static final Set<String> ENTITY_MANAGER_PACKAGES = Set.of("com.carepath.repository", "com.carepath.tenant");

    /**
     * Rule checker: a class outside {@code repository} and {@code tenant} must not
     * hold an {@link EntityManager} (field or constructor parameter). A query run
     * directly on one is not tenant-filtered, so the filter would only hold for
     * repository calls. Exposed so fixtures can prove it catches violations.
     */
    static List<String> entityManagerViolations(Class<?> type) {
        if (ENTITY_MANAGER_PACKAGES.contains(type.getPackageName())) {
            return List.of();
        }
        List<String> violations = new ArrayList<>();
        for (Field f : type.getDeclaredFields()) {
            if (EntityManager.class.isAssignableFrom(f.getType())) {
                violations.add(type.getName() + "." + f.getName());
            }
        }
        for (Constructor<?> c : type.getDeclaredConstructors()) {
            for (Class<?> p : c.getParameterTypes()) {
                if (EntityManager.class.isAssignableFrom(p)) {
                    violations.add(type.getName() + "(constructor)");
                }
            }
        }
        return violations;
    }

    /** Main classes only: tests may use an EntityManager to set up or inspect state. */
    private static boolean isMainClass(Class<?> c) {
        var source = c.getProtectionDomain().getCodeSource();
        return source != null && !source.getLocation().getPath().contains("test-classes");
    }

    @Test
    void noEntityManagerOutsideRepositoryAndTenant() {
        List<Class<?>> main = carepathClasses().stream().filter(ArchitectureTest::isMainClass).toList();
        assertThat(main).extracting(Class::getName).contains("com.carepath.tenant.TenantFilterAspect");
        for (Class<?> c : main) {
            assertThat(entityManagerViolations(c)).as(c.getName()).isEmpty();
        }
    }

    static class EntityManagerFieldFixture {
        @PersistenceContext
        EntityManager em;
    }

    static class EntityManagerConstructorFixture {
        EntityManagerConstructorFixture(EntityManager em) {
        }
    }

    @Test
    void entityManagerRuleCatchesFieldsAndConstructors() {
        assertThat(entityManagerViolations(EntityManagerFieldFixture.class)).isNotEmpty();
        assertThat(entityManagerViolations(EntityManagerConstructorFixture.class)).isNotEmpty();
    }
}

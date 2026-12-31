package com.carepath.security;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import jakarta.annotation.security.RolesAllowed;

import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.security.access.annotation.Secured;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Every endpoint the application serves, found by scanning its controllers.
 *
 * <h2>Classpath scan, not a running context</h2>
 * Endpoints are enumerated by scanning {@code com.carepath} for
 * {@code @Controller} (which {@code @RestController} is meta-annotated with),
 * rather than by reading {@code RequestMappingHandlerMapping} out of a started
 * application context. Two reasons: a started context here needs PostgreSQL and
 * would confine this check to {@code mvn verify} on a machine with Docker, when
 * it should run on every {@code mvn test}; and a context also serves framework
 * controllers ({@code BasicErrorController}, springdoc's resources) whose
 * authorization is the filter chain's business, not this one's. Every controller
 * in this codebase is component-scanned, so the two enumerations agree.
 */
public final class EndpointScan {

    /** The package scanned for controllers — the whole application. */
    static final String BASE_PACKAGE = "com.carepath";

    /** The annotations that count as a method stating its own rule. */
    private static final List<Class<? extends Annotation>> AUTHORIZATION_ANNOTATIONS =
            List.of(PreAuthorize.class, Secured.class, RolesAllowed.class);

    private EndpointScan() {
    }

    public static List<Endpoint> endpoints() {
        ClassPathScanningCandidateComponentProvider scanner = controllers();

        List<Endpoint> endpoints = new ArrayList<>();
        for (BeanDefinition candidate : scanner.findCandidateComponents(BASE_PACKAGE)) {
            Class<?> controller = resolve(candidate.getBeanClassName());
            if (!isApplicationClass(controller)) {
                continue;
            }
            // The container's error fallback (/error) is framework plumbing, not an API
            // endpoint: the filter chains permit the ERROR dispatch so it can render, and
            // it is reachable only by an internal dispatch from a failed request. Like
            // Boot's BasicErrorController it is not subject to this per-method rule or to
            // the /api/v1 prefix; its own IT (ContainerErrorShapeIT) covers its behaviour.
            if (controller == com.carepath.web.ApiErrorController.class) {
                continue;
            }
            for (Method method : controller.getDeclaredMethods()) {
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null) {
                    continue;
                }
                for (String path : paths(controller, mapping)) {
                    for (String httpMethod : httpMethods(mapping)) {
                        endpoints.add(new Endpoint(controller, method, httpMethod, path));
                    }
                }
            }
        }
        endpoints.sort(Comparator.comparing(Endpoint::key));
        return endpoints;
    }

    /**
     * Finds every controller, also one that a setting leaves out of the running application (such as
     * {@code @OnlyWhenSharing}). Spring's own scan evaluates such a condition, and would leave its endpoints
     * out of every check without a word.
     */
    public static ClassPathScanningCandidateComponentProvider controllers() {
        // considerMetaAnnotations is on by default, which is what makes this match
        // @RestController (meta-annotated @Controller) as well as @Controller.
        AnnotationTypeFilter controller = new AnnotationTypeFilter(Controller.class);
        return new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(MetadataReader reader) throws IOException {
                return controller.match(reader, getMetadataReaderFactory());
            }
        };
    }

    /**
     * Whether this class is application code rather than a test fixture.
     *
     * <p>The scan walks the whole classpath, which under Surefire includes
     * {@code target/test-classes} — and the test sources do define controllers
     * ({@code LoadSheddingResponseTest.ThrowingController}, for one). Those are
     * scaffolding: they are never registered in the running application, never
     * reachable over HTTP in production, and requiring them to carry an
     * authorization annotation would teach the next person to satisfy this test by
     * annotating a fixture. Filtering on the code source keeps the subject of this
     * test exactly the endpoints the application actually serves.
     */
    private static boolean isApplicationClass(Class<?> type) {
        var codeSource = type.getProtectionDomain().getCodeSource();
        if (codeSource == null || codeSource.getLocation() == null) {
            return false;
        }
        String location = codeSource.getLocation().getPath();
        return !location.contains("test-classes");
    }

    private static Class<?> resolve(String className) {
        try {
            return Class.forName(className);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("Scanned a controller that will not load: " + className, e);
        }
    }

    /** Class-level prefix joined to each method-level path, normalised. */
    private static List<String> paths(Class<?> controller, RequestMapping mapping) {
        RequestMapping typeMapping = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
        List<String> prefixes = typeMapping == null || typeMapping.path().length == 0
                ? List.of("")
                : List.of(typeMapping.path());

        List<String> suffixes = mapping.path().length == 0 ? List.of("") : List.of(mapping.path());

        List<String> combined = new ArrayList<>();
        for (String prefix : prefixes) {
            for (String suffix : suffixes) {
                String joined = (prefix + suffix).replaceAll("//+", "/");
                if (joined.length() > 1 && joined.endsWith("/")) {
                    joined = joined.substring(0, joined.length() - 1);
                }
                combined.add(joined.isEmpty() ? "/" : joined);
            }
        }
        return combined;
    }

    /** The HTTP methods a mapping answers; {@code ANY} when it names none. */
    private static List<String> httpMethods(RequestMapping mapping) {
        if (mapping.method().length == 0) {
            return List.of("ANY");
        }
        return List.of(mapping.method()).stream().map(Enum::name).toList();
    }

    public record Endpoint(Class<?> controller, Method method, String httpMethod, String path) {

        public String key() {
            return httpMethod + " " + path;
        }

        boolean hasAuthorizationAnnotation() {
            return AUTHORIZATION_ANNOTATIONS.stream()
                    .anyMatch(annotation -> AnnotatedElementUtils.hasAnnotation(method, annotation));
        }

        String describe() {
            return key() + "  ->  " + controller.getSimpleName() + "." + method.getName() + "()";
        }
    }
}

package com.carepath.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationPreparedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Refuses to start a real environment whose logging would write request bodies,
 * response bodies or rejected values.
 *
 * <h2>Why it exists</h2>
 * At DEBUG, Spring MVC logs what it reads and writes ({@code Read "application/json"
 * to [...]}, {@code Writing [...]}) and what its exception resolvers resolved
 * ({@code Resolved [MethodArgumentNotValidException ... rejected value [...]]}).
 * Records redact their own {@code toString()} (see {@code RedactedRecord}), but a
 * rejected value is quoted inside Spring's own exception message, and no record
 * can redact that. {@code application-prod.yml} pins {@code org.springframework.web}
 * to WARN, but a single {@code LOGGING_LEVEL_ORG_SPRINGFRAMEWORK_WEB=DEBUG} — or
 * {@code LOGGING_LEVEL_ROOT}, or the Boot {@code web} log group, or a {@code -D} —
 * overrides it. Preventing it by convention is not enough for a PHI API; this
 * makes it a startup failure.
 *
 * <h2>What it checks</h2>
 * <ul>
 *   <li>The EFFECTIVE level of the loggers that print bodies or rejected values,
 *       read from the logging system after it has applied every source (config
 *       files, environment variables, system properties, groups, inheritance).
 *       DEBUG or TRACE on any of them is refused.</li>
 *   <li>{@code spring.mvc.log-request-details} and
 *       {@code spring.codec.log-request-details}: true is refused (they add
 *       parameters and headers to those same log lines).</li>
 * </ul>
 *
 * <h2>Where</h2>
 * Every environment except an explicitly local one — the same rule
 * {@link RequiredSecretsEnvironmentPostProcessor#isEnforced} applies to secrets:
 * prod, staging, an unlisted profile, and no profile at all are enforced;
 * {@code dev} and {@code test} alone are not.
 *
 * <p>Runs on {@link ApplicationPreparedEvent}: after logging is initialised (so
 * the levels are final) and before any bean exists (so a refusal opens no
 * datasource and serves no request). Registered in {@code META-INF/spring.factories}.
 * A level changed at runtime through the actuator {@code loggers} endpoint is not
 * seen here; that endpoint is not exposed in production.
 */
public class ProductionLoggingGuard implements ApplicationListener<ApplicationPreparedEvent>, Ordered {

    /** The loggers that write bodies, payloads or rejected values at DEBUG. */
    static final List<String> BODY_LOGGERS = List.of(
            "org.springframework.web",
            "org.springframework.web.servlet.DispatcherServlet",
            "org.springframework.web.servlet.mvc.method.annotation.RequestResponseBodyMethodProcessor",
            "org.springframework.web.servlet.mvc.method.annotation.HttpEntityMethodProcessor",
            "org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver",
            "org.springframework.web.servlet.mvc.support.DefaultHandlerExceptionResolver",
            "org.springframework.web.filter.CommonsRequestLoggingFilter",
            "org.springframework.web.HttpLogging",
            "org.springframework.web.client",
            "org.springframework.http",
            "org.springframework.core.codec");

    static final List<String> REQUEST_DETAIL_SWITCHES = List.of(
            "spring.mvc.log-request-details",
            "spring.codec.log-request-details");

    @Override
    public void onApplicationEvent(ApplicationPreparedEvent event) {
        ConfigurableEnvironment environment = event.getApplicationContext().getEnvironment();
        if (!RequiredSecretsEnvironmentPostProcessor.isEnforced(environment)) {
            return;
        }
        List<String> problems = problems(environment,
                name -> LoggerFactory.getLogger(name).isDebugEnabled());
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Refusing to start: this environment would log request or "
                    + "response bodies, or rejected values, which carry national IDs, card numbers and "
                    + "tokens. Fix: " + String.join("; ", problems));
        }
    }

    /**
     * Everything wrong with this environment's logging, as messages that name the
     * setting and never a value from a request.
     *
     * @param debugEnabled whether a logger of that name has DEBUG (or finer) in effect
     */
    static List<String> problems(ConfigurableEnvironment environment, Predicate<String> debugEnabled) {
        List<String> problems = new ArrayList<>();
        List<String> loud = BODY_LOGGERS.stream().filter(debugEnabled).toList();
        if (!loud.isEmpty()) {
            problems.add("these loggers are at DEBUG or TRACE: " + String.join(", ", loud)
                    + " — set them, and root and the 'web' log group, to INFO or above");
        }
        for (String property : REQUEST_DETAIL_SWITCHES) {
            String value = environment.getProperty(property);
            if (value != null && value.trim().toLowerCase(Locale.ROOT).equals("true")) {
                problems.add("'" + property + "' is true; remove it");
            }
        }
        return problems;
    }

    /** After Boot's own listeners, so logging is already configured when this runs. */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}

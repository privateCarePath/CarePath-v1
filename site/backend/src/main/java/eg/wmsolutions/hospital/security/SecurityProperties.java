package eg.wmsolutions.hospital.security;

import jakarta.validation.constraints.NotBlank;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "carepath.security")
public record SecurityProperties(
        @NotBlank String jwtSecret,
        Duration accessTokenTtl,
        Duration refreshTokenTtl,
        Duration passwordSetupTtl,
        int maxFailedLogins,
        Duration lockDuration,
        boolean secureCookies,
        List<String> allowedOrigins,
        /** Login attempts per IP address. */
        int authRequestsPerMinute,
        /** Requests without a session (CSRF token, refresh, anonymous) per IP address. */
        int apiRequestsPerMinute,
        /** Requests per signed-in session. */
        int sessionRequestsPerMinute) {
}

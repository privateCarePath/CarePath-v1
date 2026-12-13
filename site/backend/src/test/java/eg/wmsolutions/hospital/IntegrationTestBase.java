package eg.wmsolutions.hospital;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Real PostgreSQL in Docker, real Flyway migrations, real security filter chain.
 * One container for the whole test run (started once, stopped by Testcontainers at JVM exit), so every
 * test class can share the cached Spring context without it pointing at a stopped database.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTestBase {
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("carepath.security.jwt-secret", () -> "test-secret-0123456789abcdef0123456789abcdef");
        r.add("carepath.security.secure-cookies", () -> "false");
        r.add("carepath.security.allowed-origins", () -> "http://localhost:5173");
        r.add("carepath.security.auth-requests-per-minute", () -> "100000");
        r.add("carepath.security.api-requests-per-minute", () -> "100000");
        r.add("carepath.security.session-requests-per-minute", () -> "100000");
    }
}

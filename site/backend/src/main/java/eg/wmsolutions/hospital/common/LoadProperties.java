package eg.wmsolutions.hospital.common;

import jakarta.validation.constraints.Min;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * How much work the server takes on at once (see {@link LoadSheddingFilter}).
 *
 * @param maxActive requests worked on at the same time; around the database pool size
 * @param maxQueued requests allowed to wait for a free slot; more than this are turned away at once
 * @param maxWait   how long a request may wait for a slot before it is turned away
 */
@Validated
@ConfigurationProperties(prefix = "carepath.load")
public record LoadProperties(@Min(1) int maxActive, @Min(0) int maxQueued, Duration maxWait) {
}

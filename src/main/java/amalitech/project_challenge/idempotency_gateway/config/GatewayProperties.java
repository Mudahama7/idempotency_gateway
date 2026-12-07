package amalitech.project_challenge.idempotency_gateway.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings bound from the {@code gateway.*} properties.
 *
 * @param ttl             how long a completed response stays replayable
 * @param cleanupInterval how often expired keys are purged
 * @param waitTimeout     how long a duplicate waits for an in-flight original
 * @param processingDelay simulated payment processing time
 */
@ConfigurationProperties(prefix = "gateway")
public record GatewayProperties(
        @DefaultValue("24h") Duration ttl,
        @DefaultValue("1m") Duration cleanupInterval,
        @DefaultValue("30s") Duration waitTimeout,
        @DefaultValue("2s") Duration processingDelay) {
}

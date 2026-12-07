package amalitech.project_challenge.idempotency_gateway.config;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ClockConfig {

    /** Injected so that tests can control time (TTL expiry). */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}

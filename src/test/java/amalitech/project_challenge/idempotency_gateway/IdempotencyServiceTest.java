package amalitech.project_challenge.idempotency_gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import amalitech.project_challenge.idempotency_gateway.config.GatewayProperties;
import amalitech.project_challenge.idempotency_gateway.dto.PaymentRequest;
import amalitech.project_challenge.idempotency_gateway.dto.PaymentResponse;
import amalitech.project_challenge.idempotency_gateway.exception.ApiException;
import amalitech.project_challenge.idempotency_gateway.service.IdempotencyService;
import amalitech.project_challenge.idempotency_gateway.service.IdempotencyService.Outcome;
import amalitech.project_challenge.idempotency_gateway.service.PaymentProcessor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/**
 * Plain unit tests (no Spring context, no real waiting): the clock is controlled by the test,
 * which is how the TTL behaviour is verified.
 */
class IdempotencyServiceTest {

    private static final PaymentRequest PAY_100 = new PaymentRequest(new BigDecimal("100"), "GHS");
    private static final PaymentRequest PAY_500 = new PaymentRequest(new BigDecimal("500"), "GHS");

    private final GatewayProperties properties = new GatewayProperties(
            Duration.ofHours(24), Duration.ofMinutes(1), Duration.ofSeconds(5), Duration.ZERO);

    private MutableClock clock;
    private IdempotencyService service;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        service = new IdempotencyService(new PaymentProcessor(properties), properties, clock);
    }

    @Test
    void secondCallWithSameKeyIsReplayed() {
        Outcome first = service.execute("k1", PAY_100);
        Outcome second = service.execute("k1", PAY_100);

        assertThat(first.replayed()).isFalse();
        assertThat(second.replayed()).isTrue();
        assertThat(second.response()).isEqualTo(first.response());
    }

    @Test
    void sameKeyWithDifferentBodyIsAConflict() {
        service.execute("k1", PAY_100);

        assertThatThrownBy(() -> service.execute("k1", PAY_500))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getMessage())
                            .isEqualTo("Idempotency key already used for a different request body.");
                });
    }

    @Test
    void keyStaysValidBeforeTtlAndExpiresAfterIt() {
        Outcome first = service.execute("k1", PAY_100);

        clock.advance(Duration.ofHours(23));
        assertThat(service.execute("k1", PAY_100).replayed()).isTrue();

        clock.advance(Duration.ofHours(2)); // 25h after the original request
        Outcome afterExpiry = service.execute("k1", PAY_100);

        assertThat(afterExpiry.replayed()).isFalse();
        assertThat(afterExpiry.response().body().transactionId())
                .isNotEqualTo(first.response().body().transactionId());
    }

    @Test
    void expiredKeyCanBeReusedWithADifferentBody() {
        service.execute("k1", PAY_100);
        clock.advance(Duration.ofHours(25));

        Outcome outcome = service.execute("k1", PAY_500);

        assertThat(outcome.replayed()).isFalse();
        assertThat(outcome.response().body().message()).isEqualTo("Charged 500 GHS");
    }

    @Test
    void purgeRemovesOnlyExpiredKeys() {
        service.execute("old", PAY_100);
        clock.advance(Duration.ofHours(20));
        service.execute("recent", PAY_100);
        clock.advance(Duration.ofHours(5)); // "old" is 25h old, "recent" is 5h old

        int removed = service.purgeExpired();

        assertThat(removed).isEqualTo(1);
        assertThat(service.size()).isEqualTo(1);
        assertThat(service.execute("recent", PAY_100).replayed()).isTrue();
    }

    @Test
    void failedProcessingIsNotCachedSoTheClientCanRetry() {
        PaymentProcessor flaky = new PaymentProcessor(properties) {
            private int calls = 0;

            @Override
            public PaymentResponse process(PaymentRequest request) {
                if (calls++ == 0) {
                    throw new IllegalStateException("temporary failure");
                }
                return super.process(request);
            }
        };
        IdempotencyService flakyService = new IdempotencyService(flaky, properties, clock);

        assertThatThrownBy(() -> flakyService.execute("k1", PAY_100))
                .isInstanceOf(IllegalStateException.class);
        assertThat(flakyService.size()).isZero();

        Outcome retry = flakyService.execute("k1", PAY_100);

        assertThat(retry.replayed()).isFalse();
        assertThat(retry.response().body().message()).isEqualTo("Charged 100 GHS");
    }

    /** A clock whose time only moves when the test says so. */
    private static final class MutableClock extends Clock {

        private Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}

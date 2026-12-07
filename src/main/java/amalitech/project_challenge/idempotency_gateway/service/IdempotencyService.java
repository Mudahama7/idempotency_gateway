package amalitech.project_challenge.idempotency_gateway.service;

import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import amalitech.project_challenge.idempotency_gateway.config.GatewayProperties;
import amalitech.project_challenge.idempotency_gateway.dto.PaymentRequest;
import amalitech.project_challenge.idempotency_gateway.dto.PaymentResponse;
import amalitech.project_challenge.idempotency_gateway.dto.StoredResponse;
import amalitech.project_challenge.idempotency_gateway.exception.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Core of the "Pay-Once" protocol.
 *
 * <p>For each idempotency key exactly one request becomes the <em>owner</em>: it is the one that
 * wins the atomic {@code putIfAbsent} and runs the payment. Every other request with the same key
 * is a <em>follower</em>: it never runs the payment, it waits on the owner's future and replays
 * the owner's result.
 */
@Service
public class IdempotencyService {

    static final String KEY_REUSE_MESSAGE = "Idempotency key already used for a different request body.";

    private static final int MAX_ATTEMPTS = 5;
    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);

    private final ConcurrentMap<String, IdempotencyEntry> entries = new ConcurrentHashMap<>();
    private final PaymentProcessor processor;
    private final GatewayProperties properties;
    private final Clock clock;

    public IdempotencyService(PaymentProcessor processor, GatewayProperties properties, Clock clock) {
        this.processor = processor;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * @param response the response to send (the original one, when {@code replayed} is true)
     * @param replayed true when the response comes from a previous request with the same key
     */
    public record Outcome(StoredResponse response, boolean replayed) {
    }

    public Outcome execute(String key, PaymentRequest request) {
        String fingerprint = request.fingerprint();

        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            IdempotencyEntry fresh = new IdempotencyEntry(fingerprint);
            // Atomic "check and register": only one concurrent caller gets null back.
            IdempotencyEntry existing = entries.putIfAbsent(key, fresh);

            if (existing == null) {
                return runAsOwner(key, fresh, request);
            }

            if (existing.isExpired(clock.instant())) {
                // Remove only if it is still that same expired entry, then try again.
                entries.remove(key, existing);
                continue;
            }

            if (!existing.fingerprint().equals(fingerprint)) {
                throw new ApiException(HttpStatus.CONFLICT, KEY_REUSE_MESSAGE);
            }

            StoredResponse stored = awaitOwner(existing);
            if (stored != null) {
                return new Outcome(stored, true);
            }
            // The owner failed and removed its entry: loop and try to become the owner.
        }
        throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                "Could not process the request right now, please retry with the same Idempotency-Key.");
    }

    private Outcome runAsOwner(String key, IdempotencyEntry entry, PaymentRequest request) {
        try {
            PaymentResponse body = processor.process(request);
            StoredResponse stored = new StoredResponse(HttpStatus.CREATED.value(), body);
            entry.complete(stored, clock.instant().plus(properties.ttl()));
            return new Outcome(stored, false);
        } catch (RuntimeException e) {
            // Failures are not cached: free the key first, then wake up the waiting followers.
            entries.remove(key, entry);
            entry.fail(e);
            throw e;
        }
    }

    /** @return the owner's response, or {@code null} if the owner failed and the caller should retry. */
    private StoredResponse awaitOwner(IdempotencyEntry entry) {
        try {
            return entry.future().get(properties.waitTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            return null;
        } catch (TimeoutException e) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The original request is still being processed, please retry later with the same Idempotency-Key.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Interrupted while waiting for the original request.");
        }
    }

    /** Removes the keys whose TTL has elapsed. Returns how many were removed. */
    @Scheduled(fixedDelayString = "${gateway.cleanup-interval:PT1M}")
    public int purgeExpired() {
        Instant now = clock.instant();
        int before = entries.size();
        entries.entrySet().removeIf(e -> e.getValue().isExpired(now));
        int removed = before - entries.size();
        if (removed > 0) {
            log.info("Purged {} expired idempotency key(s)", removed);
        }
        return removed;
    }

    public int size() {
        return entries.size();
    }
}

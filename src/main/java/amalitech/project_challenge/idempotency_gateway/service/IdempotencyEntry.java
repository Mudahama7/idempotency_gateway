package amalitech.project_challenge.idempotency_gateway.service;

import amalitech.project_challenge.idempotency_gateway.dto.StoredResponse;

import java.time.Instant;
import java.util.concurrent.CompletableFuture;

/**
 * State kept for one idempotency key.
 * <ul>
 *   <li>While the first request is running, {@code future} is not completed and
 *       {@code expiresAt} is {@code null}: the entry is "in flight".</li>
 *   <li>Once the first request succeeds, the future holds the response and
 *       {@code expiresAt} is set (now + TTL).</li>
 * </ul>
 */
final class IdempotencyEntry {

    private final String fingerprint;
    private final CompletableFuture<StoredResponse> future = new CompletableFuture<>();
    private volatile Instant expiresAt;

    IdempotencyEntry(String fingerprint) {
        this.fingerprint = fingerprint;
    }

    String fingerprint() {
        return fingerprint;
    }

    CompletableFuture<StoredResponse> future() {
        return future;
    }

    void complete(StoredResponse response, Instant expiresAt) {
        this.expiresAt = expiresAt;
        this.future.complete(response);
    }

    void fail(Throwable error) {
        this.future.completeExceptionally(error);
    }

    /** An in-flight entry never expires; a completed one expires once its TTL has elapsed. */
    boolean isExpired(Instant now) {
        Instant limit = expiresAt;
        return limit != null && !now.isBefore(limit);
    }
}

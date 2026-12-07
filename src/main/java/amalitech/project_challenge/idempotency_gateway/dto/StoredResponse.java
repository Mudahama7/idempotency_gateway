package amalitech.project_challenge.idempotency_gateway.dto;

/**
 * Snapshot of a first response: HTTP status and body, replayed verbatim for duplicates.
 */
public record StoredResponse(int status, PaymentResponse body) {
}

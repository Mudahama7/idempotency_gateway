package amalitech.project_challenge.idempotency_gateway.dto;

import java.math.BigDecimal;

/**
 * Body returned for a processed payment. This exact object is what gets stored and replayed.
 */
public record PaymentResponse(
        String status,
        String message,
        String transactionId,
        BigDecimal amount,
        String currency) {
}

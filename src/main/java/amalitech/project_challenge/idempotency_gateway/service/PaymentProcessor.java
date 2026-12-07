package amalitech.project_challenge.idempotency_gateway.service;

import java.util.UUID;


import amalitech.project_challenge.idempotency_gateway.config.GatewayProperties;
import amalitech.project_challenge.idempotency_gateway.dto.PaymentRequest;
import amalitech.project_challenge.idempotency_gateway.dto.PaymentResponse;
import amalitech.project_challenge.idempotency_gateway.exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Mimics the real payment backend: it is slow and each call produces a fresh transaction id.
 * A replayed response carries the <em>original</em> transaction id, which is how you can tell
 * from the outside that the payment was not processed twice.
 */
@Component
public class PaymentProcessor {

    private final GatewayProperties properties;

    public PaymentProcessor(GatewayProperties properties) {
        this.properties = properties;
    }

    public PaymentResponse process(PaymentRequest request) {
        try {
            Thread.sleep(properties.processingDelay().toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Payment processing was interrupted.");
        }
        String amount = request.amount().stripTrailingZeros().toPlainString();
        return new PaymentResponse(
                "success",
                "Charged " + amount + " " + request.currency(),
                UUID.randomUUID().toString(),
                request.amount(),
                request.currency());
    }
}

package amalitech.project_challenge.idempotency_gateway.util;

import amalitech.project_challenge.idempotency_gateway.dto.PaymentRequest;
import amalitech.project_challenge.idempotency_gateway.exception.ApiException;
import org.jspecify.annotations.NonNull;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.Locale;

@Component
public class Validators {

    private static final int MAX_KEY_LENGTH = 255;

    public String validateKey(String key) {
        if (key == null || key.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The Idempotency-Key header is required.");
        }
        String trimmed = key.trim();
        if (trimmed.length() > MAX_KEY_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "The Idempotency-Key header must not exceed " + MAX_KEY_LENGTH + " characters.");
        }
        return trimmed;
    }

    /**
     * Invalid payloads are rejected <em>before</em> an idempotency key is registered,
     * so a typo never "burns" a key.
     */
    public PaymentRequest validateAndNormalize(PaymentRequest body) {
        if (body == null || body.amount() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The field 'amount' is required.");
        }
        BigDecimal amount = getBigDecimal(body);
        if (body.currency() == null || body.currency().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The field 'currency' is required.");
        }
        String currency = body.currency().trim().toUpperCase(Locale.ROOT);
        try {
            Currency.getInstance(currency);
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "The field 'currency' must be a valid ISO 4217 code (e.g. GHS, USD, EUR).");
        }
        return new PaymentRequest(amount, currency);
    }

    private static @NonNull BigDecimal getBigDecimal(PaymentRequest body) {
        BigDecimal amount = body.amount();
        if (amount.signum() <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The field 'amount' must be greater than 0.");
        }
        // Reject absurd values (e.g. 1E+400) and sub-cent precision.
        if (amount.stripTrailingZeros().scale() > 2 || amount.precision() - amount.scale() > 15) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "The field 'amount' must have at most 2 decimal places and 15 integer digits.");
        }
        return amount;
    }


}

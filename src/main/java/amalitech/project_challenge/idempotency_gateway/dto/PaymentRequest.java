package amalitech.project_challenge.idempotency_gateway.dto;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Body of {@code POST /process-payment}.
 */
public record PaymentRequest(BigDecimal amount, String currency) {

    /**
     * SHA-256 of the normalised payload. Two bodies that mean the same payment
     * ({@code 100} vs {@code 100.00}, {@code ghs} vs {@code GHS}) produce the same
     * fingerprint, regardless of JSON whitespace or field order.
     * Expects an already validated request.
     */
    public String fingerprint() {
        String canonical = amount.stripTrailingZeros().toPlainString() + "|" + currency;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}

package amalitech.project_challenge.idempotency_gateway.exception;

import org.springframework.http.HttpStatus;

/**
 * Business or validation error mapped to an HTTP status by {@link GlobalExceptionHandler}.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;

    public ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}

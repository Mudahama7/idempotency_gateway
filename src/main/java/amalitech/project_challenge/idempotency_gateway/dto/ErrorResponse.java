package amalitech.project_challenge.idempotency_gateway.dto;

public record ErrorResponse(int status, String error, String message) {
}

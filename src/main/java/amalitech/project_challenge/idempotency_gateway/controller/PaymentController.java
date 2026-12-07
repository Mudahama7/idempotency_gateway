package amalitech.project_challenge.idempotency_gateway.controller;

import amalitech.project_challenge.idempotency_gateway.dto.PaymentRequest;
import amalitech.project_challenge.idempotency_gateway.dto.PaymentResponse;
import amalitech.project_challenge.idempotency_gateway.service.IdempotencyService;
import amalitech.project_challenge.idempotency_gateway.service.IdempotencyService.Outcome;
import amalitech.project_challenge.idempotency_gateway.util.Validators;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestMapping;

@RestController
@RequestMapping("/api")
public class PaymentController {

    static final String IDEMPOTENCY_HEADER = "Idempotency-Key";
    static final String CACHE_HIT_HEADER = "X-Cache-Hit";

    private final IdempotencyService idempotencyService;
    private final Validators validator;

    public PaymentController(IdempotencyService idempotencyService, Validators validator) {
        this.idempotencyService = idempotencyService;
        this.validator = validator;
    }

    @PostMapping("/process-payment")
    public ResponseEntity<PaymentResponse> processPayment(
            @RequestHeader(value = IDEMPOTENCY_HEADER, required = false) String idempotencyKey,
            @RequestBody PaymentRequest body) {

        String key = validator.validateKey(idempotencyKey);
        PaymentRequest request = validator.validateAndNormalize(body);

        Outcome outcome = idempotencyService.execute(key, request);

        return ResponseEntity.status(outcome.response().status())
                .header(CACHE_HIT_HEADER, String.valueOf(outcome.replayed()))
                .body(outcome.response().body());
    }

}

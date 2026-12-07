package amalitech.project_challenge.idempotency_gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;


import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(properties = "gateway.processing-delay=PT0.5S")
@AutoConfigureMockMvc
class PaymentApiTest {

    private static final String BODY_100 = "{\"amount\": 100, \"currency\": \"EUR\"}";
    private static final String BODY_500 = "{\"amount\": 500, \"currency\": \"EUR\"}";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private MvcResult pay(String key, String body) throws Exception {
        return mockMvc.perform(post("/api/process-payment")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    // ---- User story 1: happy path ----

    @Test
    void firstRequestIsProcessed() throws Exception {
        long start = System.nanoTime();
        mockMvc.perform(post("/api/process-payment")
                        .header("Idempotency-Key", newKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY_100))
                .andExpect(status().isCreated())
                .andExpect(header().string("X-Cache-Hit", "false"))
                .andExpect(jsonPath("$.message").value("Charged 100 EUR"))
                .andExpect(jsonPath("$.status").value("success"));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(elapsedMs).isGreaterThanOrEqualTo(450);
    }

    // ---- User story 2: duplicate ----

    @Test
    void duplicateRequestReplaysTheSavedResponseWithoutProcessingAgain() throws Exception {
        String key = newKey();
        MvcResult first = pay(key, BODY_100);

        long start = System.nanoTime();
        MvcResult second = pay(key, BODY_100);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(second.getResponse().getStatus()).isEqualTo(first.getResponse().getStatus());
        assertThat(second.getResponse().getContentAsString()).isEqualTo(first.getResponse().getContentAsString());
        assertThat(second.getResponse().getHeader("X-Cache-Hit")).isEqualTo("true");
        assertThat(elapsedMs).isLessThan(250);
    }

    @Test
    void equivalentBodiesAreTreatedAsTheSameRequest() throws Exception {
        String key = newKey();
        pay(key, "{\"amount\": 100, \"currency\": \"EUR\"}");

        MvcResult second = pay(key, "{ \"currency\": \"eur\", \"amount\": 100.00 }");

        assertThat(second.getResponse().getStatus()).isEqualTo(201);
        assertThat(second.getResponse().getHeader("X-Cache-Hit")).isEqualTo("true");
    }

    // ---- User story 3: same key, different body ----

    @Test
    void sameKeyWithDifferentBodyIsRejected() throws Exception {
        String key = newKey();
        pay(key, BODY_100);

        mockMvc.perform(post("/api/process-payment")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY_500))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value("Idempotency key already used for a different request body."));
    }

    // ---- Bonus: in-flight requests ----

    @Test
    void concurrentRequestsWithTheSameKeyProcessThePaymentOnlyOnce() throws Exception {
        String key = newKey();
        int callers = 4;
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        CountDownLatch ready = new CountDownLatch(callers);
        CountDownLatch go = new CountDownLatch(1);

        try {
            List<Callable<MvcResult>> tasks = new java.util.ArrayList<>();
            for (int i = 0; i < callers; i++) {
                tasks.add(() -> {
                    ready.countDown();
                    go.await();
                    return pay(key, BODY_100);
                });
            }
            List<Future<MvcResult>> futures = new java.util.ArrayList<>();
            for (Callable<MvcResult> task : tasks) {
                futures.add(pool.submit(task));
            }
            ready.await();
            go.countDown();

            Set<String> transactionIds = new HashSet<>();
            int replayed = 0;
            int original = 0;
            for (Future<MvcResult> future : futures) {
                MvcResult result = future.get();
                assertThat(result.getResponse().getStatus()).isEqualTo(201);
                JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
                transactionIds.add(json.get("transactionId").asText());
                if ("true".equals(result.getResponse().getHeader("X-Cache-Hit"))) {
                    replayed++;
                } else {
                    original++;
                }
            }

            // One single payment was processed: one transaction id, one original, the rest replayed.
            assertThat(transactionIds).hasSize(1);
            assertThat(original).isEqualTo(1);
            assertThat(replayed).isEqualTo(callers - 1);
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- Validation ----

    @Test
    void missingIdempotencyKeyIsRejected() throws Exception {
        mockMvc.perform(post("/api/process-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY_100))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("The Idempotency-Key header is required."));
    }

    @Test
    void invalidPayloadsAreRejected() throws Exception {
        String[] invalidBodies = {
                "{\"amount\": -5, \"currency\": \"EUR\"}",
                "{\"amount\": 0, \"currency\": \"EUR\"}",
                "{\"amount\": 10.555, \"currency\": \"EUR\"}",
                "{\"currency\": \"EUR\"}",
                "{\"amount\": 100}",
                "{\"amount\": 100, \"currency\": \"NOPE\"}",
                "{\"amount\": \"abc\", \"currency\": \"EUR\"}",
                "not json"
        };
        for (String body : invalidBodies) {
            MvcResult result = pay(newKey(), body);
            assertThat(result.getResponse().getStatus())
                    .as("body: %s", body)
                    .isEqualTo(400);
        }
    }

    @Test
    void invalidPayloadDoesNotBurnTheKey() throws Exception {
        String key = newKey();
        assertThat(pay(key, "{\"amount\": -1, \"currency\": \"EUR\"}").getResponse().getStatus()).isEqualTo(400);

        MvcResult valid = pay(key, BODY_100);

        assertThat(valid.getResponse().getStatus()).isEqualTo(201);
        assertThat(valid.getResponse().getHeader("X-Cache-Hit")).isEqualTo("false");
    }
}

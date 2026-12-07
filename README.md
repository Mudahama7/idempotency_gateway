## Idempotency Gateway - The "Pay-Once" Protocol

A payment API for **FinSafe Transactions Ltd.** that guarantees a payment is processed **exactly once**, no matter how many times a client retries the same request.

Built with **Java 21 + Spring Boot 4.1.2 and an in-memory store.

---

### Table of contents

1. [The problem](#1-the-problem)
2. [Architecture diagrams](#2-architecture-diagrams)
3. [Setup instructions](#3-setup-instructions)
4. [API documentation](#4-api-documentation)
5. [Design decisions](#5-design-decisions)
6. [Developer's Choice: key expiry (TTL)](#6-developers-choice-key-expiry-ttl)
7. [Project structure](#7-project-structure)
8. [Known limitations and production path](#8-known-limitations-and-production-path)

---

### 1. The problem

E-commerce clients of FinSafe sometimes hit network timeouts. Their servers then retry the payment request automatically. Without protection, FinSafe processes both requests and the customer is **charged twice**.

The gateway uses the `Idempotency-Key` HTTP header as the identity of one payment *intent*:

| Situation | Behaviour |
|---|---|
| New key | Process the payment (simulated 2 s), store the response, return `201 Created` |
| Known key, same body | Return the **stored response** immediately, with `X-Cache-Hit: true`. No processing. |
| Known key, different body | Reject with `409 Conflict` |
| Known key, original still in progress | **Wait** for the original to finish, then return its result (no second processing, no `409`) |

---

### 2. Architecture diagrams

#### 2.1 Flowchart: decision logic

```mermaid
flowchart TD
    A([POST /process-payment]) --> B{Idempotency-Key<br/>header present?}
    B -- no --> E1[400 Bad Request]
    B -- yes --> C{Body valid?<br/>amount &gt; 0, ISO currency}
    C -- no --> E2[400 Bad Request]
    C -- yes --> D["Compute SHA-256 fingerprint of normalised body"]
    D --> F{"Atomic putIfAbsent(key)<br/>succeeded?"}
    F -- "yes: I am the OWNER" --> G["Process payment<br/>(simulated 2 s)"]
    G --> H{Success?}
    H -- yes --> I["Store response + set expiry (now + TTL)<br/>complete the future"]
    I --> J([201 Created<br/>X-Cache-Hit: false])
    H -- no --> K["Remove key, fail the future<br/>(errors are NOT cached)"]
    K --> L([Error to client,<br/>client may retry])
    F -- "no: key already exists" --> M{Entry expired?}
    M -- yes --> N["Remove expired entry"] --> F
    M -- no --> O{Same fingerprint?}
    O -- no --> P([409 Conflict<br/>Idempotency key already used<br/>for a different request body.])
    O -- yes --> Q["Wait on the owner's future<br/>(returns instantly if already done)"]
    Q --> R([Same status and body as the original<br/>X-Cache-Hit: true])
```

#### 2.2 Sequence diagram: the in-flight case

Request B arrives while Request A is still processing. B never starts a second payment: it waits for A and replays A's result.

```mermaid
sequenceDiagram
    autonumber
    participant A as Client (request A)
    participant B as Client (retry B, same key)
    participant G as Gateway
    participant S as Key store (ConcurrentHashMap)
    participant P as Payment processor

    A->>G: POST /process-payment (Key K, 100 GHS)
    G->>S: putIfAbsent(K, entry[in flight])
    S-->>G: null, so A is the owner
    G->>P: process(100 GHS)
    Note over P: simulated 2 s delay
    B->>G: POST /process-payment (Key K, 100 GHS)
    G->>S: putIfAbsent(K, ...)
    S-->>G: existing entry [in flight]
    G->>G: fingerprints match, B waits on the entry's future
    P-->>G: Charged 100 GHS (txn id T1)
    G->>S: complete entry (response + expiry)
    G-->>A: 201 Created, txn T1, X-Cache-Hit: false
    G-->>B: 201 Created, txn T1, X-Cache-Hit: true

    Note over A,B: Later retry (after the response was stored)
    A->>G: POST /process-payment (Key K, 100 GHS)
    G-->>A: 201 Created, txn T1, X-Cache-Hit: true (instant)
    A->>G: POST /process-payment (Key K, 500 GHS)
    G-->>A: 409 Conflict
```

---

### 3. Setup instructions

#### Prerequisites

- **JDK 21 or newer**
- **Maven 3.8+**

No database, no environment variables, no configuration are needed.

#### Run

```bash
git clone https://github.com/Mudahama7/idempotency_gateway
cd idempotency_gateway
mvn spring-boot:run
```

The server starts on **http://localhost:8080**.

Alternatively, build a jar:

```bash
mvn clean package
java -jar target/idempotency-gateway-1.0.0.jar
```

#### Run the tests

```bash
mvn test
```

The tests cover the three user stories, the concurrent (in-flight) scenario, input validation, TTL expiry and the "failures are not cached" rule.

#### Configuration

All settings live in `src/main/resources/application.yml` (ISO-8601 durations):

| Property | Default | Meaning |
|---|---|---|
| `server.port` | `8080` | HTTP port |
| `gateway.ttl` | `PT24H` | How long a stored response stays replayable |
| `gateway.cleanup-interval` | `PT1M` | How often expired keys are purged |
| `gateway.wait-timeout` | `PT30S` | Max time a duplicate waits for an in-flight original |
| `gateway.processing-delay` | `PT2S` | Simulated payment processing time |

---

### 4. API documentation

### `POST /process-payment`

**Headers**

| Header | Required | Description |
|---|---|---|
| `Idempotency-Key` | yes | Unique string identifying one payment intent (max 255 chars). A UUID is recommended. |
| `Content-Type` | yes | `application/json` |

**Body**

| Field | Type | Rules |
|---|---|---|
| `amount` | number | Required, greater than 0, at most 2 decimal places |
| `currency` | string | Required, valid ISO 4217 code (`GHS`, `USD`, `EUR`, ...). Case-insensitive, stored upper-case. |

**Response headers**

| Header | Value |
|---|---|
| `X-Cache-Hit` | `false` for the request that actually processed the payment, `true` for any replayed response |

##### Example 1: first request (happy path)

```bash
curl -i -X POST http://localhost:8080/process-payment \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: order-1001" \
  -d '{"amount": 100, "currency": "GHS"}'
```

```http
HTTP/1.1 201 Created
X-Cache-Hit: false
Content-Type: application/json

{
  "status": "success",
  "message": "Charged 100 GHS",
  "transactionId": "5b0c2f0e-8c1c-4a63-9f4b-0d6d1e0b7a11",
  "amount": 100,
  "currency": "GHS"
}
```

Takes about 2 seconds (simulated processing).

##### Example 2: duplicate request (same key, same body)

```bash
curl -i -X POST http://localhost:8080/process-payment \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: order-1001" \
  -d '{"amount": 100, "currency": "GHS"}'
```

```http
HTTP/1.1 201 Created
X-Cache-Hit: true
Content-Type: application/json

{
  "status": "success",
  "message": "Charged 100 GHS",
  "transactionId": "5b0c2f0e-8c1c-4a63-9f4b-0d6d1e0b7a11",
  "amount": 100,
  "currency": "GHS"
}
```

Returned instantly. The `transactionId` is identical to the first response, which proves the payment was not processed again.

##### Example 3: same key, different body

```bash
curl -i -X POST http://localhost:8080/process-payment \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: order-1001" \
  -d '{"amount": 500, "currency": "GHS"}'
```

```http
HTTP/1.1 409 Conflict
Content-Type: application/json

{
  "status": 409,
  "error": "Conflict",
  "message": "Idempotency key already used for a different request body."
}
```

##### Example 4: simultaneous requests (in-flight)

```bash
# Terminal 1
curl -i -X POST http://localhost:8080/process-payment \
  -H "Content-Type: application/json" -H "Idempotency-Key: order-2002" \
  -d '{"amount": 250, "currency": "USD"}' &

# Terminal 2, a fraction of a second later, same key
curl -i -X POST http://localhost:8080/process-payment \
  -H "Content-Type: application/json" -H "Idempotency-Key: order-2002" \
  -d '{"amount": 250, "currency": "USD"}'
```

Both calls return `201 Created` with the **same** `transactionId`. The first has `X-Cache-Hit: false`, the second (which waited for the first to finish) has `X-Cache-Hit: true`.

##### Error reference

| Status | When | Message |
|---|---|---|
| `400` | `Idempotency-Key` header missing or blank | `The Idempotency-Key header is required.` |
| `400` | Key longer than 255 characters | `The Idempotency-Key header must not exceed 255 characters.` |
| `400` | Body is not valid JSON | `Request body is missing or is not valid JSON.` |
| `400` | `amount` missing, `<= 0`, or more than 2 decimals | see `message` |
| `400` | `currency` missing or not an ISO 4217 code | see `message` |
| `409` | Key already used with a different body | `Idempotency key already used for a different request body.` |
| `503` | Waited longer than `gateway.wait-timeout` for the in-flight original | retry later with the same key |

---

### 5. Design decisions

**Key registration is atomic.** The store is a `ConcurrentHashMap` and the first step is `putIfAbsent(key, entry)`. Only one concurrent caller can get `null` back, and that caller becomes the *owner* that runs the payment. There is no gap between "check if the key exists" and "register it", which is where race conditions usually come from.

**In-flight handling with a `CompletableFuture`.** Each entry holds a future. The owner completes it when the payment finishes. A duplicate that arrives meanwhile simply calls `future.get(timeout)`: it blocks, then returns the owner's exact result. If the payment is already finished the future is already complete, so the same code path returns instantly. One mechanism serves both the bonus story and the normal replay.

**Body comparison uses a SHA-256 fingerprint of the *normalised* payload.** Only the fingerprint is stored, not the body. The payload is normalised (`100` equals `100.00`, `ghs` equals `GHS`) so JSON formatting or field order cannot cause a false `409`. A genuinely different amount or currency changes the hash and is rejected.

---

### 6. Developer's Choice: key expiry (TTL)

**What:** every stored idempotency key expires after a configurable time (`gateway.ttl`, default **24 hours**). Expired keys are rejected lazily on access *and* purged by a scheduled cleanup job (`gateway.cleanup-interval`, default every minute).

**Why it matters for a real fintech company:**

1. **Memory safety.** A payment processor handles millions of requests. Without expiry, the key store grows forever and the service eventually runs out of memory. This is the most likely way this design would fail in production.
2. **It matches the real-world retry window.** Client retries happen within seconds or minutes, not weeks. Keeping keys for 24 hours covers any realistic retry.

**How it behaves:**

- The expiry timer starts when the response is **stored** (not when the request arrives), and an in-flight entry never expires mid-processing.
- At or after expiry, the same key is treated as a brand-new key.
- The TTL is covered by unit tests with a controllable clock (`IdempotencyServiceTest`).

---

### 7. Project structure

```
src/main/java/com/amalitech/projact_challenge/idempotency_gateway/
├── IdempotencyGatewayApplication.java   # entry point
├── config/
│   ├── GatewayProperties.java           # gateway.* settings (ttl, delays, timeouts)
│   └── ClockConfig.java                 # injectable Clock
├── controller/
│   └── PaymentController.java           # POST /process-payment, header and body validation
├── service/
│   ├── IdempotencyService.java          # owner/follower logic, in-flight wait, TTL purge
│   ├── IdempotencyEntry.java            # per-key state (fingerprint, future, expiry)
│   └── PaymentProcessor.java            # simulated payment backend (2 s delay)
├── dto/                               # PaymentRequest, PaymentResponse, StoredResponse, ErrorResponse
└── exception/                           # ApiException, GlobalExceptionHandler
src/test/java/com/amalitech/projact_challenge/idempotency_gateway/
├── PaymentApiTest.java                  # HTTP-level tests (user stories, concurrency, validation)
└── IdempotencyServiceTest.java          # unit tests (TTL, failures, conflicts)
```
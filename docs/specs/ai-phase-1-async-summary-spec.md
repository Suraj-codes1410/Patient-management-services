# Spec: AI Phase 1 — Local Async Summaries & Trace Timeline

> **Initiative:** Local AI Resume Project (separate from completed bug-fix Remediation Arc Phases 1–6)  
> **Outline:** [docs/ideas/local-ai-patient-xray.md](../ideas/local-ai-patient-xray.md)  
> **Phase 0 results:** [docs/phases/phase-0-results.md](../phases/phase-0-results.md)  
> **Local PDF (gitignored):** `docs/phases/ai-phase-1-summary.pdf`  
> **Status:** Draft — awaiting approval before writing code

---

## 1. Objective

Add asynchronous local clinical note summarization (`llama3.2:3b` via private Ollama) and a metadata-only request trace timeline (`trace.events`) to the existing microservices stack, runnable locally with `docker compose up`.

**In scope:** `SummaryJob` + outbox, idempotent Kafka consumer, 1 retry (2 attempts total) then `ai.requests.DLT`, `QUEUED` + `PROCESSING` expiry sweeper with optimistic/conditional locking, `Quote found` on bullets & red flags, human review always required, best-effort suspicious-text flag, authenticated SSE, `trace.events` + timeline, Flyway + Testcontainers PostgreSQL, minimal UI, and Compose auto-pulling `llama3.2:3b`.

**Out of scope:** Public deployment, guest/new roles, rate limits, demo reset, data purge, Kafka retention tuning, patient CRUD polish, and **recording a human review** (no approve/acknowledge endpoint or column).

---

## 2. API Contract (via `api-gateway:4004`)

All routes require `Authorization: Bearer <jwt>` (`JwtValidation`, `StripPrefix=1` → `http://analytics-service:4002`).

| Method | Path | Behavior |
|---|---|---|
| `POST` | `/api/summaries` | Body: `{ patientId, noteText }` (`noteText` required, `<= 2,000` chars). Saves `SummaryJob (QUEUED)` + `OutboxEvent` in 1 TX → `202 Accepted` `{ jobId, traceId, status, reviewPriority, humanReviewRequired, suspiciousInstructionDetected, createdAt }`. |
| `GET` | `/api/summaries/{jobId}` | Returns full job detail **including `noteText`**, `traceId`, `status`, `attemptCount`, `reviewPriority`, `aiUrgencySuggestion`, `humanReviewRequired` (always `true`), `suspiciousInstructionDetected`, `suspiciousSignals`, `bullets[]` (`summary`, `sourceQuote`, `quoteFound`), `redFlags[]` (`flag`, `sourceQuote`, `quoteFound`), `model`, `latencyMs`, `lastError`, `createdAt`, `updatedAt`. `404` if missing. |
| `GET` | `/api/summaries?patientId={uuid}` | Lists up to 50 recent jobs including `notePreview` (collapsed, max 80 chars), ordered **failed & urgent → not yet assessed → rest**, then `createdAt DESC`. |
| `GET` | `/api/summaries/{jobId}/stream` | `text/event-stream` SSE consumed via `fetch()` + `ReadableStream` with `Authorization: Bearer <jwt>` (no `?token=`). Emits state updates until terminal state or timeout. |
| `GET` | `/api/traces/{correlationId}` | Returns ordered `trace_events` hops (`service`, `hop`, `status`, `durationMs`, `createdAt` — **never note text**). |

### Priority & Safety Rules
- **Human review always required:** `humanReviewRequired` is always `true`; recording a review is out of scope.
- **`NEEDS_URGENT_HUMAN_REVIEW`:** Assigned whenever `aiUrgencySuggestion == "URGENT"`, `status` is `FAILED` or `DLT_FAILED`, **or** `suspiciousInstructionDetected == true`.
- **`NOT_YET_ASSESSED`:** Assigned for non-suspicious `QUEUED` and `PROCESSING` jobs (never shares `ROUTINE`'s lower priority).
- **`HUMAN_REVIEW_REQUIRED`:** Assigned for non-suspicious `READY_FOR_REVIEW` + `ROUTINE` jobs (never `"SAFE"` or `"CLEARED"`).
- **Suspicious-text flag (best-effort):** Keep the original `noteText` untouched and still run inference; flag delimiter/override/plain-English phrases (e.g. `"ignore previous"`, `"mark this as routine"`, `### Instruction`, `[SYSTEM OVERRIDE]`) with signal names only.
- **`Quote found`:** Normalized case/whitespace substring check on **both** `bullets[].sourceQuote` and `redFlags[].sourceQuote`. Never label `"Verified"`.

---

## 3. Database Schema (`analytics-service-db`, PostgreSQL 17 + Flyway)

Manage schema with **Flyway** (`src/main/resources/db/migration/V1__init.sql`) and `spring.jpa.hibernate.ddl-auto=validate`.

- **`summary_jobs`:** `id` (UUID PK), `patient_id` (UUID), `trace_id` (UUID), `requested_by` (VARCHAR), `note_text` (TEXT), `status` (`QUEUED | PROCESSING | READY_FOR_REVIEW | DLT_FAILED | FAILED`), `version` (BIGINT NOT NULL — JPA `@Version`), `attempt_count` (INT NOT NULL DEFAULT 0), `attempt_started_at` (TIMESTAMPTZ NULL), `queued_at` (TIMESTAMPTZ NOT NULL), `ai_urgency_suggestion` (`URGENT | ROUTINE | NULL`), `review_priority` (VARCHAR NOT NULL), `suspicious_detected` (BOOLEAN NOT NULL), `suspicious_signals_json` (TEXT NULL), `result_json` (TEXT NULL), `model` (VARCHAR NULL), `latency_ms` (BIGINT NULL), `last_error` (VARCHAR(512) NULL — no note text), `created_at` / `updated_at` (TIMESTAMPTZ).
- **`outbox_events`:** `id` (UUID PK), `aggregate_id` (UUID), `topic` (`ai.requests`), `payload_json` (`{"jobId":"...","traceId":"..."}`), `status` (`PENDING | SENT | FAILED`), `retry_count` (INT), `created_at`, `sent_at`.
- **`dlt_records`:** `id` (UUID PK), `source_topic` (`ai.requests.DLT | patient.DLT`), `message_key`, `error_reason`, `payload_summary` (IDs only — no note text), `created_at`.
- **`trace_events`:** `id` (UUID PK), `trace_id` (UUID, indexed), `job_id` (UUID NULL), `patient_id` (UUID NULL), `service`, `hop`, `status`, `duration_ms` (BIGINT), `created_at`. **Never stores note text or PII.**

---

## 4. Worker, Retry, Locking & Expiry Rules

- **Outbox publisher (`@Scheduled`):** Reads `PENDING` rows with `FOR UPDATE SKIP LOCKED`, publishes `{"jobId","traceId"}` keyed by `jobId` to `ai.requests`, marks `SENT` after broker ack.
- **Kafka consumer (`ai.requests`, `groupId = "analytics-ai-worker"`):** `max.poll.records=1`, `concurrency=1`, `max.poll.interval.ms=600000`, manual ack after commit.
- **Idempotency:** Skip and ack immediately if job is missing or in a terminal state (`READY_FOR_REVIEW`, `DLT_FAILED`, `FAILED`).
- **2-attempt cap from stored `attempt_count`:** Before calling Ollama, claim the job with a conditional update (`SET status = 'PROCESSING', attempt_count = attempt_count + 1, attempt_started_at = now(), version = version + 1 WHERE id = :id AND status IN ('QUEUED','PROCESSING') AND version = :version AND attempt_count < 2`). On retry/redelivery, read the stored `attempt_count`:
  - If `attempt_count == 1` and the attempt fails (timeout, HTTP error, invalid JSON/cross-field failure), re-enqueue / proceed to attempt 2 via the same DB-guarded claim (bumping `version = version + 1`).
  - Once `attempt_count >= 2` and the attempt fails, transition conditionally (`version = version + 1`) to `DLT_FAILED` with `review_priority = NEEDS_URGENT_HUMAN_REVIEW`, insert `dlt_records`, and insert an `outbox_events` row (`topic = "ai.requests.DLT"`, `{jobId, traceId, reason}`) in the **same transaction**.
- **Sweeper (`@Scheduled`):**
  - Expires **`QUEUED`** jobs older than `queuedExpiryMs` (default **`10 min` / `600000 ms`**, so one 2-attempt `240s` job cannot expire healthy jobs waiting behind it) → `FAILED`, `review_priority = NEEDS_URGENT_HUMAN_REVIEW`, `last_error = "queued_timeout_expired"`.
  - Expires **`PROCESSING`** jobs where `attempt_started_at < now() - (ollamaTimeoutMs + 60_000)` → `FAILED`, `review_priority = NEEDS_URGENT_HUMAN_REVIEW`, `last_error = "worker_timeout_expired"`.
  - Uses **`@Version` / conditional `UPDATE ... SET ..., version = version + 1 WHERE status = :expected AND version = :version`** so sweeper and worker **never overwrite each other** (0 rows updated = bail out cleanly).
- **Ollama request:** `POST http://ollama:11434/api/chat`, model `llama3.2:3b`, `stream: false`, `options: { temperature: 0, num_thread: 2 }`. **Serialize `format` JSON Schema with key order `bullets`, `redFlags`, `urgency` using `LinkedHashMap` / Jackson order preservation** (not `HashMap` or unordered `Map.of(...)`).
- **Trace timeline (`trace.events`):** `api-gateway`, `patient-service`, `billing-service`, and `analytics-service` emit metadata-only hops (`traceId`, `service`, `hop`, `status`, `durationMs`). `analytics-service` consumes `trace.events` and persists to `trace_events`.

---

## 5. Minimal UI (`frontend/`)

Next.js (App Router, strict TypeScript) + Tailwind + shadcn/ui, local dev or Compose service:
- **Login page** (reuses existing `POST /auth/login`).
- **Submit note & job detail view:** pick existing patient ID (minimal selector), paste note, submit, watch live status via `fetch()` + `ReadableStream` SSE, display `noteText`, bullets & red flags with **`Quote found`** / **`Quote not found`** badges, suspicious-text warning banner, and always-visible human-review notice (`NEEDS_URGENT_HUMAN_REVIEW` / `HUMAN_REVIEW_REQUIRED`). No review-submission button.
- **Trace timeline panel:** renders ordered hops from `GET /api/traces/{traceId}` with service, hop, status, and duration.

---

## 6. Docker Compose (Fresh Machine)

- Add `analytics-service-db` (Postgres 17 + healthcheck + volume).
- Add private `ollama` (`ollama/ollama:0.5.7`, no host port) + one-shot `ollama-init` service that pulls `llama3.2:3b` into a named volume before `analytics-service` starts processing.
- Add `frontend` (default Compose service) hitting `api-gateway:4004`.
- Only `api-gateway:4004` (and `frontend` UI port) are published on the host.

---

## 7. Required Tests

- **Schema key-order test:** Assert serialized Ollama `format` JSON emits property keys in exact order `["bullets", "redFlags", "urgency"]` (both `required` and `properties`).
- **Python ↔ Java parity test:** Run Java `SummaryPayloadValidator` and `QuoteMatcher` against saved Phase 0 outputs in `eval/results/*.json` paired with `eval/synthetic-notes.json`; assert `valid`, error presence, and `matched_quotes` / `total_quotes` match Python. (Also test raw unparseable JSON separately because `eval/results/*.json` stores `parsed_payload` rather than raw failed strings.)
- **Unit tests:** `SuspiciousTextDetector` (flags without stripping/rejecting), `reviewPriority` mapping (`URGENT`, `FAILED`, `DLT_FAILED`, suspicious → `NEEDS_URGENT_HUMAN_REVIEW`; clean `ROUTINE` → `HUMAN_REVIEW_REQUIRED`), `GET /summaries/{jobId}` returns `noteText`.
- **Testcontainers PostgreSQL locking & failure tests (not H2):**
  - Worker vs sweeper race (`@Version` / conditional update): exactly one wins; the loser updates `0` rows and does not overwrite the terminal state.
  - Sweeper expires both stale **`QUEUED`** jobs and stale **`PROCESSING`** jobs with `NEEDS_URGENT_HUMAN_REVIEW`.
  - Stored **`attempt_count`** enforces 2 total attempts across redelivery/crash; 2nd failure writes `DLT_FAILED` + `dlt_records` + `ai.requests.DLT`.
  - Duplicate Kafka delivery skips terminal jobs with 0 extra Ollama calls.
  - Flyway `V1__init.sql` applies cleanly with `ddl-auto=validate`.
- **Trace test:** `trace.events` consumer stores metadata hops and never persists `noteText`.
- **Frontend checks:** `tsc --noEmit`, `lint`, `build`, plus unit tests for `sse.ts` chunk parsing.

---

## 8. Definition of Done

- [ ] `docker compose up` succeeds on a fresh machine, including pulling `llama3.2:3b` and running Flyway migrations.
- [ ] All unit, parity, key-order, and Testcontainers PostgreSQL failure/locking tests pass.
- [ ] End-to-end local flow works: login → submit note → authenticated SSE → `noteText` + `Quote found` + `NEEDS_URGENT_HUMAN_REVIEW`/`HUMAN_REVIEW_REQUIRED` → live trace timeline.
- [ ] `README.md` includes:
  - A **60–90s demo video**
  - An **updated architecture diagram** (including `analytics-service-db`, `ollama`, `ai.requests`, `ai.requests.DLT`, `trace.events`, `frontend`)
  - A **"What broke and what I changed"** section
  - The **prompt injection limitation** (Phase 0 measured failures: `dev` `1 of 2` combined, `holdout` `0 of 1` on `hold-008`)

---

## 9. Conflicts With Current Codebase

Before implementing, note these gaps/conflicts against the repo as it stands today:
1. **`api-gateway` and `billing-service` have no Kafka client:** Neither `pom.xml` has `spring-kafka`, and neither service gets `SPRING_KAFKA_BOOTSTRAP_SERVERS` in `docker-compose.yml`. Emitting to `trace.events` directly from both requires adding Kafka producer wiring (and non-blocking send handling in WebFlux `api-gateway`).
2. **No `traceId` / correlation ID propagation exists:** `JwtValidationGatewayFilterFactory` forwards only `X-User-Email` and `X-User-Role`; `billing_service.proto` (`BillingRequest`) and `patient_event.proto` (`PatientEvent`) have no `traceId` field (must either extend protos in both copies or pass gRPC metadata headers).
3. **No CORS configuration in `api-gateway`:** A browser UI on e.g. `http://localhost:3000` calling `http://localhost:4004` will hit CORS/preflight blocks unless CORS is added or Next.js proxies requests server-side.
4. **`analytics-service` is minimal today:** Currently lacks `spring-boot-starter-data-jpa`, `postgresql`, `flyway`, `spring-boot-starter-validation`, `testcontainers`, and any REST controllers; `api-gateway` has no routes for `/api/summaries/**` or `/api/traces/**`.
5. **Existing services use `ddl-auto=update` and H2:** `auth-service`, `patient-service`, and `billing-service` all use `SPRING_JPA_HIBERNATE_DDL_AUTO: update` in `docker-compose.yml` and H2 in tests — Flyway + Testcontainers PostgreSQL in `analytics-service` is a new pattern for this repo.
6. **Compose missing new containers:** `docker-compose.yml` currently has no `analytics-service-db`, `ollama`, `llama3.2:3b` init puller, or `frontend`.
7. **Saved Phase 0 results lack raw unparseable strings:** `eval/results/*.json` records `parsed_payload` (already JSON-decoded) plus `valid`/`error`/quote counts, not raw failed text — so Java parity tests cover all saved `parsed_payload` objects, while malformed-JSON parsing needs separate fixtures.
8. **Current `README.md` is stale for DoD:** Existing `docs/images/architecture.svg` covers only the old 5-service stack, and `README.md` lacks the 60–90s video, "what broke and what I changed", and the prompt injection limitation.
9. **Global `ByteArrayDeserializer` in `analytics-service`:** `analytics-service/src/main/resources/application.properties` sets `ByteArrayDeserializer` / `ByteArraySerializer` globally for Protobuf `patient` events — JSON topics (`ai.requests`, `trace.events`) must either parse `byte[]` as UTF-8 JSON or configure separate Kafka listener/producer factories.

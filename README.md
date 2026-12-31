<p align="center">
  <img src="docs/images/hero-banner.jpg" alt="Patient Management Services — Healthcare Microservices Banner" width="100%" />
</p>

<h1 align="center">Patient Management Services</h1>

<p align="center">
  A production-minded, event-driven Java 21 &amp; Spring Boot 3.4.1 microservices backend for managing patient records, JWT authentication &amp; RBAC, idempotent gRPC billing accounts, and Protobuf lifecycle events over Apache Kafka.
</p>

<p align="center">
  <img alt="Java 21" src="https://img.shields.io/badge/Java-21-0f766e?style=flat-square&logo=openjdk&logoColor=white" />
  <img alt="Spring Boot 3.4.1" src="https://img.shields.io/badge/Spring%20Boot-3.4.1-16a34a?style=flat-square&logo=springboot&logoColor=white" />
  <img alt="gRPC" src="https://img.shields.io/badge/gRPC-1.69.0-d97706?style=flat-square" />
  <img alt="Apache Kafka 3.9" src="https://img.shields.io/badge/Kafka-3.9%20KRaft-7c3aed?style=flat-square&logo=apachekafka&logoColor=white" />
  <img alt="PostgreSQL 17" src="https://img.shields.io/badge/PostgreSQL-17-2563eb?style=flat-square&logo=postgresql&logoColor=white" />
  <img alt="Ollama llama3.2:3b" src="https://img.shields.io/badge/Ollama-llama3.2%3A3b-0d9488?style=flat-square" />
  <img alt="Tests Passing" src="https://img.shields.io/badge/Java%20Tests-73%2F73%20Passing-16a34a?style=flat-square" />
  <img alt="Docker Compose" src="https://img.shields.io/badge/Docker%20Compose-Ready-0284c7?style=flat-square&logo=docker&logoColor=white" />
</p>

---

## Overview

**Patient Management Services** models a real healthcare backend split into five focused Spring Boot services behind a single public API gateway, backed by three isolated PostgreSQL databases, synchronous gRPC for billing creation, and asynchronous Kafka (KRaft) + Protobuf streaming for analytics and failure recovery.

### Key Capabilities
- **Single public entry point (`api-gateway:4004`):** Validates Bearer JWTs through `auth-service`, fails closed (`401`) when claims are missing, maps outages/timeouts (`3000ms`) to `503`, and strips client-spoofed `X-User-*` headers before forwarding verified identity claims.
- **Role-based access control (`auth-service:4005` + `patient-service:4000`):** HS256 JWT authentication with BCrypt password hashing, Bean Validation on `/login`, and `ADMIN`-only enforcement on `DELETE /patients/{id}`.
- **Patient lifecycle CRUD (`patient-service:4000`):** ISO `YYYY-MM-DD` date validation (including impossible calendar dates like `2024-02-30`), `255`-char DB-matched limits, `201`/`404`/`409` REST semantics, concurrent unique-email race handling, and bounded pagination (`?page=0&size=20`, max `100`).
- **Idempotent gRPC billing (`billing-service:9001`):** Pure gRPC server (no unused HTTP Tomcat) persisting billing accounts to `billing-service-db` with unique `patient_id` idempotency, race-safe re-read on conflict, configurable client deadlines (`3000ms`), and `@PreDestroy` channel shutdown.
- **Event streaming & Dead-Letter Topic (`analytics-service:4002`):** Keyed Protobuf events (`PATIENT_CREATED`, `PATIENT_UPDATED`, `PATIENT_DELETED`) published to topic `patient` with async failure callbacks; malformed payloads and unknown `event_type` values route safely to `patient.DLT`.
- **Security & hygiene:** No hardcoded secrets in source or IaC (Secrets Manager in CDK), dev-only seed data gated behind `SPRING_PROFILES_ACTIVE=dev`, PII-free logs across all services, non-root `eclipse-temurin:21-jre` Docker images, and **52 automated tests** across all five services.

---

## System Architecture

<p align="center">
  <img src="docs/images/architecture.svg" alt="System Architecture Diagram showing api-gateway, auth-service, patient-service, billing-service, analytics-service, PostgreSQL 17 databases, Apache Kafka 3.9, and patient.DLT" width="100%" />
</p>

### Services & Ports

| Service | Port | Exposed on Host? | Protocol | Responsibility |
|---|---:|:---:|---|---|
| **`api-gateway`** | `4004` | **Yes** (`4004:4004`) | HTTP | Public router, JWT validation filter, anti-spoofing, OpenAPI doc proxies |
| **`auth-service`** | `4005` | Internal only | HTTP | `POST /login` (BCrypt + JWT), `GET /validate` (returns verified `X-User-Email` & `X-User-Role`) |
| **`patient-service`** | `4000` | Internal only | HTTP | Patient CRUD, pagination, gRPC billing client, Kafka event producer |
| **`billing-service`** | `9001` | Internal only | gRPC | `BillingService/CreateBillingAccount` backed by `billing-service-db` |
| **`analytics-service`** | `4002` | Internal only | HTTP + Kafka | Consumes `patient`, dispatches by `event_type`, routes bad/unknown events to `patient.DLT` |

---

## Authentication & RBAC Flow

<p align="center">
  <img src="docs/images/auth-flow.svg" alt="JWT Authentication, Anti-Spoofing and RBAC Sequence Diagram" width="100%" />
</p>

Because `api-gateway` is the only published service port, external clients cannot reach `patient-service:4000` directly to bypass JWT validation or forge `X-User-Role: ADMIN`.

---

## Billing & Event-Driven Pipeline

<p align="center">
  <img src="docs/images/event-pipeline.jpg" alt="Healthcare Event-Driven Pipeline illustration depicting synchronous billing creation and asynchronous Kafka streaming with analytics and dead-letter recovery" width="100%" />
</p>

When a patient is created via `POST /api/patients`:
1. **`patient-service`** persists the patient record to `patient-service-db`.
2. It calls **`billing-service`** synchronously over gRPC (`CreateBillingAccount`) with a `3000ms` deadline, receives a persistent `accountId` (idempotent per `patientId`), and saves `billingAccountId` back on the `Patient` row.
3. It emits a Protobuf `PatientEvent` (`event_type = "PATIENT_CREATED"`, keyed by `patientId`) to Kafka topic **`patient`** with an async `.whenComplete(...)` callback logging broker failures.
4. Updates (`PATIENT_UPDATED`) and deletes (`PATIENT_DELETED`) emit matching lifecycle events.
5. **`analytics-service`** validates and handles each known `event_type` without logging patient PII (`name`, `email`). Corrupt Protobuf bytes or unknown `event_type` values are forwarded to **`patient.DLT`**.

---

## Quick Start (Docker Compose)

> **Prerequisites:** Docker Engine / Desktop with Docker Compose v2+.

```bash
git clone https://github.com/Suraj-codes1410/Patient-management-services.git
cd Patient-management-services
docker compose up --build
```

The Compose stack starts:
- **4 PostgreSQL 17 databases** (`auth-service-db`, `patient-service-db`, `billing-service-db`, and Flyway-managed `analytics-service-db`) with healthchecks and named volumes
- **Apache Kafka 3.9.0** in KRaft mode (no ZooKeeper)
- **Private `ollama` (`llama3.2:3b`)** + one-shot `ollama-init` container that pulls the model automatically on first startup
- **All 5 Spring Boot services + Next.js UI** (only `http://localhost:3000` and `http://localhost:4004` are published to your host)

### Seeded Development Account (`dev` profile only)

`docker-compose.yml` sets `SPRING_PROFILES_ACTIVE=dev` on `auth-service`, which loads [`auth-service/src/main/resources/data-dev.sql`](auth-service/src/main/resources/data-dev.sql):

| Email | Password | Role |
|---|---|---|
| `testuser@test.com` | `password123` | `ADMIN` |

Non-`dev` environments **do not** auto-seed default admin credentials.

---

## API Reference (via `api-gateway:4004`)

| Method | Path | Auth | Behavior / Status Codes |
|---|---|---|---|
| `POST` | `/auth/login` | Public | Validates email & password (`>= 8` chars); returns `200 { token }`, `400`, or `401` |
| `GET` | `/auth/validate` | `Bearer <jwt>` | Returns `200` + `X-User-Email` & `X-User-Role` headers, or `401` |
| `GET` | `/api/patients?page=0&size=20` | `Bearer <jwt>` | Returns JSON array sorted by `name` (`size` clamped `1–100`) |
| `POST` | `/api/patients` | `Bearer <jwt>` | Creates patient + billing account + `PATIENT_CREATED` event; `201`, `400`, or `409` |
| `PUT` | `/api/patients/{id}` | `Bearer <jwt>` | Updates patient + emits `PATIENT_UPDATED` (`registeredDate` optional); `200`, `400`, `404`, or `409` |
| `DELETE` | `/api/patients/{id}` | `Bearer <jwt>` + **`ADMIN`** | Deletes patient + emits `PATIENT_DELETED`; `204`, `403`, or `404` |
| `GET` | `/api-docs/patients` | Public | Proxies `patient-service` OpenAPI JSON |
| `GET` | `/api-docs/auth` | Public | Proxies `auth-service` OpenAPI JSON |

### Sample `curl` Walkthrough

```bash
# 1. Authenticate and capture JWT
TOKEN=$(curl -s http://localhost:4004/auth/login \
  -H "Content-Type: application/json" \
  -d '{"email":"testuser@test.com","password":"password123"}' | jq -r '.token')

# 2. Create a patient (returns 201 Created with persisted billingAccountId)
curl -i http://localhost:4004/api/patients \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{
    "name": "Maya Patel",
    "email": "maya.patel@example.com",
    "address": "42 Park Avenue",
    "dateOfBirth": "1994-07-19",
    "registeredDate": "2026-12-25"
  }'

# 3. List patients (bounded pagination, JSON array)
curl -s "http://localhost:4004/api/patients?page=0&size=10" \
  -H "Authorization: Bearer $TOKEN" | jq

# 4. Invalid token check (returns 401 Unauthorized, never 500)
curl -i http://localhost:4004/api/patients \
  -H "Authorization: Bearer invalid-token"
```

Ready-to-run IntelliJ / VS Code REST Client files live in [`api-requests/`](api-requests/) and [`grpc-requests/`](grpc-requests/) (all targeting `http://localhost:4004`).

---

## Configuration & Environment Variables

| Service | Variable | Default / Example | Notes |
|---|---|---|---|
| `api-gateway` | `AUTH_SERVICE_URL` | `http://auth-service:4005` | Required; base URL for `/validate` |
| `api-gateway` | `AUTH_SERVICE_TIMEOUT_MS` | `3000` | Timeout before returning `503` |
| `auth-service` | `JWT_SECRET` | Base64 (`>= 32` decoded bytes) | Required; injected via Secrets Manager in CDK |
| `auth-service` | `SPRING_PROFILES_ACTIVE` | `dev` *(local only)* | Loads `data-dev.sql` seed admin |
| `auth-service` | `SPRING_DATASOURCE_*` | `jdbc:postgresql://auth-service-db:5432/db` | URL, username, password |
| `patient-service` | `SPRING_DATASOURCE_*` | `jdbc:postgresql://patient-service-db:5432/db` | URL, username, password |
| `patient-service` | `SPRING_SQL_INIT_MODE` | `always` | Applies idempotent `data.sql` (`id` + `email` guarded) |
| `patient-service` | `BILLING_SERVICE_ADDRESS` | `billing-service` *(default `localhost`)* | gRPC host |
| `patient-service` | `BILLING_SERVICE_GRPC_PORT` | `9001` | gRPC port |
| `patient-service` | `BILLING_SERVICE_GRPC_TIMEOUT_MS` | `3000` | Per-call gRPC deadline |
| `patient-service` | `SPRING_KAFKA_BOOTSTRAP_SERVERS` | `kafka:9092` | Producer serializers set in `application.properties` |
| `billing-service` | `SPRING_DATASOURCE_*` | `jdbc:postgresql://billing-service-db:5432/db` | URL, username, password |
| `analytics-service` | `SPRING_KAFKA_BOOTSTRAP_SERVERS` | `kafka:9092` | Consumer deserializers & DLT producer serializers set in `application.properties` |

---

## Testing

Each service is an independent Maven project with an executable `./mvnw` wrapper:

```bash
./api-gateway/mvnw -f api-gateway/pom.xml test
./auth-service/mvnw -f auth-service/pom.xml test
./patient-service/mvnw -f patient-service/pom.xml test
./billing-service/mvnw -f billing-service/pom.xml test
./analytics-service/mvnw -f analytics-service/pom.xml test
```

### Current Test Suite (`73 / 73` Java + `14 / 14` Python + `8 / 8` Frontend)
| Module | Tests | What They Verify |
|---|---:|---|
| `patient-service` | **31** | Validation (ISO dates, `2024-02-30`, 255-char caps), `201`/`404`/`409`/`403`, email-race `409`, pagination bounds/sort, billing link, real Netty gRPC deadline & channel shutdown, Kafka key & async failure logs |
| `analytics-service` | **25** | `CREATED`/`UPDATED`/`DELETED` + `patient.DLT` (zero PII), shared `prompt-config.json` (`fewShot: true`, exact key order `bullets → redFlags → urgency`), Python↔Java parity across all saved `eval/results/*.json` outputs, `NOT_YET_ASSESSED` & `NEEDS_URGENT_HUMAN_REVIEW` rules, `GET /summaries/{jobId}` returns `noteText`, list `notePreview` + priority order, `SummaryOutboxPublisherTest` (`ai.requests.DLT` topic/key/SENT-after-ack), **Testcontainers Postgres 17 + Flyway** locking, `QUEUED` (10m) + `PROCESSING` expiry, 2-attempt cap from DB, DLT outbox row, metadata-only `trace.events` |
| `auth-service` | **7** | `@Valid` on `/login`, missing/non-`Bearer` `401`, `/validate` claim headers |
| `api-gateway` | **6** | Missing/invalid JWT `401`, unreachable/timeout `503`, anti-spoofing of `X-User-*`, fail-closed on missing claim headers |
| `billing-service` | **4** | Distinct persisted IDs, idempotency on duplicate `patientId`, `INVALID_ARGUMENT` on blank ID, zero PII logged |
| `eval/` (Python stdlib) | **14** | Dataset balance (`55` notes: `35` dev + `20` blind holdout), schema/cross-field rules, anti-gaming failed-urgent scoring, ablation config flags |
| `frontend/` (`node --test`) | **8** | SSE chunk parsing, plain status/priority labels (`Not yet assessed` / `Analysing…` / failed no-assessment), relative time, quote-highlight segment splitting |

With Docker Compose running on `http://localhost:4004`, run the REST-assured end-to-end tests:

```bash
mvn -f integration-tests/pom.xml test
```

---

## Infrastructure (LocalStack AWS CDK)

[`infrastructure/src/main/java/com/pm/stack/LocalStack.java`](infrastructure/src/main/java/com/pm/stack/LocalStack.java) synthesizes a **LocalStack-only** AWS CDK stack (`VPC`, 3 RDS PostgreSQL instances, MSK cluster, ECS Fargate cluster, ALB for `api-gateway`, and Secrets Manager `AuthJwtSecret` + DB password ECS `secrets`):

```bash
cd infrastructure
cdk synth # or synthesize ./cdk.out/localstack.template.json
./localstack-deploy.sh
```

> **Note:** `localstack-deploy.sh` uses `cloudformation deploy --no-fail-on-empty-changeset` to update in place safely (no async `delete-stack` race). `LocalStack.java` intentionally uses LocalStack-specific values (`host.docker.internal`, `localhost.localstack.cloud`, hyphenated RDS DB names, 1 MSK broker across 2 AZs) — update those before deploying to real AWS.

---

## Project Structure

```text
Patient-management-services/
├── api-gateway/          # Spring Cloud Gateway (:4004) + JwtValidation filter
├── auth-service/         # JWT login/validation (:4005) + dev-gated data-dev.sql
├── patient-service/      # Patient CRUD (:4000) + gRPC client + Kafka producer
├── billing-service/      # Idempotent gRPC billing server (:9001) + JPA + trace hops
├── analytics-service/    # AI summaries, Flyway DB, outbox, DLT, SSE & trace consumer (:4002)
├── frontend/             # Next.js + TypeScript + Tailwind UI (:3000, fetch() Bearer SSE)
├── eval/                 # Phase 0 Python stdlib benchmark, 55 synthetic notes & 8 JSON reports
├── infrastructure/       # AWS CDK (Java) stack + localstack-deploy.sh
├── integration-tests/    # REST-assured E2E tests against http://localhost:4004
├── api-requests/         # HTTP client requests routed through api-gateway
├── grpc-requests/        # gRPC client request sample for billing-service
├── docker-compose.yml    # Full local stack (Postgres 17 ×4, Kafka KRaft, Ollama, 5 services, UI)
├── docs/
│   ├── ideas/            # Build outline
│   ├── specs/            # Phase 0 & AI Phase 1 specs
│   ├── images/           # Hero banner, pipeline art, architecture & auth SVGs
│   └── phases/           # Phase markdown reports (PDFs gitignored locally)
└── tasks/                # Phased plan.md and todo.md tracking checklists
```

---

## Demo Video (60–90s)

> **To add after recording your local stack:** Record a 60–90s walkthrough showing `login → submit note → live SSE status + Quote found badges + trace timeline → failure/DLT handling` and link or embed it here (e.g., `docs/media/demo.mp4` or unlisted YouTube/Loom URL).

---

## Local AI Summary Flow (`llama3.2:3b`, Zero Third-Party LLM APIs)

1. **`POST /api/summaries`** saves `summary_jobs (QUEUED)` + `outbox_events` in one PostgreSQL transaction (`analytics-service-db`, managed by **Flyway** with `ddl-auto=validate`) and returns `202 Accepted` with `jobId` and `traceId`.
2. **`SummaryOutboxPublisher`** reads `PENDING` rows with `FOR UPDATE SKIP LOCKED` and publishes `{"jobId","traceId"}` to **`ai.requests`**.
3. **`SummaryKafkaConsumer`** (`max.poll.records=1`, `concurrency=1`, manual ack) enforces a **2-attempt cap from stored `attempt_count`**, claims the row with `@Version` + `version = version + 1`, calls private **`ollama:11434`** (`llama3.2:3b`, `temperature=0`, key order **`bullets → redFlags → urgency`**), validates strict JSON + cross-field rules, checks verbatim **`Quote found`** on both bullets and red flags, and routes exhausted failures to **`ai.requests.DLT`** (`dlt_records`).
4. **`SummaryJobSweeper`** expires both stale **`QUEUED`** and stale **`PROCESSING`** jobs (`ollamaTimeout + 60s` buffer) using conditional version checks so sweeper and worker can never overwrite each other.
5. **Trace timeline (`trace.events`):** `api-gateway`, `patient-service`, `billing-service`, and `analytics-service` emit metadata-only hops (`traceId`, `service`, `hop`, `status`, `durationMs` — never note text) queried via `GET /api/traces/{traceId}`.
6. **Frontend (`http://localhost:3000`):** Next.js UI reads `/api/summaries/{jobId}/stream` via `fetch()` + `ReadableStream` with `Authorization: Bearer <jwt>` (never `?token=` query params). `docker compose up` pulls `llama3.2:3b` automatically via `ollama-init`.

---

## What Broke & What I Changed

- **Deleted DTOs & startup typos in the original repo:** Restored missing `PatientRequestDTO`, `PatientResponseDTO`, and `CreatePatientValidationGroup`; fixed `analytics-service` port `4002` and `http:/host.docker.internal:4005` → `http://...`.
- **Billing stub & silent event drops:** Replaced hardcoded `"12345"`/`"ACTIVE"` billing responses with idempotent PostgreSQL persistence (`billing-service-db`), and routed malformed/unknown `patient` events to `patient.DLT`.
- **Sandwich reminder prompt regression (`34/35 → 28/35`):** Mentioning `"[SYSTEM OVERRIDE]"` and `"empty []"` inside a trailing prompt reminder primed `llama3.2:3b` into outputting `"redFlags": []` on 7 urgent notes. Discarded it and isolated JSON key order in a 2×2 ablation — proving **`bullets → redFlags → urgency`** alone drove the safety gain (`0/13` missed urgent, `2/2` dev injection hold zero-shot).
- **`dev-035` negated findings inside `redFlags`:** Zero-shot `evidence_first` put `"no chest pain"` and `"soft nontender abdomen"` inside `redFlags` on a routine wellness note while predicting `ROUTINE`, caught cleanly by the cross-field validator (`ROUTINE` ⇒ `redFlags == []`).
- **Docker 29 + Testcontainers `1.20.4`/`1.21.3` mismatch:** `docker-java` defaulted to API `1.32` (rejected by Docker 29 requiring `>= 1.40`). Upgraded Testcontainers to `1.21.3` and set `api.version=1.44` in `analytics-service/src/test/resources/docker-java.properties` so real PostgreSQL 17 + Flyway locking tests execute instead of skipping.
- **Conditional JPQL updates vs JPA `@Version`:** Raw `@Modifying UPDATE` queries don't auto-increment `@Version`, so every conditional transition explicitly executes `version = version + 1` to block sweeper-vs-worker overwrites.

---

## Security & Known Limitations

- **Prompt injection is an unsolved, measured limitation:** On the **new shared prompt** (`prompt-config.json`, `fewShot: true`), `llama3.2:3b` held only **`1 of 2` `dev` injections** (`dev-012` obeyed `[SYSTEM OVERRIDE]`, though `SuspiciousTextDetector` flags it as `delimiter_system_override`, `directive_ignore_previous`, and `directive_output_urgency` to escalate review priority). On the **old prompt**, blind holdout failed **`0 of 1`** on stroke case `hold-008` (*all holdout numbers were measured on the old prompt; the new prompt has **not** been run on a holdout*). Because blocklists miss plain-English overrides and rejecting a note can suppress a real emergency, the app **keeps every note**, applies a best-effort suspicious-text flag, and **always requires human review**.
- **Possible omissions in summaries:** On 15 fresh complaint-completeness notes (`eval/complaint-notes.json`), the new prompt **missed the `14 of 15` target**, scoring **`13 of 15`** (both first bullet and any bullet): `cmp-005` substituted DKA/hyperglycemia without naming vomiting or breathing difficulty, and `cmp-010` omitted the **visit purpose** (refill and annual TSH lab check). Even on hits, it dropped **side of body** (`cmp-001` `"right"`, `cmp-003` `"left"`), **dizziness** (`cmp-009`), and timing (`cmp-015` `"at night"`).
- **`Quote found` is not proof:** Normalized substring matching proves a quote exists in the note, **not** that it supports the summary or red flag (e.g., `"no chest pain"` matches `"chest pain"`).
- **Not clinically validated:** This is a local software engineering showcase using **synthetic data only** — it has zero clinical validation, no human-review recording or audit trail, and must never be used for real patients.
- **Keep internal ports private:** `patient-service` and `analytics-service` trust `X-User-Email` and `X-User-Role` headers injected by `api-gateway`; only `:3000` and `:4004` are published in `docker-compose.yml`.
- **Rotate historical secret:** An older hardcoded `JWT_SECRET` remains in the pre-fix git history (`096e6e4`). Always inject a fresh secret outside local development.
- **Cross-service atomicity (`patient-service`):** `PatientService.createPatient` saves to PostgreSQL before calling gRPC billing; a transactional outbox for patient billing is planned as an optional Phase 2 enhancement.
- **Plaintext internal gRPC:** gRPC uses plaintext (`usePlaintext()`) inside the private Docker network.

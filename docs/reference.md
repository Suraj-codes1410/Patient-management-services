# Reference Details

Supplemental technical reference moved out of the top-level [README.md](../README.md) to keep the main page brief.

---

## Auth & RBAC Flow

<p align="center">
  <img src="images/auth-flow.svg" alt="JWT validation, header stripping, and RBAC flow across api-gateway, auth-service, and patient-service" width="100%" />
</p>

Only `frontend` (`:3000`) and `api-gateway` (`:4004`) publish host ports in [docker-compose.yml](../docker-compose.yml). Internal services (`auth-service:4005`, `patient-service:4000`, `billing-service:9001`, `analytics-service:4002`) stay on the private Docker network. `api-gateway` strips any client-supplied `X-User-Email` and `X-User-Role` headers before attaching verified values returned by `auth-service /validate`.

---

## Billing & Patient Lifecycle Events

<p align="center">
  <img src="images/event-pipeline.jpg" alt="Patient creation calling gRPC billing and emitting Kafka patient events" width="100%" />
</p>

When a patient is created through `POST /api/patients`:

1. `patient-service` writes the patient row to `patient-service-db`.
2. It calls `billing-service` over plaintext gRPC (`CreateBillingAccount`, `3000 ms` deadline, `x-trace-id` metadata header). `billing-service` inserts or re-reads the billing row by unique `patient_id` in `billing-service-db` and returns `accountId`.
3. `patient-service` saves `billingAccountId` back on the patient row and emits a Protobuf `PatientEvent` (`PATIENT_CREATED`, keyed by `patientId`) to Kafka topic `patient`. Updates and deletes emit `PATIENT_UPDATED` and `PATIENT_DELETED`.
4. `analytics-service` consumes topic `patient` and logs only `patientId` and `eventType` (no name or email). Corrupt Protobuf bytes or unknown `event_type` values go to `patient.DLT`.

Note: `patient-service` writes to PostgreSQL before calling gRPC billing; it does not yet use a transactional outbox for patient creation or billing.

---

## Sample `curl` Walkthrough

```bash
# 1. Log in (dev profile only) and capture the JWT
TOKEN=$(curl -s http://localhost:4004/auth/login \
  -H "Content-Type: application/json" \
  -d '{"email":"testuser@test.com","password":"password123"}' | jq -r '.token')

# 2. Create a patient (returns 201 Created with billingAccountId)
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

# 3. List patients (page >= 0, size clamped to 1..100, sorted by name)
curl -s "http://localhost:4004/api/patients?page=0&size=10" \
  -H "Authorization: Bearer $TOKEN" | jq

# 4. Verify invalid token returns 401
curl -i http://localhost:4004/api/patients \
  -H "Authorization: Bearer invalid-token"
```

HTTP client files are in [api-requests/](../api-requests/) and a gRPC sample is in [grpc-requests/](../grpc-requests/).

---

## Environment Variables

| Service | Variable | Default in Compose / Code | Notes |
|---|---|---|---|
| `api-gateway` | `AUTH_SERVICE_URL` | `http://auth-service:4005` | Required base URL for `/validate` |
| `api-gateway` | `AUTH_SERVICE_TIMEOUT_MS` | `3000` | Timeout before returning `503` |
| `api-gateway` | `CORS_ALLOWED_ORIGINS` | `http://localhost:3000` | Allowed origin for browser requests |
| `api-gateway` | `SPRING_KAFKA_BOOTSTRAP_SERVERS` | `kafka:9092` | Used for `trace.events` hops |
| `auth-service` | `SPRING_PROFILES_ACTIVE` | `dev` *(local only)* | Loads `data-dev.sql` seed user |
| `auth-service` | `JWT_SECRET` | Dev Base64 default in Compose | Required Base64 key (`>= 32` decoded bytes) |
| `auth-service` | `SPRING_DATASOURCE_*` | `jdbc:postgresql://auth-service-db:5432/db` | Uses `AUTH_DB_PASSWORD` |
| `patient-service` | `SPRING_DATASOURCE_*` | `jdbc:postgresql://patient-service-db:5432/db` | Uses `PATIENT_DB_PASSWORD` |
| `patient-service` | `SPRING_SQL_INIT_MODE` | `always` | Applies idempotent `data.sql` |
| `patient-service` | `BILLING_SERVICE_ADDRESS` | `billing-service` *(code default `localhost`)* | gRPC host |
| `patient-service` | `BILLING_SERVICE_GRPC_PORT` | `9001` | gRPC port |
| `patient-service` | `BILLING_SERVICE_GRPC_TIMEOUT_MS` | `3000` | Per-call gRPC deadline |
| `patient-service` | `SPRING_KAFKA_BOOTSTRAP_SERVERS` | `kafka:9092` | `patient` and `trace.events` topics |
| `billing-service` | `SPRING_DATASOURCE_*` | `jdbc:postgresql://billing-service-db:5432/db` | Uses `BILLING_DB_PASSWORD` |
| `billing-service` | `SPRING_KAFKA_BOOTSTRAP_SERVERS` | `kafka:9092` | Used for `trace.events` hops |
| `analytics-service` | `SPRING_DATASOURCE_*` | `jdbc:postgresql://analytics-service-db:5432/db` | Uses `ANALYTICS_DB_PASSWORD` |
| `analytics-service` | `SPRING_KAFKA_BOOTSTRAP_SERVERS` | `kafka:9092` | `patient`, `patient.DLT`, `ai.requests`, `ai.requests.DLT`, `trace.events` |
| `analytics-service` | `OLLAMA_BASE_URL` | `http://ollama:11434` | Private Ollama HTTP endpoint |
| `analytics-service` | `OLLAMA_MODEL` | `llama3.2:3b` | Model sent to `/api/chat` |
| `analytics-service` | `OLLAMA_NUM_THREAD` | `2` | Passed in Ollama `options.num_thread` |
| `analytics-service` | `OLLAMA_TIMEOUT_MS` | `120000` | HTTP read timeout; sweeper adds `60000 ms` buffer |
| `analytics-service` | `AI_QUEUED_EXPIRY_MS` | `600000` | 10-minute expiry for stale `QUEUED` jobs |
| `analytics-service` | `AI_SWEEPER_INTERVAL_MS` | `30000` | Fixed delay for `SummaryJobSweeper` |
| `analytics-service` | `AI_OUTBOX_INTERVAL_MS` | `1000` | Fixed delay for `SummaryOutboxPublisher` |
| `analytics-service` | `AI_WORKER_ENABLED` | `true` | Disables outbox scheduler when `false` |

---

## LocalStack AWS CDK (Optional)

[infrastructure/src/main/java/com/pm/stack/LocalStack.java](../infrastructure/src/main/java/com/pm/stack/LocalStack.java) defines a **LocalStack-only** AWS CDK stack (VPC, 3 RDS PostgreSQL instances, MSK cluster, ECS Fargate, ALB for `api-gateway`, and Secrets Manager).

```bash
cd infrastructure
cdk synth
./localstack-deploy.sh
```

`localstack-deploy.sh` runs `cloudformation deploy --no-fail-on-empty-changeset`. The template uses LocalStack-specific values (`host.docker.internal`, `localhost.localstack.cloud`, hyphenated RDS DB names, 1 MSK broker across 2 AZs) and has not been updated for `analytics-service-db`, `ollama`, or `frontend`.

---

## Additional Project Docs

- [Build outline](ideas/local-ai-patient-xray.md)
- [Phase 0 benchmark spec](specs/phase-0-benchmark-spec.md)
- [Phase 0 & prompt update results](phases/phase-0-results.md)
- [AI Phase 1 spec](specs/ai-phase-1-async-summary-spec.md)
- [Complaint evaluation rules](../eval/COMPLAINT_EVAL_RULES.md)

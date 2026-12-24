# Patient Management Services

Java 21 Spring Boot microservices backend for managing patient records, authentication, billing account creation (gRPC), and patient lifecycle events (Kafka + Protobuf).

## Architecture

```text
Client -> api-gateway (:4004)
            ├─ /auth/**         -> auth-service (:4005) -> Postgres (auth-service-db)
            ├─ /api/patients/** -> [JwtValidation -> GET /validate -> X-User-Email / X-User-Role]
            │                   -> patient-service (:4000, internal) -> Postgres (patient-service-db)
            │                        ├─ gRPC  -> billing-service (:9001, internal)
            │                        └─ Kafka topic "patient" -> analytics-service (:4002, internal)
            ├─ /api-docs/patients -> patient-service /v3/api-docs
            └─ /api-docs/auth     -> auth-service /v3/api-docs
```

Only `api-gateway` (`:4004`) is published on the host in Docker Compose so external callers cannot bypass JWT validation or spoof `X-User-Role` headers against `patient-service`.

## Services & Ports

| Service | Port | Protocol | Purpose |
|---|---:|---|---|
| `api-gateway` | `4004` | HTTP | Routes requests, validates JWT via `auth-service`, strips spoofed `X-User-*` headers, forwards verified claims |
| `auth-service` | `4005` | HTTP | `POST /login` (issues JWT), `GET /validate` (returns `X-User-Email` & `X-User-Role`) |
| `patient-service` | `4000` | HTTP | Patient CRUD (`GET /patients?page=0&size=20`, `POST`, `PUT /{id}`, `ADMIN`-only `DELETE /{id}`) |
| `billing-service` | `9001` | gRPC | `BillingService/CreateBillingAccount` *(stub — returns static `accountId` / `ACTIVE`)* |
| `analytics-service` | `4002` | HTTP + Kafka | Consumes Protobuf `PatientEvent` from topic `patient` *(stub — logs `patientId` & `eventType`)* |

## Quick Start (Local Docker Compose)

```bash
docker compose up --build
```

In the `dev` profile (enabled in `docker-compose.yml`), `auth-service` seeds one admin user from `auth-service/src/main/resources/data-dev.sql`:

- Email: `testuser@test.com`
- Password: `password123`
- Role: `ADMIN`

Non-`dev` profiles do **not** auto-seed default admin credentials.

## Environment Variables

| Service | Variable | Notes |
|---|---|---|
| `api-gateway` | `AUTH_SERVICE_URL` | e.g. `http://auth-service:4005` |
| `api-gateway` | `AUTH_SERVICE_TIMEOUT_MS` | Optional, default `3000` |
| `auth-service` | `JWT_SECRET` | Required Base64-encoded key (`>= 32` decoded bytes) |
| `auth-service` | `SPRING_DATASOURCE_URL`, `_USERNAME`, `_PASSWORD` | PostgreSQL connection |
| `auth-service` | `SPRING_PROFILES_ACTIVE` | Set `dev` to load `data-dev.sql` |
| `patient-service` | `SPRING_DATASOURCE_URL`, `_USERNAME`, `_PASSWORD` | PostgreSQL connection |
| `patient-service` | `SPRING_SQL_INIT_MODE` | `always` to apply `patient-service/src/main/resources/data.sql` |
| `patient-service` | `BILLING_SERVICE_ADDRESS`, `BILLING_SERVICE_GRPC_PORT` | e.g. `billing-service`, `9001` |
| `patient-service` | `BILLING_SERVICE_GRPC_TIMEOUT_MS` | Optional, default `3000` |
| `patient-service` | `SPRING_KAFKA_BOOTSTRAP_SERVERS` | e.g. `kafka:9092` (producer serializers are set in `application.properties`) |
| `analytics-service` | `SPRING_KAFKA_BOOTSTRAP_SERVERS` | e.g. `kafka:9092` (consumer deserializers are set in `application.properties`) |

## Running Unit Tests

Each service is an independent Maven project with an executable wrapper:

```bash
./api-gateway/mvnw -f api-gateway/pom.xml test
./auth-service/mvnw -f auth-service/pom.xml test
./patient-service/mvnw -f patient-service/pom.xml test
./billing-service/mvnw -f billing-service/pom.xml test
./analytics-service/mvnw -f analytics-service/pom.xml test
```

With the Compose stack running on `http://localhost:4004`:

```bash
mvn -f integration-tests/pom.xml test
```

## Infrastructure (LocalStack CDK)

`infrastructure/src/main/java/com/pm/stack/LocalStack.java` synthesizes a **LocalStack-only** AWS CDK template (`VPC`, two RDS Postgres instances, MSK cluster, ECS Fargate services, ALB, and Secrets Manager `AuthJwtSecret`).

```bash
./infrastructure/localstack-deploy.sh
```

## Known Limitations

- `billing-service` and `analytics-service` are currently stubs (no billing DB persistence, no `event_type` routing or dead-letter topic).
- `patient-service`'s `createPatient` persists to Postgres before calling billing gRPC (no transactional outbox or compensating rollback yet).
- `LocalStack.java` targets LocalStack specifically (uses `host.docker.internal`, `localhost.localstack.cloud`, hyphenated RDS DB names, and a 1-broker MSK cluster across 2 AZs).
- An older hardcoded `JWT_SECRET` remains in the pre-fix git history (`096e6e4`) — always generate and inject a fresh secret outside local development.

# Implementation Plan: Fix Patient Management Services

## Overview
Bring `Patient-management-services` from an unbuildable prototype with security gaps, broken HTTP error handling, and missing tests to a clean, buildable, tested, and locally runnable microservices stack across `api-gateway`, `auth-service`, `patient-service`, `billing-service`, `analytics-service`, `infrastructure`, and `integration-tests`.

## Assumptions & Open Questions (Confirm Before Execution)
1. **Target deployment:** Is `infrastructure/` meant to stay **LocalStack-only** (dev simulation) or deploy to **real AWS** (requires renaming hyphenated RDS DB names, Cloud Map DNS, MSK broker count >= AZ count, and real Secrets Manager ARNs)?
2. **Stub services:** Should `billing-service` and `analytics-service` stay clearly documented stubs (Phases 1-5 only), or should we implement persistence and event-type handling (Phase 6)?
3. **Pagination contract (Task 11):** Should `GET /patients` stay a top-level JSON array with optional `page`/`size` query params, or return a Spring `Page` object `{ content, totalElements, ... }` (breaking change for current array clients)?
4. **Authz model (Task 14):** Should `api-gateway` return/forward identity headers (`X-User-Email`, `X-User-Role`) from `/validate` with internal-only network access to downstream services, or should `patient-service` validate JWTs itself?
5. **Local workflow (Task 20):** Do you want a `docker-compose.yml` committed (removing `/docker-compose.yml` from `.gitignore`) so all 5 services + Postgres + Kafka boot with one command?
6. **Git branch cleanup (Task 23):** Should `origin/side` (which contains `.idea/` metadata, cookies/logs, and `kafkaPrdoucer.java`) be deleted or left untouched?

## Architecture Decisions
- **Smallest safe fixes first:** Follow dependency order — compile/startup -> HTTP & auth correctness + unit tests -> data integrity & resilience -> security -> build/infra/docs -> optional feature completion.
- **No unnecessary multi-module overhaul up front:** Keep the 5 independent Maven projects through Phases 1-5 to limit blast radius. A root parent POM or shared `proto` module is deferred to optional Phase 6.
- **Tests alongside every behavioral fix:** Add focused MockMvc / WebFlux / unit tests inside each phase rather than postponing testing to the end.
- **Fail fast on missing secrets:** Do not add hardcoded default secrets to `application.properties` or `application.yml`; document required env vars (and put dev-only values in `docker-compose.yml` / `.env.example`).
- **Keep `PatientResponseDTO` contract stable** until Task 11's pagination format is explicitly confirmed.

## Task List

### Phase 1: Unblock Compilation & Startup
- [x] Task 1: Restore deleted `patient-service` DTOs & validation group from `096e6e4`
- [x] Task 2: Configure `server.port=4002` in `analytics-service`
- [x] Task 3: Fix malformed `http:/` URI in `api-gateway` `application-prod.yml`

### Checkpoint 1: Build & Startup Unblocked
- [x] All 5 services pass `mvn test-compile` (plus `integration-tests` and `infrastructure`, exit 0)
- [x] No missing-class or malformed-URI startup errors remain

### Phase 2: Request Handling, Auth & Validation Correctness
- [x] Task 4: Fix `api-gateway` JWT filter error handling (401/503 + timeout) & delete dead `JwtValidationException`
- [x] Task 5: Fix `AuthController` (`@Valid` on `/login`, `required = false` header on `/validate`) with MockMvc tests
- [x] Task 6: Validate date formats and string lengths on `PatientRequestDTO` / `GlobalExceptionHandler` with tests
- [x] Task 7: Fix `patient-service` HTTP status codes (`201`, `404`, `409`) and missing-ID delete check with tests

### Checkpoint 2: HTTP & Auth Contracts Verified
- [x] Unit/slice tests pass in `api-gateway` (5/5), `auth-service` (7/7), and `patient-service` (12/12)
- [x] Invalid JWT -> `401`, missing header -> `401`, invalid login -> `400`, bad date -> `400`, missing patient -> `404`

### Phase 3: Data Integrity, Resilience & Real Tests
- [x] Task 8: Catch `DataIntegrityViolationException` (`409`), fix duplicate-email message typo, and harden `patient-service/data.sql`
- [x] Task 9: Add gRPC deadline, `@PreDestroy` channel shutdown, and remove silent error gaps in `BillingServiceGrpcClient`
- [x] Task 10: Add async send callback and message key in `KafkaProducer.sendEvent`
- [x] Task 11: Add pagination to `GET /patients` and fix `PatientIntegrationTest` false-positive assertion
- [x] Task 12: Add targeted unit tests for `PatientService` and `analytics-service` `KafkaConsumer`

### Checkpoint 3: Reliability & Test Signal Verified
- [x] All unit/slice tests pass across changed services (44/44 total: gateway 5, auth 7, patient 29, analytics 3)
- [x] Integration tests compile and validate actual JSON array response shape (`$` non-empty, `[0].id` non-null)

### Phase 4: Security Hardening
- [x] Task 13: Remove hardcoded `JWT_SECRET`, move ECS DB passwords to `secrets`, and gate seeded `ADMIN` user to dev profile
- [x] Task 14: Forward verified identity/role claims from `/validate` through `api-gateway` and lock down downstream access rules
- [x] Task 15: Scrub patient PII (`name`, `email`) from info/error logs across `patient-service`, `analytics-service`, and `billing-service`

### Checkpoint 4: Security Baseline Cleared
- [x] No hardcoded secrets in working tree or compiled classes (old secret flagged as compromised in git history — rotate before any real deploy)
- [x] Security tests green across all 5 services (48/48 total) + `infrastructure` compiled

### Phase 5: Build Hygiene, Infrastructure & Local Dev Experience
- [x] Task 16: Clean up POMs (duplicate/unused/mis-scoped deps, Spring Boot `3.4.1`, unused gRPC server/codegen)
- [x] Task 17: Remove dead `patient-service/.mvn/proto/`, unused imports in `PatientServiceApplication`, and `chmod +x */mvnw`
- [x] Task 18: Update all 5 Dockerfiles to non-root `eclipse-temurin:21-jre` runner images with cached layering
- [x] Task 19: Fix `infrastructure/localstack-deploy.sh` (missing stack, async delete race, `+x`) and `LocalStack.java` issues
- [x] Task 20: Add `docker-compose.yml` for local dev and rewrite `README.md` with accurate ports/configs

### Checkpoint 5: Clean Stack & Documentation
- [x] Full Maven build & tests pass for all 5 services (49/49) + `infrastructure` compile + `docker compose config`
- [ ] Live Docker image build & Compose boot (deferred until Docker daemon pull/run is executed by user)
- [x] README matches actual ports, env vars, and Compose workflow

### Phase 6: Optional — Stub Completion & Repo Cleanup
- [x] Task 21: Persist billing accounts in `billing-service` and store `billingAccountId` on `Patient`
- [x] Task 22: Handle `event_type` + dead-letter topic in `analytics-service` and emit update/delete events
- [x] Task 23: Align `.proto` definitions and fix `.http` hosts (`origin/side` left untouched pending explicit confirmation)

### Checkpoint 6: Complete End-to-End Flow
- [x] All unit/slice/context tests pass across all 5 services (52/52 total) + `infrastructure` + `integration-tests` compile
- [ ] Live `docker compose up --build` + `mvn -f integration-tests/pom.xml test` (Docker daemon is not running on this host)
- [ ] Human review before merging `fix/audit-phases` into `main`

## Risks and Mitigations
| Risk | Impact | Mitigation |
|------|--------|------------|
| Sandbox has no network / cached Maven deps during execution | High | Run `mvn` with network only when approved by user, or verify locally on host with `~/.m2` populated |
| Changing `GET /patients` pagination breaks existing callers | Medium | Confirm JSON array vs `Page` contract (Open Question 3) before Task 11 |
| Changing `LocalStack.java` breaks existing LocalStack tests | Medium | Confirm LocalStack-only vs real AWS target (Open Question 1) before Task 19 |
| `data.sql` + Hibernate schema ordering issues | Low | Test startup against both empty DB and pre-seeded DB when Docker/Postgres is available |
| `protoc` `3.25.5` vs `protobuf-java` `4.29.1` runtime mismatch | Medium | Verify generated stubs compile and serialize/deserialize cleanly in Task 12 & Task 16 |
| Distributed partial failure between Postgres, gRPC, and Kafka | Medium | Document as known limitation unless transactional outbox is requested; log/surface errors clearly |

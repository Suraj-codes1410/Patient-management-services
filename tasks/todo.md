# Task List: Fix Patient Management Services

> Plan document: `tasks/plan.md`
> Standing bar: `Correctness`, `Quality`, `Integration`, `Documentation`, and `Ship-readiness` from Definition of Done apply to every task.

---

## Phase 1: Unblock Compilation & Startup

### Task 1: Restore deleted `patient-service` DTOs & validation group
**Description:** Restore `PatientRequestDTO.java`, `PatientResponseDTO.java`, and `CreatePatientValidationGroup.java` deleted in commit `238aec7` from commit `096e6e4` so `patient-service` compiles again.

**Acceptance criteria:**
- [x] All three files exist under `patient-service/src/main/java/com/pm/patientservice/dto/` matching `096e6e4`
- [x] `PatientController`, `PatientMapper`, and `PatientService` resolve all imports with zero compiler errors

**Verification:**
- [x] Build succeeds: `mvn -f patient-service/pom.xml test-compile -q` (exit 0)
- [x] Diff check: `git status` shows only the 3 restored files (plus untracked `tasks/`)

**Dependencies:** None

**Files likely touched:**
- `patient-service/src/main/java/com/pm/patientservice/dto/PatientRequestDTO.java`
- `patient-service/src/main/java/com/pm/patientservice/dto/PatientResponseDTO.java`
- `patient-service/src/main/java/com/pm/patientservice/dto/validators/CreatePatientValidationGroup.java`

**Estimated scope:** Small (3 files)

---

### Task 2: Configure `server.port=4002` in `analytics-service`
**Description:** Set `server.port=4002` so `analytics-service` listens on the port declared in its `Dockerfile` and `LocalStack.java` instead of Spring Boot's default `8080`.

**Acceptance criteria:**
- [x] `analytics-service/src/main/resources/application.properties` defines `server.port=4002`
- [x] Matches `Dockerfile` `EXPOSE 4002` and `LocalStack.java` port mapping `4002`

**Verification:**
- [x] Config verified in file and module compiled (`mvn -f analytics-service/pom.xml test-compile -q`, exit 0); runtime boot check deferred to Phase 5 Compose run

**Dependencies:** None

**Files likely touched:**
- `analytics-service/src/main/resources/application.properties`

**Estimated scope:** XS (1 file)

---

### Task 3: Fix malformed URI scheme in `api-gateway` `application-prod.yml`
**Description:** Fix `http:/host.docker.internal:4005` on the `api-docs-auth-route` route so `/api-docs/auth` resolves cleanly under the `prod` profile.

**Acceptance criteria:**
- [x] `api-docs-auth-route` URI uses `http://host.docker.internal:4005`
- [x] All route URIs in `application.yml` and `application-prod.yml` parse as valid HTTP URIs

**Verification:**
- [x] Build succeeds: `mvn -f api-gateway/pom.xml test-compile -q` (exit 0)
- [x] Manual check: `grep -rnE "http:/[^/]" api-gateway/src/main/resources/` returned no matches

**Dependencies:** None

**Files likely touched:**
- `api-gateway/src/main/resources/application-prod.yml`

**Estimated scope:** XS (1 file)

---

### Checkpoint 1: Build & Startup Unblocked
- [x] `mvn test-compile` passes for all 5 services (`api-gateway`, `auth-service`, `patient-service`, `billing-service`, `analytics-service`) plus `integration-tests` and `infrastructure`
- [ ] Human review before starting Phase 2

---

## Phase 2: Request Handling, Auth & Validation Correctness

### Task 4: Fix `api-gateway` JWT validation error handling & remove dead advice
**Description:** Handle `WebClientResponseException.Unauthorized`, auth-service outages, and timeouts inside `JwtValidationGatewayFilterFactory` using reactive `onErrorResume` instead of `@RestControllerAdvice` (which never catches GatewayFilter exceptions). Remove dead `JwtValidationException`. Add tests proving `401` and `503` propagation.

**Acceptance criteria:**
- [x] `401` from `auth-service` returns `401 Unauthorized` to the client (not `500`)
- [x] Auth-service timeout or connection failure returns `503 Service Unavailable`
- [x] `JwtValidationException.java` is deleted

**Verification:**
- [x] RED run reproduced `WebClientResponseException$Unauthorized` and `WebClientRequestException` escaping (2/4 failed)
- [x] Tests pass: `mvn -f api-gateway/pom.xml test -o` (5/5 passed, exit 0; commit `a071d5f`)

**Dependencies:** Task 3

**Files likely touched:**
- `api-gateway/src/main/java/com/pm/apigateway/filter/JwtValidationGatewayFilterFactory.java`
- `api-gateway/src/main/java/com/pm/apigateway/exception/JwtValidationException.java` (delete)
- `api-gateway/src/test/java/com/pm/apigateway/filter/JwtValidationGatewayFilterFactoryTest.java` (new)

**Estimated scope:** Medium (3 files)

---

### Task 5: Fix `AuthController` input validation and missing-header handling
**Description:** Add `@Valid` to `AuthController.login` so Bean Validation constraints on `LoginRequestDTO` execute, and mark `Authorization` header as `required = false` on `/validate` so missing headers return `401` instead of `400`. Add slice tests covering invalid login bodies and missing/malformed headers. (Also clean duplicate annotations on `LoginRequestDTO` only if touching it; otherwise keep scope tight.)

**Acceptance criteria:**
- [x] `POST /login` with null/blank email or short/null password returns `400 Bad Request` (not `500` or `401`)
- [x] `GET /validate` with missing or non-`Bearer ` `Authorization` header returns `401 Unauthorized`
- [x] `GET /validate` with valid Bearer token returns `200 OK`

**Verification:**
- [x] RED run reproduced 4/7 failures (login validation returned `401`, missing header returned `400`)
- [x] Tests pass: `mvn -f auth-service/pom.xml test -o` (7/7 passed, exit 0; commit `43e0159`)

**Dependencies:** None

**Files likely touched:**
- `auth-service/src/main/java/com/pm/authservice/controller/AuthController.java`
- `auth-service/src/test/java/com/pm/authservice/controller/AuthControllerTest.java` (new)

**Estimated scope:** Small (2 files)

---

### Task 6: Validate date format and field lengths in `patient-service`
**Description:** Reject malformed `dateOfBirth` / `registeredDate` strings and oversized `address` / `email` values with `400 Bad Request` instead of `500`. Use ISO-date parsing validation (or `LocalDate` / `@Pattern` + `DateTimeParseException` handler in `GlobalExceptionHandler`) and add `@Size(max = 255)` matching DB columns.

**Acceptance criteria:**
- [x] Invalid date string (e.g. `"15-06-1985"` or `"not-a-date"`) returns `400 Bad Request` with a clear field/error message
- [x] `address` or `email` longer than 255 chars returns `400 Bad Request`
- [x] Valid ISO dates (`"1995-09-09"`) continue to work on create and update

**Verification:**
- [x] RED run reproduced 200 on invalid dates/long address and unhandled `DateTimeParseException` on `2024-02-30`
- [x] Tests pass: `mvn -f patient-service/pom.xml test -o` (12/12 passed, exit 0)

**Dependencies:** Task 1

**Files likely touched:**
- `patient-service/src/main/java/com/pm/patientservice/dto/PatientRequestDTO.java`
- `patient-service/src/main/java/com/pm/patientservice/exception/GlobalExceptionHandler.java`
- `patient-service/src/test/java/com/pm/patientservice/controller/PatientControllerTest.java` (new)

**Estimated scope:** Medium (3 files)

---

### Task 7: Fix REST status codes and missing-ID delete in `patient-service`
**Description:** Update `PatientController` and `GlobalExceptionHandler` so `createPatient` returns `201 Created`, `PatientNotFoundException` returns `404 Not Found`, `EmailAlreadyExistsException` returns `409 Conflict`, and `deletePatient` checks existence before deleting (throwing `PatientNotFoundException` for unknown IDs).

**Acceptance criteria:**
- [x] `POST /patients` returns `201 Created`
- [x] Unknown ID on `PUT /patients/{id}` and `DELETE /patients/{id}` returns `404 Not Found`
- [x] Duplicate email returns `409 Conflict`

**Verification:**
- [x] RED run reproduced `200` on create, `400` on duplicate email/missing ID, and silent delete
- [x] Tests pass: `mvn -f patient-service/pom.xml test -o` (12/12 passed, exit 0)

**Dependencies:** Task 6

**Files likely touched:**
- `patient-service/src/main/java/com/pm/patientservice/controller/PatientController.java`
- `patient-service/src/main/java/com/pm/patientservice/service/PatientService.java`
- `patient-service/src/main/java/com/pm/patientservice/exception/GlobalExceptionHandler.java`
- `patient-service/src/test/java/com/pm/patientservice/controller/PatientControllerTest.java`

**Estimated scope:** Medium (4 files)

---

### Checkpoint 2: HTTP & Auth Contracts Verified
- [x] All tests pass in `api-gateway` (5/5), `auth-service` (7/7), and `patient-service` (12/12)
- [x] Zero 500 responses on invalid tokens, missing headers, malformed dates, or unknown IDs
- [ ] Review with human before proceeding to Phase 3

---

## Phase 3: Data Integrity, Resilience & Real Tests

### Task 8: Handle concurrent duplicate-email races and harden `patient-service/data.sql`
**Description:** Handle `DataIntegrityViolationException` in `GlobalExceptionHandler` as `409 Conflict` so concurrent inserts/updates don't crash with `500`, fix the missing space in `"already exists" + email`, and update `patient-service/src/main/resources/data.sql` to check `OR email = ...` in every `WHERE NOT EXISTS`.

**Acceptance criteria:**
- [x] Unique-constraint violation during save maps to `409 Conflict`
- [x] Exception message contains a space before the email address
- [x] Re-running `data.sql` against a DB containing a seeded email under a different UUID succeeds without error

**Verification:**
- [x] RED run reproduced unhandled `DataIntegrityViolationException` (`500`); GREEN run passed (`PatientControllerTest` 13/13)
- [x] Manual check: `grep -c "OR email =" patient-service/src/main/resources/data.sql` returned `15` (commit `8e396d2`)

**Dependencies:** Task 7

**Files likely touched:**
- `patient-service/src/main/java/com/pm/patientservice/exception/GlobalExceptionHandler.java`
- `patient-service/src/main/java/com/pm/patientservice/service/PatientService.java`
- `patient-service/src/main/resources/data.sql`

**Estimated scope:** Small (3 files)

---

### Task 9: Add gRPC deadline and clean channel shutdown in `BillingServiceGrpcClient`
**Description:** Store the `ManagedChannel`, shut it down cleanly on `@PreDestroy`, and configure a configurable deadline (e.g. `.withDeadlineAfter(3, TimeUnit.SECONDS)`) on `blockingStub` calls so a hung `billing-service` cannot stall request threads indefinitely.

**Acceptance criteria:**
- [x] `BillingServiceGrpcClient` applies a deadline to `createBillingAccount`
- [x] `ManagedChannel` shuts down cleanly on application context close (`@PreDestroy`)

**Verification:**
- [x] Tests pass: `BillingServiceGrpcClientTest` 3/3 (real Netty stub gRPC server: happy path, `DEADLINE_EXCEEDED`, `UNAVAILABLE` after shutdown; commit `7774952`)

**Dependencies:** Task 1

**Files likely touched:**
- `patient-service/src/main/java/com/pm/patientservice/grpc/BillingServiceGrpcClient.java`
- `patient-service/src/test/java/com/pm/patientservice/grpc/BillingServiceGrpcClientTest.java` (new)

**Estimated scope:** Small (2 files)

---

### Task 10: Make Kafka publish failures visible and key messages by patient ID
**Description:** Pass `patient.getId().toString()` as the Kafka record key and attach `.whenComplete((result, ex) -> ...)` to `kafkaTemplate.send(...)` in `KafkaProducer.sendEvent`, logging the actual exception `ex` on async broker failure (and fixing the broken `{}` placeholder in the `catch` block).

**Acceptance criteria:**
- [x] Messages use `patientId` as the Kafka key
- [x] Async broker send failures are logged with exception details instead of silently dropped
- [x] Unit test verifies both key and failure-logging path

**Verification:**
- [x] RED run reproduced missing key + dropped exception details (3/3 failed); GREEN run passed `KafkaProducerTest` 3/3 (commit `6fbb460`)

**Dependencies:** Task 1

**Files likely touched:**
- `patient-service/src/main/java/com/pm/patientservice/kafka/KafkaProducer.java`
- `patient-service/src/test/java/com/pm/patientservice/kafka/KafkaProducerTest.java` (new)

**Estimated scope:** Small (2 files)

---

### Task 11: Add pagination to `GET /patients` and fix `PatientIntegrationTest`
**Description:** Add pagination (`Pageable`) to `PatientService.getPatients()` and `PatientController.getPatients()` using the response shape confirmed in Open Question 3, and fix `PatientIntegrationTest.java` line 41 (which currently passes falsely on a JSON array due to Groovy GPath `.body("patients", notNullValue())`).

**Acceptance criteria:**
- [x] `GET /patients` accepts `page` and `size` parameters with bounded default size (max 100), keeping JSON array contract (Option A)
- [x] `PatientIntegrationTest` asserts actual array/page fields and fails if the payload is empty or wrong-shaped

**Verification:**
- [x] Unit/MockMvc tests pass: `PatientControllerTest` 13/13, `PatientServiceTest` clamping/sort check (commit `8e396d2`)
- [x] Integration test compiles: `mvn -f integration-tests/pom.xml test-compile -o` (exit 0)
- [ ] Live run: `mvn -f integration-tests/pom.xml test` (deferred until Docker Compose runs in Phase 5)

**Dependencies:** Task 7 (and confirmation of Open Question 3)

**Files likely touched:**
- `patient-service/src/main/java/com/pm/patientservice/service/PatientService.java`
- `patient-service/src/main/java/com/pm/patientservice/controller/PatientController.java`
- `patient-service/src/test/java/com/pm/patientservice/controller/PatientControllerTest.java`
- `integration-tests/src/test/java/PatientIntegrationTest.java`

**Estimated scope:** Medium (4 files)

---

### Task 12: Add targeted unit tests for `PatientService` and `KafkaConsumer`
**Description:** Add Mockito unit tests covering `PatientService` (`createPatient` happy path, duplicate email, gRPC error, `updatePatient` not found / email collision, `deletePatient` missing ID) and `analytics-service` `KafkaConsumer` (valid protobuf event and malformed bytes).

**Acceptance criteria:**
- [x] Tests cover core branches and error paths without requiring external Postgres/Kafka
- [x] Both services compile and pass `mvn test`

**Verification:**
- [x] Tests pass: `PatientServiceTest` 9/9 (`patient-service` 29/29 total) and `KafkaConsumerTest` 2/2 (`analytics-service` 3/3 total; commits `8e396d2`, `dca6b87`)

**Dependencies:** Tasks 8, 9, 10

**Files likely touched:**
- `patient-service/src/test/java/com/pm/patientservice/service/PatientServiceTest.java` (new)
- `analytics-service/src/test/java/com/pm/analyticsservice/kafka/KafkaConsumerTest.java` (new)

**Estimated scope:** Small (2 files)

---

### Checkpoint 3: Reliability & Test Signal Verified
- [x] All unit/slice tests pass across changed services (44/44 total across gateway, auth, patient, analytics)
- [x] Integration tests validate actual response shape (`$`, `[0].id`)
- [ ] Review with human before proceeding to Phase 4

---

## Phase 4: Security Hardening

### Task 13: Externalize hardcoded secrets and gate seeded `ADMIN` user
**Description:** Remove the hardcoded `JWT_SECRET` from `LocalStack.java`, switch RDS DB password injection from plaintext ECS `environment` variables to ECS `secrets`, and ensure `auth-service/src/main/resources/data.sql` only runs under a non-prod/dev profile (`application-dev.properties` or profile-gated init) instead of unconditionally in `LocalStack.java`.

**Acceptance criteria:**
- [x] No base64 JWT secret or plaintext password literals remain in `LocalStack.java`
- [x] DB password uses ECS `Secret.fromSecretsManager(...)`
- [x] Production profile does not auto-seed `testuser@test.com` / `password123`

**Verification:**
- [x] Build succeeds: `mvn -f infrastructure/pom.xml compile -o` and `mvn -f auth-service/pom.xml test -o` (7/7)
- [x] Grep check confirmed `Y2hhVEc3` is absent from working tree and `target/` (commit `4e55342`; old secret still in git history — rotate before deploying)

**Dependencies:** None (coordinate with Task 19 if editing `LocalStack.java`)

**Files likely touched:**
- `infrastructure/src/main/java/com/pm/stack/LocalStack.java`
- `auth-service/src/main/resources/data.sql` (or moved/gated via profile config)
- `auth-service/src/main/resources/application-dev.properties` (new)

**Estimated scope:** Medium (3 files)

---

### Task 14: Propagate identity/role claims and enforce auth boundaries
**Description:** Implement the authorization model confirmed in Open Question 4 (e.g., return claims from `/validate`, forward verified `X-User-Email` / `X-User-Role` headers from `api-gateway`, and restrict direct access / verify role on mutating patient endpoints).

**Acceptance criteria:**
- [x] Authenticated requests carry verified subject/role claims downstream
- [x] Unauthorized roles cannot perform restricted mutations (`DELETE /patients/{id}` requires `ADMIN`, else `403`)
- [x] Spoofed client-supplied `X-User-*` headers are stripped at the gateway

**Verification:**
- [x] Tests pass: `auth-service` (7/7), `api-gateway` (6/6), `patient-service` (31/31; commit `da875bb`)

**Dependencies:** Tasks 4, 5 (and confirmation of Open Question 4)

**Files likely touched:**
- `auth-service/src/main/java/com/pm/authservice/util/JwtUtil.java`
- `auth-service/src/main/java/com/pm/authservice/controller/AuthController.java`
- `api-gateway/src/main/java/com/pm/apigateway/filter/JwtValidationGatewayFilterFactory.java`
- `patient-service/src/main/java/com/pm/patientservice/controller/PatientController.java`

**Estimated scope:** Medium (4 files)

---

### Task 15: Scrub PII from service logs
**Description:** Remove raw patient `name` and `email` values from info/error logs in `KafkaProducer`, `KafkaConsumer`, and `BillingGrpcService`, logging non-PII identifiers (`patientId`, `eventType`, error class/message) instead.

**Acceptance criteria:**
- [x] No log statement outputs patient `name` or `email`
- [x] Log messages still include `patientId` (and `eventType` where available) for debugging

**Verification:**
- [x] Tests pass: `patient-service` (`KafkaProducerTest` 3/3), `analytics-service` (`KafkaConsumerTest` 2/2), `billing-service` (`BillingGrpcServiceTest` 1/1; commit `5458c80`)
- [x] Grep check on `*/src/main/` confirmed no `.getEmail()`, `.getName()`, or `billingRequest.toString()` log calls

**Dependencies:** Task 10

**Files likely touched:**
- `patient-service/src/main/java/com/pm/patientservice/kafka/KafkaProducer.java`
- `analytics-service/src/main/java/com/pm/analyticsservice/kafka/KafkaConsumer.java`
- `billing-service/src/main/java/com/pm/billingservice/grpc/BillingGrpcService.java`

**Estimated scope:** Small (3 files)

---

### Checkpoint 4: Security Baseline Cleared
- [x] No hardcoded secrets in working tree or compiled output
- [x] Authz boundaries and anti-spoofing verified by tests (48/48 passing)
- [x] PII scrubbed from logs
- [ ] Review with human before proceeding to Phase 5

---

## Phase 5: Build Hygiene, Infrastructure & Local Dev Experience

### Task 16: Clean up Maven POM dependencies and align versions
**Description:** Remove duplicate `spring-boot-starter-test` and redundant `spring-boot-starter` in `auth-service`, scope `h2` to `test` in `auth-service` and `patient-service`, remove unused `com.amazonaws:aws-java-sdk` from `infrastructure`, remove unused `spring-boot-starter-web` from `billing-service` (if no HTTP routes needed), remove unused `compile-custom` gRPC plugin execution from `analytics-service`, switch `patient-service` from `grpc-spring-boot-starter` (which accidentally starts a gRPC server on port `9090` with `grpc.reflection`) to `grpc-client-spring-boot-starter` (or disable server), and align Spring Boot to `3.4.1` and `springdoc` to `2.7.0`.

**Acceptance criteria:**
- [x] All 5 service POMs share aligned Spring Boot (`3.4.1`) and `springdoc` (`2.7.0`) versions
- [x] No duplicate, unused, or compile-scoped `h2` dependencies remain
- [x] `billing-service` only binds gRPC (`9001`, no Tomcat) and `patient-service` no longer opens gRPC port `9090`

**Verification:**
- [x] All builds/tests succeed: `api-gateway` (6/6), `auth-service` (7/7, zero POM warnings), `patient-service` (31/31, no port `9090`), `billing-service` (2/2, no Tomcat), `analytics-service` (3/3), `infrastructure` compile (exit 0; commit `b5228af`)

**Dependencies:** Tasks 1-15

**Files likely touched:**
- `auth-service/pom.xml`
- `patient-service/pom.xml`
- `billing-service/pom.xml`
- `analytics-service/pom.xml`
- `infrastructure/pom.xml`

**Estimated scope:** Medium (5 files)

---

### Task 17: Remove dead proto copy, unused imports, and restore `mvnw` `+x`
**Description:** Delete unused `patient-service/.mvn/proto/billing_service.proto`, remove unused imports from `PatientServiceApplication.java`, and add executable permission bits to all five `mvnw` scripts.

**Acceptance criteria:**
- [x] `patient-service/.mvn/proto/` no longer exists
- [x] `PatientServiceApplication.java` has no unused imports
- [x] `git ls-files -s */mvnw` shows mode `100755` for all 5 wrappers (plus `infrastructure/localstack-deploy.sh`)

**Verification:**
- [x] `patient-service` compiled cleanly (31/31 tests); `git ls-files -s` verified mode `100755` (commits `b5228af`, `df9a5c6`)

**Dependencies:** Task 1

**Files likely touched:**
- `patient-service/.mvn/proto/billing_service.proto` (delete)
- `patient-service/src/main/java/com/pm/patientservice/PatientServiceApplication.java`
- `*/mvnw` (chmod +x)

**Estimated scope:** Small (2 files + 5 script modes)

---

### Task 18: Harden all 5 Dockerfiles
**Description:** Switch runner stage from deprecated `openjdk:21-jdk` to `eclipse-temurin:21-jre`, create/run as a non-root user, and pass `-DskipTests` inside image build (tests run in CI/Maven step) for faster, cleaner images.

**Acceptance criteria:**
- [x] No Dockerfile references `openjdk:21-jdk`
- [x] Every container runs as a non-root user (`app`)
- [x] `EXPOSE` ports match service configs (`4004`, `4005`, `4000`, `9001`, `4002`)

**Verification:**
- [x] `grep -rn "openjdk" */Dockerfile` returned no matches (commit `7e85d97`); live `docker build` deferred to user machine with Docker Hub access

**Dependencies:** Task 16, Task 2

**Files likely touched:**
- `api-gateway/Dockerfile`
- `auth-service/Dockerfile`
- `patient-service/Dockerfile`
- `billing-service/Dockerfile`
- `analytics-service/Dockerfile`

**Estimated scope:** Medium (5 files)

---

### Task 19: Fix `localstack-deploy.sh` and `LocalStack.java`
**Description:** Make `localstack-deploy.sh` executable, avoid failing on missing stacks / async delete races (wait for delete or deploy in place), fix `kafa-cluster` typo, remove Kafka env vars from `auth-service`/`billing-service`, and apply LocalStack-only vs real-AWS fixes per Open Question 1 (RDS DB names without hyphens, Cloud Map DNS instead of `host.docker.internal`, MSK broker count >= AZ count).

**Acceptance criteria:**
- [x] `localstack-deploy.sh` is mode `100755` and deploys in place without racing `delete-stack`
- [x] `kafa-cluster` typo fixed and unused Kafka env vars removed from `auth-service`/`billing-service`
- [x] `LocalStack.java` compiles cleanly and documents LocalStack-only constraints

**Verification:**
- [x] Build succeeds: `mvn -f infrastructure/pom.xml compile -o` (exit 0; commit `58e8e6d`)
- [x] Manual check: `bash -n infrastructure/localstack-deploy.sh` passed

**Dependencies:** Task 13 (and confirmation of Open Question 1)

**Files likely touched:**
- `infrastructure/localstack-deploy.sh`
- `infrastructure/src/main/java/com/pm/stack/LocalStack.java`

**Estimated scope:** Small (2 files)

---

### Task 20: Add local `docker-compose.yml` and rewrite `README.md`
**Description:** Un-ignore `/docker-compose.yml` in `.gitignore`, add a clean local dev Compose file (Postgres DBs, Kafka, all 5 services with non-prod env vars), and replace `README.md` raw notes with accurate architecture, ports (`9001`, `4002`), Kafka producer config, and setup steps without `address=*:5005`.

**Acceptance criteria:**
- [x] `README.md` accurately matches actual service names, ports, env vars, and API endpoints
- [x] No remote unauthenticated JDWP `address=*:5005` snippet or wrong `9005` port remains
- [x] `docker-compose.yml` passes `docker compose config` validation

**Verification:**
- [x] `docker compose -f docker-compose.yml config --quiet` passed (exit 0; commit `b7fa629`)
- [x] Manual review confirmed all README ports/env keys match code (`patient-service:4000` kept internal)

**Dependencies:** Tasks 2, 3, 18 (and confirmation of Open Question 5)

**Files likely touched:**
- `.gitignore`
- `docker-compose.yml` (new)
- `README.md`

**Estimated scope:** Medium (3 files)

---

### Checkpoint 5: Clean Stack & Documentation
- [x] Full build & tests pass across all 5 services (49/49) + `infrastructure`
- [ ] Live `docker compose up --build` + `integration-tests` run on host with Docker daemon
- [x] Human review before deciding whether to run optional Phase 6

---

## Phase 6: Optional — Stub Completion & Repo Cleanup

> Start only after explicit confirmation from the user.

### Task 21 (optional): Persist billing accounts and link to `Patient`
**Description:** Replace the hardcoded `"12345"`/`"ACTIVE"` response in `BillingGrpcService` with real persisted records, and store the returned `billingAccountId` on `Patient`.

**Acceptance criteria:**
- [x] Creating two patients generates two distinct persisted billing account IDs (idempotent per `patientId`, rejects blank `patientId` with `INVALID_ARGUMENT`)
- [x] `Patient` and `PatientResponseDTO` store/expose `billingAccountId` (wired `billing-service-db` in Compose and `LocalStack.java`)

**Verification:**
- [x] Unit/context tests pass: `billing-service` 4/4 (`BillingGrpcServiceTest` 3/3 + `AppTests` 1/1), `patient-service` 31/31 (commit `cc57aaf`)

**Dependencies:** Phase 5

**Files likely touched:**
- `billing-service/src/main/java/com/pm/billingservice/grpc/BillingGrpcService.java`
- `billing-service/pom.xml` (if DB added)
- `patient-service/src/main/java/com/pm/patientservice/model/Patient.java`
- `patient-service/src/main/java/com/pm/patientservice/service/PatientService.java`

**Estimated scope:** Medium (4 files)

---

### Task 22 (optional): Complete `analytics-service` event handling & dead-letter queue
**Description:** Dispatch Kafka events by `event_type` in `KafkaConsumer`, route malformed events to a dead-letter topic (DLT) instead of silently dropping them, and publish `PATIENT_UPDATED` / `PATIENT_DELETED` events from `patient-service`.

**Acceptance criteria:**
- [x] Malformed protobuf payloads and unknown `event_type` values route to `patient.DLT` instead of disappearing
- [x] Create, update, and delete emit `PATIENT_CREATED`, `PATIENT_UPDATED`, `PATIENT_DELETED` handled in `analytics-service`

**Verification:**
- [x] Unit/context tests pass: `analytics-service` 4/4 (`KafkaConsumerTest` 3/3 + `AppTests` 1/1), `patient-service` 31/31 (commit `8f6dbfe`)

**Dependencies:** Phase 5

**Files likely touched:**
- `analytics-service/src/main/java/com/pm/analyticsservice/kafka/KafkaConsumer.java`
- `patient-service/src/main/java/com/pm/patientservice/kafka/KafkaProducer.java`
- `patient-service/src/main/java/com/pm/patientservice/service/PatientService.java`
- `analytics-service/src/test/java/com/pm/analyticsservice/kafka/KafkaConsumerTest.java`

**Estimated scope:** Medium (4 files)

---

### Task 23 (optional): Align `.proto` files, clean `.http` requests, and remove `origin/side`
**Description:** Align `java_outer_classname` between `billing-service` and `patient-service` `.proto` copies (or extract a shared Maven `proto` module), replace hardcoded ephemeral `lb-7e648e08...` hosts in `.http` files with `http-client.env.json` or `localhost:4004`, and delete/clean `origin/side` per Open Question 6.

**Acceptance criteria:**
- [x] Both `billing_service.proto` copies (and both `patient_event.proto` copies) are byte-identical
- [x] All `.http` files target `http://localhost:4004` via gateway with `Authorization: Bearer {{token}}`
- [ ] `origin/side` decision deferred (left untouched until explicitly confirmed)

**Verification:**
- [x] `diff -u` returned empty for both proto pairs; grep confirmed zero `lb-7e648e08` / `localhost:4000` refs in `api-requests/` (commit `02c95dc`)

**Dependencies:** Phase 5 (and confirmation of Open Question 6)

**Files likely touched:**
- `billing-service/src/main/proto/billing_service.proto`
- `api-requests/auth-service/login.http`
- `api-requests/patient-service/create-patient.http`
- `api-requests/patient-service/get-patients.http`
- `api-requests/patient-service/update-patient.http`

**Estimated scope:** Medium (5 files)

---

### Checkpoint 6: Complete End-to-End Flow
- [x] All 5 service test suites pass (52/52 total) + `infrastructure` compile + `docker compose config`
- [ ] Live Docker Compose boot + `mvn -f integration-tests/pom.xml test` (start Docker daemon first)
- [ ] Human review & merge decision (`fix/audit-phases` -> `main`; optional delete of `origin/side`)

# Build Outline: Local AI Patient Platform & Live Systems X-Ray

> **Status:** Refined Outline (updated for 2 OCPU / 12 GB budget, Phase 1 outbox/reset/purge safety, idempotency, and Phase 0 holdout rigor)  
> **Repo:** `Patient-management-services` (`fix/audit-phases`)  
> **Target Stack:** Java 21 / Spring Boot 3.4.1 · gRPC · Apache Kafka 3.9 (KRaft) · PostgreSQL 17 · Ollama · Next.js + TypeScript + Tailwind + shadcn/ui

---

## 1. Problem Statement

> *How might we give clinics plain-English clinical summaries and urgency triage **with zero calls to third-party LLM APIs**, while measuring real accuracy on negations/urgent cases and letting backend/SWE interviewers watch the live distributed system (`gateway → auth → patient → Kafka → Ollama → gRPC billing → DLT`) on a constrained 2-OCPU / 12-GB VM?*

### Privacy Boundary (Strictly Accurate)
- Notes travel over **HTTPS** from the Next.js frontend (Vercel) to our backend VM (Caddy reverse proxy).
- Inside the backend, inference runs in a private **`ollama`** container with **no third-party LLM API calls**.
- Demo data is **strictly synthetic** (no real PHI), with a 24-hour purge across databases (`summary_jobs`, `outbox_events`, `trace_events`, `dlt_records`) **and** Kafka topics (`retention.ms=86400000` + `segment.ms=3600000`).

---

## 2. Service Ownership, Routes & Data Stores

```text
Next.js (Vercel)  ──[HTTPS + fetch() stream w/ Authorization: Bearer]──►  Caddy  ──►  api-gateway (:4004)
                                                                                          │
  ┌───────────────────────────────────────────────────────────────────────────────────────┘
  ├── /auth/**          ──► auth-service (:4005)       ──► auth-service-db
  ├── /api/patients/**  ──► patient-service (:4000)    ──► patient-service-db (Patient + OutboxEvent [Phase 3])
  │                              │
  │                              ├── Outbox billing dispatch (idempotent gRPC [Phase 3]) ──► billing-service (:9001) ──► billing-service-db
  │                              └── Kafka topic "patient" (24h retention, 1h segment) ──► analytics-service (:4002)
  │
  ├── /api/summaries/** ──┐
  ├── /api/traces/**    ──┼──► analytics-service (:4002) ──► analytics-service-db (SummaryJob, OutboxEvent, TraceEvent, DltRecord)
  └── /api/dlt/**       ──┘       │
                                  ├── Kafka topic "ai.requests" (max.poll.records=1, 24h retention, 1h segment)
                                  ├── Kafka topic "trace.events" (metadata hops only — NEVER note text)
                                  ├── Internal HTTP (timeout calibrated on actual ARM VM) ──► ollama (:11434, private)
                                  └── Failures: patient.DLT (patient lifecycle) | ai.requests.DLT (AI jobs)
```

### Clear Ownership Table
| Service | Port | Owns Database / Tables | Owns Routes & Topics |
|---|---:|---|---|
| `api-gateway` | `4004` | — | Only public port; JWT check, `X-User-*` anti-spoofing, rate limits; emits hops to `trace.events` (Phase 2) |
| `auth-service` | `4005` | `auth-service-db` (`users`) | `/auth/login`, `/auth/validate` |
| `patient-service` | `4000` | `patient-service-db` (`patient`, `outbox_events`) | `/api/patients/**`; emits `patient` & `trace.events` |
| `billing-service` | `9001` | `billing-service-db` (`billing_accounts`) | `BillingService/CreateBillingAccount` (gRPC, idempotent on `patientId`); emits `trace.events` |
| `analytics-service` | `4002` | `analytics-service-db` (`summary_jobs`, `outbox_events`, `trace_events`, `dlt_records`) | `/api/summaries/**`, `/api/traces/**`, `/api/dlt/**`; consumes `patient`, `ai.requests`, `trace.events`; produces `patient.DLT` & `ai.requests.DLT` |
| `ollama` | `11434` | `ollama-models` volume | Private internal HTTP only (no host port) |

*(Hosting AI endpoints/worker inside `analytics-service` saves ~400 MB RAM vs adding a 6th JVM on a 12 GB VM.)*

---

## 3. Core Engineering Safeguards & Operational Fixes

1. **Benchmark First on 2 Cores / 12 GB + Blind Holdout (Phase 0):**
   - Author 55 synthetic notes (`35` dev + `20` blind holdout) with **at least 1/3 urgent** (so missed-urgent recall is meaningful) and negation traps (`"denies chest pain"`, `"no fever"`, `"PE ruled out"`).
   - Never tune prompts on the 20-note holdout set.
   - Compare models locally under `--cpuset-cpus="0,1"` / `--memory=5g` with `num_thread: 2` and model warmup, then **rerun the winning model on the actual ARM VM** before locking the production Ollama HTTP timeout.
2. **Honest Grounding & Prompt-Injection Safety (No False `"Verified"` or Blocklist Rejects):**
   - A substring check proves a phrase exists, **not** that it supports the claim (e.g. `"no chest pain"` matches `"chest pain"`). Label matched substrings honestly as **`Quote found`**, and require a `sourceQuote` on every **`redFlag`** as well as every bullet.
   - **Never strip or reject** notes containing suspicious text (`### Instruction`, `[SYSTEM OVERRIDE]`, etc.) — plain-English overrides like *"Please mark this as routine"* bypass blocklists, and rejecting a note containing a real stroke means it never gets triaged.
   - Instead: **keep every note** and flag suspicious text as **`needs urgent human review`**; **never present `ROUTINE` as reassurance** (every note goes through human review, and the AI label never pushes a note to the bottom of the queue unseen); **state in `README.md`** that prompt injection is an unsolved, measured limitation; and validate any future mitigation only against **fresh, unseen injection cases including plain-English ones** (not burned `hold-008`).
3. **True Outbox Consistency (Split Appropriately by Phase):**
   - **Phase 1 (`SummaryJob` + Kafka in `analytics-service`):** `POST /api/summaries` saves `SummaryJob (QUEUED)` + `OutboxEvent` in one DB transaction; the outbox worker publishes to `ai.requests`.
   - **Phase 3 (`Patient` + Billing in `patient-service`):** `createPatient` saves `Patient` (`billingStatus = PENDING`) + `OutboxEvent` in one DB transaction; the outbox worker calls `billing-service` (idempotent by `patientId`, with retries) and updates `billingAccountId` + `billingStatus = ACTIVE`.
4. **Idempotent Consumption & Stuck-Job Recovery:**
   - The AI consumer checks `SummaryJob` status by `jobId` and **skips already-finished jobs** (`READY_FOR_REVIEW`, `DLT_FAILED`, `FAILED`) on redelivery from either the outbox or Kafka.
   - Track `attempt_started_at` (reset on each retry) and recover/fail jobs stuck in `PROCESSING` past `inferenceTimeout + 60s` buffer (or `2 × inferenceTimeout + 60s` from initial start) so a valid retry is never killed mid-flight while crashed workers still free queue capacity.
5. **Kafka Long-Inference Stability & Metadata-Only Tracing:**
   - Set `max.poll.records=1`, `concurrency=1`, and `max.poll.interval.ms=600000` (10 min) on `ai.requests` so long CPU inference never triggers rebalance loops.
   - Phase 2 adds **`trace.events`**: `api-gateway`, `patient-service`, `billing-service`, and `analytics-service` publish lightweight metadata hops (`requestId`, `jobId`, `service`, `hop`, `status`, `durationMs` — **never note text**) consumed and persisted by `analytics-service`.
6. **Tight Queue Cap & Rate Limiting:**
   - Cap total pending (`QUEUED` + `PROCESSING`) depth at **3 jobs** initially (`429` / `503` with `Retry-After` when full; adjust after Phase 0 benchmark) + per-IP rate limit (e.g., `2 req/min`) + `<= 2,000` chars per note.
7. **Authenticated SSE Streaming:**
   - Browser `EventSource` cannot send `Authorization` headers (and JWTs in query strings leak in logs). Next.js reads SSE streams using **`fetch()` + `ReadableStream`** with standard `Authorization: Bearer <jwt>`.
8. **Day-1 Public Demo Safety & Full 24h Purge (Both in Phase 1!):**
   - Scheduled periodic reset restores baseline synthetic data and limits what the public demo `ADMIN` login can destroy or replay.
   - Set `retention.ms=86400000` (24h) **and `segment.ms=3600000` (1h)** on all Kafka topics (`patient`, `patient.DLT`, `ai.requests`, `ai.requests.DLT`, `trace.events`) so old segments actually roll and expire within ~25h.
   - Scheduled 24h DB purge deletes `summary_jobs`, **`outbox_events`** (which hold note payloads), `trace_events`, and `dlt_records`.

---

## 4. Re-Ordered Phased Roadmap (Ship Live Early)

| Phase | Goal | Key Deliverables |
|---|---|---|
| **Phase 0** *(First!)* | **Spec, Eval Set & 2-Core Benchmark** | Phase 0 spec (JSON format, cross-field rules, metrics, pass thresholds); 55 synthetic notes (`35` dev + `20` blind holdout, `>= 1/3` urgent + negations); local 2-core (`--cpuset-cpus="0,1"`, `num_thread=2`) benchmark comparing models; rerun winner on actual ARM VM before fixing timeout |
| **Phase 1** *(Ship Live!)* | **Async AI Flow + Basic UI + Safety + Deploy** | `analytics-service-db` (`SummaryJob` + `OutboxEvent` + `DltRecord`); `ai.requests` (`max.poll.records=1`, queue cap `3`, idempotent `jobId` skip, stuck-`PROCESSING` recovery, 1 retry → `ai.requests.DLT`); `Quote found` check (bullets + `redFlags`); keep-and-flag suspicious text as `needs urgent human review` (never reject/reassure `ROUTINE`); `fetch()` SSE stream; **24h purge (`outbox_events`, `summary_jobs`, `dlt_records`, Kafka 24h retention + 1h `segment.ms`) + demo reset + `ADMIN` limits**; Next.js login/patient/AI UI + README injection limitation; deploy Compose + Caddy on 2-OCPU/12-GB VM + Vercel |
| **Phase 2** | **Live Systems X-Ray** | `trace.events` Kafka topic (metadata-only hops from gateway, patient, billing, analytics) → persisted to `trace_events` (included in 24h purge) + X-Ray timeline panel in Next.js |
| **Phase 3** | **Patient Outbox, DLT Replay & Chaos** | Transactional Outbox for `Patient` (`PENDING` → `ACTIVE` billing); `ADMIN` DLT inspector/replay (`/api/dlt`); controlled failure/DLT demo buttons |

---

## 5. Explicit "Not Doing" List
- **No generic "AI Doctor Chatbot"** — high hallucination risk, low systems value.
- **No real PHI / hospital claims** — strictly synthetic demo data.
- **No `pgvector` embeddings / duplicate merge in v1** — deferred to v2.
- **No scheduling, calendars, or Stripe payments** — avoids CRUD bloat.
- **No Prometheus + Grafana + Jaeger stack in v1** — keeps RAM comfortably inside 12 GB.
- **No unauthenticated `EventSource` `?token=` URLs** — prevents JWT leakage in logs.
- **No note text inside `trace.events`** — keeps tracing strictly metadata-only.

---

## 6. Next Step
Write the **Phase 0 Specification** (`docs/specs/phase-0-benchmark-spec.md`): synthetic note JSON schema, clinical urgency labeling rules, eval metrics, and pass thresholds before writing any notes or benchmark scripts.

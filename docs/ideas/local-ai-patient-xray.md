# Build Outline: Local AI Clinical Summaries & Trace Timeline

> **Scope:** Local resume project (no public deployment)  
> **Repo:** `Patient-management-services` (`fix/audit-phases`)  
> **Stack:** Java 21 / Spring Boot 3.4.1 · gRPC · Apache Kafka 3.9 (KRaft) · PostgreSQL 17 · Flyway · Ollama (`llama3.2:3b`) · Next.js + TypeScript + Tailwind + shadcn/ui

---

## 1. Problem Statement

Give clinicians plain-English intake summaries and urgency triage **using a local `llama3.2:3b` container with zero third-party LLM API calls**, measure real error modes (missed urgent, negation traps, prompt injection), and render a live request trace timeline across the microservices stack on one machine via `docker compose up`.

---

## 2. Service Ownership, Routes & Data Stores

```text
Next.js (local UI) ──[Bearer JWT / fetch() SSE]──► api-gateway (:4004)  ──► trace.events (metadata only)
                                                         │
  ├── /auth/**          ──► auth-service (:4005)      ──► auth-service-db
  ├── /api/patients/**  ──► patient-service (:4000)   ──► patient-service-db
  │                              ├── gRPC Billing     ──► billing-service (:9001) ──► billing-service-db
  │                              ├── Kafka "patient"  ──► analytics-service (:4002)
  │                              └── trace.events     ──► analytics-service (:4002)
  ├── /api/summaries/** ──┐
  └── /api/traces/**    ──┴──► analytics-service (:4002) ──► analytics-service-db (Flyway)
                                  │     tables: summary_jobs, outbox_events, dlt_records, trace_events
                                  ├── Kafka "ai.requests" (max.poll.records=1) ──► analytics-service worker
                                  ├── Kafka "trace.events" (metadata only — never note text)
                                  ├── Private HTTP ──► ollama (:11434, llama3.2:3b, pulled by Compose init)
                                  └── DLTs: patient.DLT | ai.requests.DLT
```

*(Hosting AI endpoints, worker, and trace ingestion inside `analytics-service` keeps the backend at 5 JVMs.)*

---

## 3. Core Design Rules

1. **Transactional outbox (`SummaryJob`):** `POST /api/summaries` writes `summary_jobs (QUEUED)` + `outbox_events` in one transaction; a poller publishes `{"jobId"}` to `ai.requests`.
2. **Idempotent, crash-safe worker:** Single-record consumer (`max.poll.records=1`), skips terminal jobs, enforces **2 total attempts** from persisted `attempt_count`, then writes `DLT_FAILED` + `dlt_records` + `ai.requests.DLT`.
3. **Race-free expiry:** Sweeper expires jobs stuck in **`QUEUED` and `PROCESSING`**. Worker and sweeper guard transitions with **`@Version` / conditional updates** so neither can overwrite the other.
4. **Honest grounding & safety:**
   - Preserve JSON key order **`bullets → redFlags → urgency`** (Phase 0 ablation showed key order drove the safety gain).
   - Check verbatim **`Quote found`** on both `bullets` and `redFlags` (never `"Verified"`).
   - **Human review is always required** (`NEEDS_URGENT_HUMAN_REVIEW` for `URGENT`, failed, or suspicious-flagged notes; `HUMAN_REVIEW_REQUIRED` for `ROUTINE`).
   - Best-effort suspicious-text flag — **never strip or reject** notes.
   - Recording a human review decision is **out of scope**.
5. **Metadata-only tracing (`trace.events`):** `api-gateway`, `patient-service`, `billing-service`, and `analytics-service` emit hop metadata (`traceId`, `jobId`/`patientId`, `service`, `hop`, `status`, `durationMs` — **never note text**), consumed and stored in `trace_events`.
6. **Authenticated SSE:** Frontend reads `/api/summaries/{jobId}/stream` with `fetch()` + `ReadableStream` and `Authorization: Bearer <jwt>` (no JWT in query params).
7. **Known limitation:** Phase 0 showed `llama3.2:3b` failed prompt injection (`dev` `1 of 2` combined, `holdout` `0 of 1` on stroke case `hold-008`). Document this honestly in `README.md`.

---

## 4. Roadmap

| Phase | Scope |
|---|---|
| **Phase 0** *(Done locally)* | 55 synthetic notes (`35` dev + `20` blind holdout), Python stdlib harness (`14/14` tests), model comparison & 2×2 ablation (`llama3.2:3b` selected). |
| **Phase 1** *(Next)* | `analytics-service-db` (Flyway) + `SummaryJob` outbox + idempotent worker (2 attempts from DB, 1 retry → `ai.requests.DLT`) + `QUEUED`/`PROCESSING` sweeper w/ `@Version`/conditional updates + `Quote found` + suspicious-text flag + `trace.events` timeline + authenticated SSE + minimal UI + Compose startup incl. `llama3.2:3b` pull + README refresh (60–90s video, diagram, "what broke and what I changed", injection limitation). |
| **Phase 2** *(Optional later)* | Transactional outbox for `patient-service` billing, DLT inspector/replay API, and controlled failure-trigger buttons for live demos. |

---

## 5. Out of Scope

- Public deployment or cloud hosting infrastructure
- Multi-user/guest accounts, rate limiting, data reset jobs, or automated purge pipelines
- Patient CRUD redesign or polish
- Recording/persisting human review decisions
- Note text inside `trace.events`, logs, or `dlt_records`
- `"Verified"` labels, blocklist rejection of notes, or claiming prompt injection is solved

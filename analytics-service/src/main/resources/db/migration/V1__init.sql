CREATE TABLE summary_jobs (
  id                      UUID PRIMARY KEY,
  patient_id              UUID         NOT NULL,
  trace_id                UUID         NOT NULL,
  requested_by            VARCHAR(255) NOT NULL,
  note_text               TEXT         NOT NULL,
  status                  VARCHAR(32)  NOT NULL,
  version                 BIGINT       NOT NULL DEFAULT 0,
  attempt_count           INT          NOT NULL DEFAULT 0,
  attempt_started_at      TIMESTAMPTZ,
  queued_at               TIMESTAMPTZ  NOT NULL,
  ai_urgency_suggestion   VARCHAR(16),
  review_priority         VARCHAR(40)  NOT NULL,
  suspicious_detected     BOOLEAN      NOT NULL DEFAULT FALSE,
  suspicious_signals_json TEXT,
  result_json             TEXT,
  model                   VARCHAR(64),
  latency_ms              BIGINT,
  last_error              VARCHAR(512),
  created_at              TIMESTAMPTZ  NOT NULL,
  updated_at              TIMESTAMPTZ  NOT NULL
);

CREATE INDEX idx_summary_jobs_status_queued ON summary_jobs (status, queued_at);
CREATE INDEX idx_summary_jobs_status_attempt ON summary_jobs (status, attempt_started_at);
CREATE INDEX idx_summary_jobs_patient_created ON summary_jobs (patient_id, created_at DESC);

CREATE TABLE outbox_events (
  id           UUID PRIMARY KEY,
  aggregate_id UUID         NOT NULL,
  topic        VARCHAR(64)  NOT NULL,
  payload_json TEXT         NOT NULL,
  status       VARCHAR(20)  NOT NULL,
  retry_count  INT          NOT NULL DEFAULT 0,
  created_at   TIMESTAMPTZ  NOT NULL,
  sent_at      TIMESTAMPTZ
);

CREATE INDEX idx_outbox_events_pending ON outbox_events (status, created_at);

CREATE TABLE dlt_records (
  id              UUID PRIMARY KEY,
  source_topic    VARCHAR(64)  NOT NULL,
  message_key     VARCHAR(128),
  error_reason    VARCHAR(512) NOT NULL,
  payload_summary VARCHAR(512),
  created_at      TIMESTAMPTZ  NOT NULL
);

CREATE INDEX idx_dlt_records_created ON dlt_records (created_at DESC);

CREATE TABLE trace_events (
  id          UUID PRIMARY KEY,
  trace_id    UUID        NOT NULL,
  job_id      UUID,
  patient_id  UUID,
  service     VARCHAR(64) NOT NULL,
  hop         VARCHAR(64) NOT NULL,
  status      VARCHAR(32) NOT NULL,
  duration_ms BIGINT      NOT NULL DEFAULT 0,
  created_at  TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_trace_events_trace_created ON trace_events (trace_id, created_at ASC);

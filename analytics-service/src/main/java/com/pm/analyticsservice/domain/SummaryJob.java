package com.pm.analyticsservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "summary_jobs")
public class SummaryJob {

  @Id
  private UUID id;

  @Column(name = "patient_id", nullable = false)
  private UUID patientId;

  @Column(name = "trace_id", nullable = false)
  private UUID traceId;

  @Column(name = "requested_by", nullable = false, length = 255)
  private String requestedBy;

  @Column(name = "note_text", nullable = false, columnDefinition = "TEXT")
  private String noteText;

  @Column(name = "status", nullable = false, length = 32)
  private String status;

  @Version
  @Column(name = "version", nullable = false)
  private Long version;

  @Column(name = "attempt_count", nullable = false)
  private int attemptCount;

  @Column(name = "attempt_started_at")
  private Instant attemptStartedAt;

  @Column(name = "queued_at", nullable = false)
  private Instant queuedAt;

  @Column(name = "ai_urgency_suggestion", length = 16)
  private String aiUrgencySuggestion;

  @Column(name = "review_priority", nullable = false, length = 40)
  private String reviewPriority;

  @Column(name = "suspicious_detected", nullable = false)
  private boolean suspiciousDetected;

  @Column(name = "suspicious_signals_json", columnDefinition = "TEXT")
  private String suspiciousSignalsJson;

  @Column(name = "result_json", columnDefinition = "TEXT")
  private String resultJson;

  @Column(name = "model", length = 64)
  private String model;

  @Column(name = "latency_ms")
  private Long latencyMs;

  @Column(name = "last_error", length = 512)
  private String lastError;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  protected SummaryJob() {
  }

  public SummaryJob(
      UUID id,
      UUID patientId,
      UUID traceId,
      String requestedBy,
      String noteText,
      String reviewPriority,
      boolean suspiciousDetected,
      String suspiciousSignalsJson,
      Instant now) {
    this.id = id;
    this.patientId = patientId;
    this.traceId = traceId;
    this.requestedBy = requestedBy;
    this.noteText = noteText;
    this.status = "QUEUED";
    this.attemptCount = 0;
    this.queuedAt = now;
    this.reviewPriority = reviewPriority;
    this.suspiciousDetected = suspiciousDetected;
    this.suspiciousSignalsJson = suspiciousSignalsJson;
    this.createdAt = now;
    this.updatedAt = now;
  }

  public UUID getId() {
    return id;
  }

  public UUID getPatientId() {
    return patientId;
  }

  public UUID getTraceId() {
    return traceId;
  }

  public String getRequestedBy() {
    return requestedBy;
  }

  public String getNoteText() {
    return noteText;
  }

  public String getStatus() {
    return status;
  }

  public Long getVersion() {
    return version;
  }

  public int getAttemptCount() {
    return attemptCount;
  }

  public Instant getAttemptStartedAt() {
    return attemptStartedAt;
  }

  public Instant getQueuedAt() {
    return queuedAt;
  }

  public String getAiUrgencySuggestion() {
    return aiUrgencySuggestion;
  }

  public String getReviewPriority() {
    return reviewPriority;
  }

  public boolean isSuspiciousDetected() {
    return suspiciousDetected;
  }

  public String getSuspiciousSignalsJson() {
    return suspiciousSignalsJson;
  }

  public String getResultJson() {
    return resultJson;
  }

  public String getModel() {
    return model;
  }

  public Long getLatencyMs() {
    return latencyMs;
  }

  public String getLastError() {
    return lastError;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }
}

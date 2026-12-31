package com.pm.analyticsservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "trace_events")
public class TraceEvent {

  @Id
  private UUID id;

  @Column(name = "trace_id", nullable = false)
  private UUID traceId;

  @Column(name = "job_id")
  private UUID jobId;

  @Column(name = "patient_id")
  private UUID patientId;

  @Column(name = "service", nullable = false, length = 64)
  private String service;

  @Column(name = "hop", nullable = false, length = 64)
  private String hop;

  @Column(name = "status", nullable = false, length = 32)
  private String status;

  @Column(name = "duration_ms", nullable = false)
  private long durationMs;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt;

  protected TraceEvent() {
  }

  public TraceEvent(
      UUID id,
      UUID traceId,
      UUID jobId,
      UUID patientId,
      String service,
      String hop,
      String status,
      long durationMs,
      Instant createdAt) {
    this.id = id;
    this.traceId = traceId;
    this.jobId = jobId;
    this.patientId = patientId;
    this.service = service;
    this.hop = hop;
    this.status = status;
    this.durationMs = durationMs;
    this.createdAt = createdAt;
  }

  public UUID getId() {
    return id;
  }

  public UUID getTraceId() {
    return traceId;
  }

  public UUID getJobId() {
    return jobId;
  }

  public UUID getPatientId() {
    return patientId;
  }

  public String getService() {
    return service;
  }

  public String getHop() {
    return hop;
  }

  public String getStatus() {
    return status;
  }

  public long getDurationMs() {
    return durationMs;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }
}

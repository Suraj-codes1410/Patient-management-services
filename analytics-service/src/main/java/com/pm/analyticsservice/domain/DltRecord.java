package com.pm.analyticsservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "dlt_records")
public class DltRecord {

  @Id
  private UUID id;

  @Column(name = "source_topic", nullable = false, length = 64)
  private String sourceTopic;

  @Column(name = "message_key", length = 128)
  private String messageKey;

  @Column(name = "error_reason", nullable = false, length = 512)
  private String errorReason;

  @Column(name = "payload_summary", length = 512)
  private String payloadSummary;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt;

  protected DltRecord() {
  }

  public DltRecord(
      UUID id,
      String sourceTopic,
      String messageKey,
      String errorReason,
      String payloadSummary,
      Instant now) {
    this.id = id;
    this.sourceTopic = sourceTopic;
    this.messageKey = messageKey;
    this.errorReason = errorReason;
    this.payloadSummary = payloadSummary;
    this.createdAt = now;
  }

  public UUID getId() {
    return id;
  }

  public String getSourceTopic() {
    return sourceTopic;
  }

  public String getMessageKey() {
    return messageKey;
  }

  public String getErrorReason() {
    return errorReason;
  }

  public String getPayloadSummary() {
    return payloadSummary;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }
}

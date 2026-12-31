package com.pm.analyticsservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "outbox_events")
public class OutboxEvent {

  @Id
  private UUID id;

  @Column(name = "aggregate_id", nullable = false)
  private UUID aggregateId;

  @Column(name = "topic", nullable = false, length = 64)
  private String topic;

  @Column(name = "payload_json", nullable = false, columnDefinition = "TEXT")
  private String payloadJson;

  @Column(name = "status", nullable = false, length = 20)
  private String status;

  @Column(name = "retry_count", nullable = false)
  private int retryCount;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt;

  @Column(name = "sent_at")
  private Instant sentAt;

  protected OutboxEvent() {
  }

  public OutboxEvent(UUID id, UUID aggregateId, String topic, String payloadJson, Instant now) {
    this.id = id;
    this.aggregateId = aggregateId;
    this.topic = topic;
    this.payloadJson = payloadJson;
    this.status = "PENDING";
    this.retryCount = 0;
    this.createdAt = now;
  }

  public void markSent(Instant now) {
    this.status = "SENT";
    this.sentAt = now;
  }

  public void markRetry() {
    this.retryCount++;
  }

  public UUID getId() {
    return id;
  }

  public UUID getAggregateId() {
    return aggregateId;
  }

  public String getTopic() {
    return topic;
  }

  public String getPayloadJson() {
    return payloadJson;
  }

  public String getStatus() {
    return status;
  }

  public int getRetryCount() {
    return retryCount;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getSentAt() {
    return sentAt;
  }
}

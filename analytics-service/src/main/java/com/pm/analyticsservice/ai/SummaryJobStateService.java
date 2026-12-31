package com.pm.analyticsservice.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pm.analyticsservice.domain.DltRecord;
import com.pm.analyticsservice.domain.DltRecordRepository;
import com.pm.analyticsservice.domain.OutboxEvent;
import com.pm.analyticsservice.domain.OutboxEventRepository;
import com.pm.analyticsservice.domain.SummaryJob;
import com.pm.analyticsservice.domain.SummaryJobRepository;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Short-transaction state transitions for SummaryJob, OutboxEvent, and DltRecord.
 * Every transition checks expected status and version and bumps version = version + 1.
 */
@Service
public class SummaryJobStateService {

  private final SummaryJobRepository jobRepository;
  private final OutboxEventRepository outboxRepository;
  private final DltRecordRepository dltRepository;
  private final ObjectMapper objectMapper;

  public record ClaimResult(
      boolean claimed,
      boolean exhausted,
      UUID jobId,
      UUID patientId,
      UUID traceId,
      String noteText,
      boolean suspiciousDetected,
      long newVersion,
      int newAttemptCount) {
  }

  public SummaryJobStateService(
      SummaryJobRepository jobRepository,
      OutboxEventRepository outboxRepository,
      DltRecordRepository dltRepository,
      ObjectMapper objectMapper) {
    this.jobRepository = jobRepository;
    this.outboxRepository = outboxRepository;
    this.dltRepository = dltRepository;
    this.objectMapper = objectMapper;
  }

  @Transactional
  public SummaryJob createJobWithOutbox(
      UUID patientId, UUID traceId, String requestedBy, String noteText, Instant now) {
    List<String> signals = SuspiciousTextDetector.detect(noteText);
    boolean suspicious = !signals.isEmpty();
    String reviewPriority = ReviewPriority.resolve("QUEUED", null, suspicious);

    UUID jobId = UUID.randomUUID();
    SummaryJob job = new SummaryJob(
        jobId,
        patientId,
        traceId,
        requestedBy,
        noteText,
        reviewPriority,
        suspicious,
        toJson(signals),
        now);
    jobRepository.save(job);
    outboxRepository.save(new OutboxEvent(
        UUID.randomUUID(),
        jobId,
        KafkaListenerConfig.AI_REQUESTS_TOPIC,
        buildOutboxPayload(jobId, traceId),
        now));
    return job;
  }

  @Transactional(readOnly = true)
  public Optional<SummaryJob> findJob(UUID jobId) {
    return jobRepository.findById(jobId);
  }

  @Transactional
  public ClaimResult claimForAttempt(UUID jobId, Instant now) {
    Optional<SummaryJob> opt = jobRepository.findById(jobId);
    if (opt.isEmpty()) {
      return new ClaimResult(false, false, jobId, null, null, null, false, 0, 0);
    }
    SummaryJob job = opt.get();
    if (isTerminal(job.getStatus())) {
      return new ClaimResult(false, false, jobId, job.getPatientId(), job.getTraceId(), null,
          job.isSuspiciousDetected(), job.getVersion(), job.getAttemptCount());
    }
    if (job.getAttemptCount() >= 2) {
      return new ClaimResult(false, true, jobId, job.getPatientId(), job.getTraceId(), null,
          job.isSuspiciousDetected(), job.getVersion(), job.getAttemptCount());
    }
    int updated = jobRepository.claimForProcessing(job.getId(), job.getVersion(), now);
    if (updated == 0) {
      return new ClaimResult(false, false, jobId, job.getPatientId(), job.getTraceId(), null,
          job.isSuspiciousDetected(), job.getVersion(), job.getAttemptCount());
    }
    return new ClaimResult(
        true,
        false,
        job.getId(),
        job.getPatientId(),
        job.getTraceId(),
        job.getNoteText(),
        job.isSuspiciousDetected(),
        job.getVersion() + 1,
        job.getAttemptCount() + 1);
  }

  @Transactional
  public boolean completeReadyForReview(
      UUID jobId,
      long expectedVersion,
      String urgency,
      String reviewPriority,
      String resultJson,
      String model,
      long latencyMs,
      Instant now) {
    return jobRepository.markReadyForReview(
        jobId, expectedVersion, urgency, reviewPriority, resultJson, model, latencyMs, now) == 1;
  }

  @Transactional
  public boolean requeueForRetry(
      UUID jobId, UUID traceId, long expectedVersion, String errorReason, Instant now) {
    int updated = jobRepository.markRetryQueued(
        jobId, expectedVersion, truncate(errorReason, 512), now);
    if (updated == 1) {
      outboxRepository.save(new OutboxEvent(
          UUID.randomUUID(),
          jobId,
          KafkaListenerConfig.AI_REQUESTS_TOPIC,
          buildOutboxPayload(jobId, traceId),
          now));
      return true;
    }
    return false;
  }

  @Transactional
  public boolean transitionToDltFailed(
      UUID jobId,
      UUID traceId,
      long expectedVersion,
      String expectedStatus,
      String errorReason,
      Instant now) {
    String safeReason = truncate(errorReason, 512);
    int updated = jobRepository.markTerminalFailure(
        jobId, expectedVersion, expectedStatus, "DLT_FAILED", safeReason, now);
    if (updated == 1) {
      String summaryJson = buildDltPayload(jobId, traceId, safeReason);
      dltRepository.save(new DltRecord(
          UUID.randomUUID(),
          KafkaListenerConfig.AI_DLT_TOPIC,
          jobId.toString(),
          safeReason,
          "{\"jobId\":\"" + jobId + "\",\"traceId\":\"" + traceId + "\"}",
          now));
      // Write DLT publish intent to outbox_events in the same TX (no dual write).
      outboxRepository.save(new OutboxEvent(
          UUID.randomUUID(),
          jobId,
          KafkaListenerConfig.AI_DLT_TOPIC,
          summaryJson,
          now));
      return true;
    }
    return false;
  }

  private String buildDltPayload(UUID jobId, UUID traceId, String reason) {
    Map<String, String> payload = new LinkedHashMap<>();
    payload.put("jobId", jobId.toString());
    if (traceId != null) {
      payload.put("traceId", traceId.toString());
    }
    payload.put("reason", reason);
    return toJson(payload);
  }

  @Transactional
  public boolean expireStaleJob(UUID jobId, long expectedVersion, String expectedStatus, String reason, Instant now) {
    return jobRepository.markTerminalFailure(
        jobId, expectedVersion, expectedStatus, "FAILED", truncate(reason, 512), now) == 1;
  }

  public static boolean isTerminal(String status) {
    return "READY_FOR_REVIEW".equals(status)
        || "DLT_FAILED".equals(status)
        || "FAILED".equals(status);
  }

  private String buildOutboxPayload(UUID jobId, UUID traceId) {
    Map<String, String> payload = new LinkedHashMap<>();
    payload.put("jobId", jobId.toString());
    payload.put("traceId", traceId.toString());
    return toJson(payload);
  }

  private String toJson(Object value) {
    try {
      return objectMapper.writeValueAsString(value);
    } catch (JsonProcessingException ex) {
      throw new IllegalStateException("Failed to serialize JSON", ex);
    }
  }

  static String truncate(String value, int maxLen) {
    if (value == null) {
      return "unknown_error";
    }
    return value.length() <= maxLen ? value : value.substring(0, maxLen);
  }
}

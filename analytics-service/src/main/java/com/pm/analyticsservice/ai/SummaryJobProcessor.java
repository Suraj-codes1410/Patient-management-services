package com.pm.analyticsservice.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pm.analyticsservice.trace.TraceEventPublisher;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Processes one SummaryJob delivery idempotently, enforcing a 2-attempt cap from stored attempt_count.
 * Holds NO database transaction open while waiting on Ollama inference.
 * DLT events are persisted to outbox_events in the same TX as DLT_FAILED (no direct Kafka send here).
 */
@Service
public class SummaryJobProcessor {

  private static final Logger log = LoggerFactory.getLogger(SummaryJobProcessor.class);

  private final SummaryJobStateService stateService;
  private final OllamaClient ollamaClient;
  private final TraceEventPublisher tracePublisher;
  private final ObjectMapper objectMapper;
  private final Clock clock;

  public SummaryJobProcessor(
      SummaryJobStateService stateService,
      OllamaClient ollamaClient,
      TraceEventPublisher tracePublisher,
      ObjectMapper objectMapper) {
    this.stateService = stateService;
    this.ollamaClient = ollamaClient;
    this.tracePublisher = tracePublisher;
    this.objectMapper = objectMapper;
    this.clock = Clock.systemUTC();
  }

  public void process(UUID jobId) {
    Instant now = Instant.now(clock);
    SummaryJobStateService.ClaimResult claim = stateService.claimForAttempt(jobId, now);

    if (claim.exhausted()) {
      boolean moved = stateService.transitionToDltFailed(
          jobId, claim.traceId(), claim.newVersion(), "PROCESSING", "attempt_limit_reached", now);
      if (moved) {
        tracePublisher.emit(claim.traceId(), jobId, claim.patientId(),
            "analytics-service", "ai_dlt", "DLT_FAILED", 0L);
      }
      return;
    }

    if (!claim.claimed()) {
      log.debug("Skipping SummaryJob {} (missing, terminal, or concurrently claimed)", jobId);
      return;
    }

    tracePublisher.emit(claim.traceId(), jobId, claim.patientId(),
        "analytics-service", "ai_attempt_" + claim.newAttemptCount(), "PROCESSING", 0L);

    long startMs = System.currentTimeMillis();
    try {
      OllamaClient.OllamaResponse response = ollamaClient.summarize(claim.noteText());
      SummaryPayloadValidator.ValidationResult validation =
          SummaryPayloadValidator.validateJson(response.content());

      if (!validation.valid()) {
        handleFailure(claim, "invalid_model_output: " + String.join("; ", validation.errors()),
            System.currentTimeMillis() - startMs);
        return;
      }

      SummaryPayloadValidator.SummaryPayload payload = validation.payload();
      String enrichedJson = buildEnrichedResultJson(claim.noteText(), payload);
      String priority = ReviewPriority.resolve(
          "READY_FOR_REVIEW", payload.urgency(), claim.suspiciousDetected());

      boolean completed = stateService.completeReadyForReview(
          jobId,
          claim.newVersion(),
          payload.urgency(),
          priority,
          enrichedJson,
          response.model(),
          response.latencyMs(),
          Instant.now(clock));

      if (completed) {
        tracePublisher.emit(claim.traceId(), jobId, claim.patientId(),
            "analytics-service", "ai_complete", "READY_FOR_REVIEW", response.latencyMs());
      } else {
        log.warn("SummaryJob {} completed after sweeper/concurrent state change; result discarded", jobId);
      }
    } catch (Exception ex) {
      handleFailure(claim, "ollama_error: " + ex.getMessage(),
          System.currentTimeMillis() - startMs);
    }
  }

  private void handleFailure(SummaryJobStateService.ClaimResult claim, String reason, long durationMs) {
    Instant now = Instant.now(clock);
    if (claim.newAttemptCount() < 2) {
      boolean requeued = stateService.requeueForRetry(
          claim.jobId(), claim.traceId(), claim.newVersion(), reason, now);
      if (requeued) {
        log.warn("SummaryJob {} attempt {} failed; scheduled retry", claim.jobId(), claim.newAttemptCount());
        tracePublisher.emit(claim.traceId(), claim.jobId(), claim.patientId(),
            "analytics-service", "ai_retry_queued", "QUEUED", durationMs);
      }
      return;
    }

    boolean moved = stateService.transitionToDltFailed(
        claim.jobId(), claim.traceId(), claim.newVersion(), "PROCESSING", reason, now);
    if (moved) {
      log.error("SummaryJob {} exhausted 2 attempts; queued {} outbox event",
          claim.jobId(), KafkaListenerConfig.AI_DLT_TOPIC);
      tracePublisher.emit(claim.traceId(), claim.jobId(), claim.patientId(),
          "analytics-service", "ai_dlt", "DLT_FAILED", durationMs);
    }
  }

  private String buildEnrichedResultJson(
      String noteText, SummaryPayloadValidator.SummaryPayload payload) throws Exception {
    List<Map<String, Object>> bullets = new ArrayList<>();
    for (var b : payload.bullets()) {
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("summary", b.summary());
      item.put("sourceQuote", b.sourceQuote());
      item.put("quoteFound", QuoteMatcher.isQuoteFound(noteText, b.sourceQuote()));
      bullets.add(item);
    }
    List<Map<String, Object>> redFlags = new ArrayList<>();
    for (var rf : payload.redFlags()) {
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("flag", rf.flag());
      item.put("sourceQuote", rf.sourceQuote());
      item.put("quoteFound", QuoteMatcher.isQuoteFound(noteText, rf.sourceQuote()));
      redFlags.add(item);
    }
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("bullets", bullets);
    result.put("redFlags", redFlags);
    result.put("urgency", payload.urgency());
    return objectMapper.writeValueAsString(result);
  }
}

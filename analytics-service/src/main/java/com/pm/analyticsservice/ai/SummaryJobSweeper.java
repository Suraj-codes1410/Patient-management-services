package com.pm.analyticsservice.ai;

import com.pm.analyticsservice.domain.SummaryJob;
import com.pm.analyticsservice.domain.SummaryJobRepository;
import com.pm.analyticsservice.trace.TraceEventPublisher;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Expires both stale QUEUED jobs and stale PROCESSING jobs (past ollamaTimeout + 60s buffer).
 * Uses version-checked conditional updates so worker and sweeper can never overwrite each other.
 */
@Component
public class SummaryJobSweeper {

  private static final Logger log = LoggerFactory.getLogger(SummaryJobSweeper.class);
  private static final long PROCESSING_BUFFER_MS = 60_000L;

  private final SummaryJobRepository jobRepository;
  private final SummaryJobStateService stateService;
  private final TraceEventPublisher tracePublisher;
  private final long queuedExpiryMs;
  private final long processingExpiryMs;

  public SummaryJobSweeper(
      SummaryJobRepository jobRepository,
      SummaryJobStateService stateService,
      TraceEventPublisher tracePublisher,
      @Value("${ai.sweeper.queued-expiry-ms:600000}") long queuedExpiryMs,
      @Value("${ai.ollama.timeout-ms:120000}") long ollamaTimeoutMs) {
    this.jobRepository = jobRepository;
    this.stateService = stateService;
    this.tracePublisher = tracePublisher;
    this.queuedExpiryMs = queuedExpiryMs;
    this.processingExpiryMs = ollamaTimeoutMs + PROCESSING_BUFFER_MS;
  }

  @Scheduled(fixedDelayString = "${ai.sweeper.interval-ms:30000}")
  public int sweepExpired() {
    Instant now = Instant.now();
    return sweepExpiredAt(now);
  }

  public int sweepExpiredAt(Instant now) {
    Instant queuedCutoff = now.minusMillis(queuedExpiryMs);
    Instant processingCutoff = now.minusMillis(processingExpiryMs);
    List<SummaryJob> expired = jobRepository.findExpiredJobs(queuedCutoff, processingCutoff);

    int swept = 0;
    for (SummaryJob job : expired) {
      String reason = "QUEUED".equals(job.getStatus())
          ? "queued_timeout_expired"
          : "worker_timeout_expired";
      boolean updated = stateService.expireStaleJob(
          job.getId(), job.getVersion(), job.getStatus(), reason, now);
      if (updated) {
        swept++;
        log.warn("Expired stale {} job {} ({})", job.getStatus(), job.getId(), reason);
        tracePublisher.emit(job.getTraceId(), job.getId(), job.getPatientId(),
            "analytics-service", "ai_sweeper_expired", "FAILED", 0L);
      }
    }
    return swept;
  }
}

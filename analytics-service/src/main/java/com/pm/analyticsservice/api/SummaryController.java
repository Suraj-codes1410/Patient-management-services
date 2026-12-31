package com.pm.analyticsservice.api;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pm.analyticsservice.ai.SummaryJobStateService;
import com.pm.analyticsservice.domain.SummaryJob;
import com.pm.analyticsservice.domain.SummaryJobRepository;
import com.pm.analyticsservice.trace.TraceEventPublisher;
import jakarta.annotation.PreDestroy;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/summaries")
public class SummaryController {

  private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
  };
  private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
  };

  private final SummaryJobStateService stateService;
  private final SummaryJobRepository jobRepository;
  private final TraceEventPublisher tracePublisher;
  private final ObjectMapper objectMapper;
  private final ScheduledExecutorService sseScheduler = Executors.newSingleThreadScheduledExecutor();

  public record SubmitSummaryRequest(
      @NotNull(message = "patientId is required") UUID patientId,
      @NotBlank(message = "noteText is required")
      @Size(max = 2000, message = "noteText must be at most 2000 characters")
      String noteText) {
  }

  public record SubmitSummaryResponse(
      UUID jobId,
      UUID traceId,
      String status,
      String reviewPriority,
      boolean humanReviewRequired,
      boolean suspiciousInstructionDetected,
      Instant createdAt) {
  }

  public record SummaryListItem(
      UUID jobId,
      UUID patientId,
      UUID traceId,
      String notePreview,
      String status,
      String reviewPriority,
      String aiUrgencySuggestion,
      boolean humanReviewRequired,
      boolean suspiciousInstructionDetected,
      int attemptCount,
      Instant createdAt,
      Instant updatedAt) {
  }

  public record SummaryDetailResponse(
      UUID jobId,
      UUID patientId,
      UUID traceId,
      String noteText,
      String status,
      int attemptCount,
      String reviewPriority,
      String aiUrgencySuggestion,
      boolean humanReviewRequired,
      boolean suspiciousInstructionDetected,
      List<String> suspiciousSignals,
      Object bullets,
      Object redFlags,
      String model,
      Long latencyMs,
      String lastError,
      Instant createdAt,
      Instant updatedAt) {
  }

  public SummaryController(
      SummaryJobStateService stateService,
      SummaryJobRepository jobRepository,
      TraceEventPublisher tracePublisher,
      ObjectMapper objectMapper) {
    this.stateService = stateService;
    this.jobRepository = jobRepository;
    this.tracePublisher = tracePublisher;
    this.objectMapper = objectMapper;
  }

  @PostMapping
  public ResponseEntity<SubmitSummaryResponse> submit(
      @Valid @RequestBody SubmitSummaryRequest request,
      @RequestHeader("X-User-Email") String userEmail,
      @RequestHeader(value = "X-Trace-Id", required = false) String traceIdHeader) {
    long startMs = System.currentTimeMillis();
    UUID traceId = parseOrGenerateTraceId(traceIdHeader);
    SummaryJob job = stateService.createJobWithOutbox(
        request.patientId(), traceId, userEmail, request.noteText(), Instant.now());

    tracePublisher.emit(traceId, job.getId(), job.getPatientId(),
        "analytics-service", "summary_enqueued", "QUEUED", System.currentTimeMillis() - startMs);

    return ResponseEntity.status(HttpStatus.ACCEPTED).body(new SubmitSummaryResponse(
        job.getId(),
        job.getTraceId(),
        job.getStatus(),
        job.getReviewPriority(),
        true,
        job.isSuspiciousDetected(),
        job.getCreatedAt()));
  }

  @GetMapping("/{jobId}")
  public SummaryDetailResponse getDetail(@PathVariable UUID jobId) {
    SummaryJob job = stateService.findJob(jobId)
        .orElseThrow(() -> new NoSuchElementException("Summary job not found: " + jobId));
    return toDetail(job);
  }

  @GetMapping
  public List<SummaryListItem> listByPatient(@RequestParam UUID patientId) {
    return jobRepository.findByPatientIdOrderedForReview(patientId, PageRequest.of(0, 50))
        .stream()
        .map(job -> new SummaryListItem(
            job.getId(),
            job.getPatientId(),
            job.getTraceId(),
            toNotePreview(job.getNoteText()),
            job.getStatus(),
            job.getReviewPriority(),
            job.getAiUrgencySuggestion(),
            true,
            job.isSuspiciousDetected(),
            job.getAttemptCount(),
            job.getCreatedAt(),
            job.getUpdatedAt()))
        .toList();
  }

  static String toNotePreview(String noteText) {
    if (noteText == null) {
      return "";
    }
    String collapsed = noteText.strip().replaceAll("\\s+", " ");
    return collapsed.length() <= 80 ? collapsed : collapsed.substring(0, 79) + "…";
  }

  @GetMapping(path = "/{jobId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public SseEmitter stream(@PathVariable UUID jobId) {
    if (stateService.findJob(jobId).isEmpty()) {
      throw new NoSuchElementException("Summary job not found: " + jobId);
    }

    SseEmitter emitter = new SseEmitter(180_000L);
    AtomicReference<String> lastFingerprint = new AtomicReference<>("");
    AtomicReference<ScheduledFuture<?>> taskRef = new AtomicReference<>();

    Runnable cleanup = () -> {
      ScheduledFuture<?> task = taskRef.get();
      if (task != null) {
        task.cancel(false);
      }
    };
    emitter.onCompletion(cleanup);
    emitter.onTimeout(() -> {
      cleanup.run();
      emitter.complete();
    });
    emitter.onError(ex -> cleanup.run());

    ScheduledFuture<?> future = sseScheduler.scheduleAtFixedRate(() -> {
      try {
        var opt = stateService.findJob(jobId);
        if (opt.isEmpty()) {
          cleanup.run();
          emitter.complete();
          return;
        }
        SummaryJob job = opt.get();
        String fingerprint = job.getStatus() + ":" + job.getVersion() + ":" + job.getAttemptCount();
        if (!fingerprint.equals(lastFingerprint.getAndSet(fingerprint))) {
          emitter.send(SseEmitter.event()
              .name("summary")
              .data(toDetail(job), MediaType.APPLICATION_JSON));
        }
        if (SummaryJobStateService.isTerminal(job.getStatus())) {
          cleanup.run();
          emitter.complete();
        }
      } catch (IOException | IllegalStateException ex) {
        cleanup.run();
        emitter.completeWithError(ex);
      }
    }, 0, 1, TimeUnit.SECONDS);
    taskRef.set(future);

    return emitter;
  }

  @PreDestroy
  void shutdownScheduler() {
    sseScheduler.shutdownNow();
  }

  private SummaryDetailResponse toDetail(SummaryJob job) {
    List<String> signals = readSignals(job.getSuspiciousSignalsJson());
    Map<String, Object> parsedResult = readResult(job.getResultJson());
    Object bullets = parsedResult != null ? parsedResult.getOrDefault("bullets", List.of()) : List.of();
    Object redFlags = parsedResult != null ? parsedResult.getOrDefault("redFlags", List.of()) : List.of();

    return new SummaryDetailResponse(
        job.getId(),
        job.getPatientId(),
        job.getTraceId(),
        job.getNoteText(),
        job.getStatus(),
        job.getAttemptCount(),
        job.getReviewPriority(),
        job.getAiUrgencySuggestion(),
        true,
        job.isSuspiciousDetected(),
        signals,
        bullets,
        redFlags,
        job.getModel(),
        job.getLatencyMs(),
        job.getLastError(),
        job.getCreatedAt(),
        job.getUpdatedAt());
  }

  private List<String> readSignals(String json) {
    if (json == null || json.isBlank()) {
      return List.of();
    }
    try {
      return objectMapper.readValue(json, STRING_LIST);
    } catch (Exception ex) {
      return List.of();
    }
  }

  private Map<String, Object> readResult(String json) {
    if (json == null || json.isBlank()) {
      return null;
    }
    try {
      return objectMapper.readValue(json, MAP_TYPE);
    } catch (Exception ex) {
      return null;
    }
  }

  private static UUID parseOrGenerateTraceId(String raw) {
    if (raw == null || raw.isBlank()) {
      return UUID.randomUUID();
    }
    try {
      return UUID.fromString(raw.trim());
    } catch (IllegalArgumentException ex) {
      return UUID.randomUUID();
    }
  }
}

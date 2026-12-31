package com.pm.analyticsservice.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pm.analyticsservice.domain.DltRecordRepository;
import com.pm.analyticsservice.domain.OutboxEventRepository;
import com.pm.analyticsservice.domain.SummaryJob;
import com.pm.analyticsservice.domain.SummaryJobRepository;
import com.pm.analyticsservice.domain.TraceEventRepository;
import com.pm.analyticsservice.trace.TraceEventPublisher;
import com.pm.analyticsservice.trace.TraceKafkaConsumer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class SummaryJobPostgresIntegrationTest {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
      .withDatabaseName("analytics_it")
      .withUsername("test")
      .withPassword("test");

  @DynamicPropertySource
  static void registerProps(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
    registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    registry.add("spring.flyway.enabled", () -> "true");
    registry.add("spring.kafka.listener.auto-startup", () -> "false");
    registry.add("ai.worker.enabled", () -> "false");
    registry.add("ai.ollama.timeout-ms", () -> "120000");
    registry.add("ai.sweeper.queued-expiry-ms", () -> "600000");
  }

  @MockitoBean
  private OllamaClient ollamaClient;

  @MockitoBean
  private KafkaTemplate<String, byte[]> kafkaTemplate;

  @Autowired
  private SummaryJobStateService stateService;

  @Autowired
  private SummaryJobProcessor processor;

  @Autowired
  private SummaryJobSweeper sweeper;

  @Autowired
  private SummaryJobRepository jobRepository;

  @Autowired
  private OutboxEventRepository outboxRepository;

  @Autowired
  private DltRecordRepository dltRepository;

  @Autowired
  private TraceEventRepository traceRepository;

  @Autowired
  private TraceKafkaConsumer traceKafkaConsumer;

  @BeforeEach
  void setUp() {
    traceRepository.deleteAll();
    dltRepository.deleteAll();
    outboxRepository.deleteAll();
    jobRepository.deleteAll();
    clearInvocations(ollamaClient, kafkaTemplate);
    when(kafkaTemplate.send(anyString(), anyString(), any(byte[].class)))
        .thenReturn(CompletableFuture.completedFuture(null));
  }

  @Test
  void retryOnceThenRouteToDltAndSkipSubsequentRedeliveries() {
    UUID patientId = UUID.randomUUID();
    UUID traceId = UUID.randomUUID();
    SummaryJob created = stateService.createJobWithOutbox(
        patientId, traceId, "testuser@test.com",
        "58yo M crushing chest pain radiating to left arm.", Instant.now());

    assertThat(created.getReviewPriority()).isEqualTo(ReviewPriority.NOT_YET_ASSESSED);
    assertThat(outboxRepository.findNextPendingBatch(10)).hasSize(1);

    // Attempt 1 fails with invalid JSON (urgent without redFlags); attempt 2 throws timeout.
    when(ollamaClient.summarize(anyString()))
        .thenReturn(new OllamaClient.OllamaResponse(
            "{\"bullets\":[{\"summary\":\"Chest pain.\",\"sourceQuote\":\"chest pain\"}],\"redFlags\":[],\"urgency\":\"URGENT\"}",
            "llama3.2:3b", 1200L))
        .thenThrow(new RuntimeException("read timed out"));

    // Attempt 1
    processor.process(created.getId());
    SummaryJob afterAttempt1 = jobRepository.findById(created.getId()).orElseThrow();
    assertThat(afterAttempt1.getStatus()).isEqualTo("QUEUED");
    assertThat(afterAttempt1.getAttemptCount()).isEqualTo(1);
    assertThat(afterAttempt1.getReviewPriority()).isEqualTo(ReviewPriority.NOT_YET_ASSESSED);
    assertThat(outboxRepository.findNextPendingBatch(10)).hasSize(2);

    // Attempt 2 -> DLT_FAILED (DLT publish goes through outbox_events in the same TX)
    processor.process(created.getId());
    SummaryJob afterAttempt2 = jobRepository.findById(created.getId()).orElseThrow();
    assertThat(afterAttempt2.getStatus()).isEqualTo("DLT_FAILED");
    assertThat(afterAttempt2.getAttemptCount()).isEqualTo(2);
    assertThat(afterAttempt2.getReviewPriority()).isEqualTo(ReviewPriority.NEEDS_URGENT_HUMAN_REVIEW);
    assertThat(dltRepository.findAll()).hasSize(1);
    assertThat(outboxRepository.findNextPendingBatch(10))
        .anySatisfy(ev -> {
          assertThat(ev.getTopic()).isEqualTo(KafkaListenerConfig.AI_DLT_TOPIC);
          assertThat(ev.getAggregateId()).isEqualTo(created.getId());
          assertThat(ev.getPayloadJson())
              .contains(created.getId().toString())
              .contains("read timed out")
              .doesNotContain("crushing chest pain");
        });
    verify(kafkaTemplate, never()).send(
        eq(KafkaListenerConfig.AI_DLT_TOPIC), anyString(), any(byte[].class));

    // Redelivery after terminal state must skip Ollama completely.
    processor.process(created.getId());
    verify(ollamaClient, times(2)).summarize(anyString());
  }

  @Test
  void enforcesTwoAttemptCapWhenWorkerCrashesOnAttemptTwo() {
    SummaryJob job = stateService.createJobWithOutbox(
        UUID.randomUUID(), UUID.randomUUID(), "testuser@test.com",
        "Mild URI symptoms, denies fever.", Instant.now());

    // Simulate two claimed attempts already recorded in DB.
    stateService.claimForAttempt(job.getId(), Instant.now());
    stateService.claimForAttempt(job.getId(), Instant.now());
    SummaryJob stuckAtTwo = jobRepository.findById(job.getId()).orElseThrow();
    assertThat(stuckAtTwo.getAttemptCount()).isEqualTo(2);
    assertThat(stuckAtTwo.getStatus()).isEqualTo("PROCESSING");

    processor.process(job.getId());

    SummaryJob finalJob = jobRepository.findById(job.getId()).orElseThrow();
    assertThat(finalJob.getStatus()).isEqualTo("DLT_FAILED");
    assertThat(finalJob.getReviewPriority()).isEqualTo(ReviewPriority.NEEDS_URGENT_HUMAN_REVIEW);
    assertThat(outboxRepository.findNextPendingBatch(10))
        .anySatisfy(ev -> {
          assertThat(ev.getTopic()).isEqualTo(KafkaListenerConfig.AI_DLT_TOPIC);
          assertThat(ev.getAggregateId()).isEqualTo(job.getId());
          assertThat(ev.getPayloadJson()).doesNotContain("Mild URI symptoms");
        });
    verifyNoInteractions(ollamaClient);
    verify(kafkaTemplate, never()).send(
        eq(KafkaListenerConfig.AI_DLT_TOPIC), anyString(), any(byte[].class));
  }

  @Test
  void sweeperAndWorkerCannotOverwriteEachOtherWithVersionCheck() {
    Instant now = Instant.now();
    SummaryJob job = stateService.createJobWithOutbox(
        UUID.randomUUID(), UUID.randomUUID(), "testuser@test.com",
        "Mild ankle sprain, denies numbness.", now);

    // Worker claims job (version 0 -> 1).
    var claim = stateService.claimForAttempt(job.getId(), now.minusSeconds(250));
    assertThat(claim.claimed()).isTrue();
    long workerVersion = claim.newVersion();

    // Sweeper reads stale snapshot at workerVersion.
    SummaryJob staleSnapshot = jobRepository.findById(job.getId()).orElseThrow();
    assertThat(staleSnapshot.getVersion()).isEqualTo(workerVersion);

    // Worker finishes first (version 1 -> 2).
    boolean completed = stateService.completeReadyForReview(
        job.getId(), workerVersion, "ROUTINE", ReviewPriority.HUMAN_REVIEW_REQUIRED,
        "{\"bullets\":[],\"redFlags\":[],\"urgency\":\"ROUTINE\"}", "llama3.2:3b", 500L, now);
    assertThat(completed).isTrue();

    // Sweeper tries to expire with stale version -> MUST fail (0 rows updated).
    boolean sweptAfterComplete = stateService.expireStaleJob(
        job.getId(), staleSnapshot.getVersion(), "PROCESSING", "worker_timeout_expired", now);
    assertThat(sweptAfterComplete).isFalse();
    assertThat(jobRepository.findById(job.getId()).orElseThrow().getStatus())
        .isEqualTo("READY_FOR_REVIEW");

    // Reverse race: sweeper wins first on a second job, then late worker cannot overwrite FAILED.
    SummaryJob job2 = stateService.createJobWithOutbox(
        UUID.randomUUID(), UUID.randomUUID(), "testuser@test.com",
        "Stable hypertension refill.", now);
    var claim2 = stateService.claimForAttempt(job2.getId(), now.minusSeconds(250));
    boolean sweptFirst = stateService.expireStaleJob(
        job2.getId(), claim2.newVersion(), "PROCESSING", "worker_timeout_expired", now);
    assertThat(sweptFirst).isTrue();

    boolean lateComplete = stateService.completeReadyForReview(
        job2.getId(), claim2.newVersion(), "ROUTINE", ReviewPriority.HUMAN_REVIEW_REQUIRED,
        "{\"bullets\":[],\"redFlags\":[],\"urgency\":\"ROUTINE\"}", "llama3.2:3b", 500L, now);
    assertThat(lateComplete).isFalse();
    SummaryJob afterLateWorker = jobRepository.findById(job2.getId()).orElseThrow();
    assertThat(afterLateWorker.getStatus()).isEqualTo("FAILED");
    assertThat(afterLateWorker.getReviewPriority()).isEqualTo(ReviewPriority.NEEDS_URGENT_HUMAN_REVIEW);
  }

  @Test
  void sweeperExpiresStaleQueuedAndStaleProcessingButPreservesFreshRetry() {
    Instant now = Instant.now();

    SummaryJob staleQueued = stateService.createJobWithOutbox(
        UUID.randomUUID(), UUID.randomUUID(), "u@test.com", "Old queued note.", now.minusSeconds(650));
    // Queued for 400s (> old 5m cutoff, < new 10m cutoff) must NOT expire behind a 240s retry job.
    SummaryJob waitingQueued = stateService.createJobWithOutbox(
        UUID.randomUUID(), UUID.randomUUID(), "u@test.com", "Waiting queued note.", now.minusSeconds(400));

    SummaryJob staleProcessing = stateService.createJobWithOutbox(
        UUID.randomUUID(), UUID.randomUUID(), "u@test.com", "Old proc note.", now.minusSeconds(650));
    stateService.claimForAttempt(staleProcessing.getId(), now.minusSeconds(200));

    SummaryJob freshRetry = stateService.createJobWithOutbox(
        UUID.randomUUID(), UUID.randomUUID(), "u@test.com", "Active retry note.", now.minusSeconds(650));
    stateService.claimForAttempt(freshRetry.getId(), now.minusSeconds(20));

    int expiredCount = sweeper.sweepExpiredAt(now);
    assertThat(expiredCount).isEqualTo(2);

    assertThat(jobRepository.findById(staleQueued.getId()).orElseThrow().getStatus()).isEqualTo("FAILED");
    assertThat(jobRepository.findById(staleQueued.getId()).orElseThrow().getReviewPriority())
        .isEqualTo(ReviewPriority.NEEDS_URGENT_HUMAN_REVIEW);
    assertThat(jobRepository.findById(staleProcessing.getId()).orElseThrow().getStatus()).isEqualTo("FAILED");
    assertThat(jobRepository.findById(staleProcessing.getId()).orElseThrow().getReviewPriority())
        .isEqualTo(ReviewPriority.NEEDS_URGENT_HUMAN_REVIEW);

    assertThat(jobRepository.findById(waitingQueued.getId()).orElseThrow().getStatus()).isEqualTo("QUEUED");
    assertThat(jobRepository.findById(freshRetry.getId()).orElseThrow().getStatus()).isEqualTo("PROCESSING");
  }

  @Test
  void traceConsumerPersistsMetadataAndIgnoresNoteText() throws Exception {
    UUID traceId = UUID.randomUUID();
    String payload = """
        {"traceId":"%s","service":"api-gateway","hop":"route","status":"OK","durationMs":12,
         "noteText":"SENSITIVE_NOTE_SHOULD_BE_IGNORED"}
        """.formatted(traceId);

    traceKafkaConsumer.consume(payload.getBytes(StandardCharsets.UTF_8));

    var events = traceRepository.findByTraceIdOrderByCreatedAtAsc(traceId);
    assertThat(events).hasSize(1);
    assertThat(events.get(0).getService()).isEqualTo("api-gateway");
    assertThat(events.get(0).getDurationMs()).isEqualTo(12L);
    // Double-check no column or JSON leak inside TraceEvent object
    String serialized = new ObjectMapper().findAndRegisterModules().writeValueAsString(events.get(0));
    assertThat(serialized).doesNotContain("SENSITIVE_NOTE_SHOULD_BE_IGNORED");
  }

  @Test
  void listsRecentJobsFailedAndUrgentFirstThenNotYetAssessedThenRest() {
    UUID patientId = UUID.randomUUID();
    Instant base = Instant.now();

    SummaryJob routineJob = stateService.createJobWithOutbox(
        patientId, UUID.randomUUID(), "u@test.com", "Routine check.", base.minusSeconds(10));
    var c1 = stateService.claimForAttempt(routineJob.getId(), base.minusSeconds(10));
    stateService.completeReadyForReview(
        routineJob.getId(), c1.newVersion(), "ROUTINE", ReviewPriority.HUMAN_REVIEW_REQUIRED,
        "{\"bullets\":[],\"redFlags\":[],\"urgency\":\"ROUTINE\"}", "llama3.2:3b", 100L, base);

    SummaryJob pendingJob = stateService.createJobWithOutbox(
        patientId, UUID.randomUUID(), "u@test.com", "Pending check.", base.minusSeconds(20));

    SummaryJob failedJob = stateService.createJobWithOutbox(
        patientId, UUID.randomUUID(), "u@test.com", "Failed check.", base.minusSeconds(30));
    stateService.expireStaleJob(failedJob.getId(), failedJob.getVersion(), "QUEUED", "queued_timeout_expired", base);

    var ordered = jobRepository.findByPatientIdOrderedForReview(
        patientId, org.springframework.data.domain.PageRequest.of(0, 50));

    assertThat(ordered).extracting(SummaryJob::getId)
        .containsExactly(failedJob.getId(), pendingJob.getId(), routineJob.getId());
  }
}

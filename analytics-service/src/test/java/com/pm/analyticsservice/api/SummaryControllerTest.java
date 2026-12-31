package com.pm.analyticsservice.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pm.analyticsservice.ai.ReviewPriority;
import com.pm.analyticsservice.ai.SummaryJobStateService;
import com.pm.analyticsservice.domain.SummaryJob;
import com.pm.analyticsservice.domain.SummaryJobRepository;
import com.pm.analyticsservice.trace.TraceEventPublisher;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(SummaryController.class)
class SummaryControllerTest {

  @Autowired
  private MockMvc mockMvc;

  @MockitoBean
  private SummaryJobStateService stateService;

  @MockitoBean
  private SummaryJobRepository jobRepository;

  @MockitoBean
  private TraceEventPublisher tracePublisher;

  @Test
  void submitReturns202WithTraceIdAndHumanReviewRequired() throws Exception {
    UUID patientId = UUID.randomUUID();
    UUID jobId = UUID.randomUUID();
    UUID traceId = UUID.randomUUID();
    SummaryJob saved = new SummaryJob(
        jobId, patientId, traceId, "testuser@test.com", "Chest pain note.",
        ReviewPriority.NOT_YET_ASSESSED, false, "[]", Instant.now());

    when(stateService.createJobWithOutbox(
        eq(patientId), eq(traceId), eq("testuser@test.com"), eq("Chest pain note."), any(Instant.class)))
        .thenReturn(saved);

    mockMvc.perform(post("/summaries")
            .header("X-User-Email", "testuser@test.com")
            .header("X-Trace-Id", traceId.toString())
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"patientId":"%s","noteText":"Chest pain note."}
                """.formatted(patientId)))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.jobId").value(jobId.toString()))
        .andExpect(jsonPath("$.traceId").value(traceId.toString()))
        .andExpect(jsonPath("$.status").value("QUEUED"))
        .andExpect(jsonPath("$.reviewPriority").value(ReviewPriority.NOT_YET_ASSESSED))
        .andExpect(jsonPath("$.humanReviewRequired").value(true));
  }

  @Test
  void getDetailReturnsNoteTextAndQuoteFoundFlags() throws Exception {
    UUID jobId = UUID.randomUUID();
    UUID patientId = UUID.randomUUID();
    UUID traceId = UUID.randomUUID();
    SummaryJob job = new SummaryJob(
        jobId, patientId, traceId, "testuser@test.com", "58yo M crushing chest pain.",
        ReviewPriority.NEEDS_URGENT_HUMAN_REVIEW, false, "[]", Instant.now());

    when(stateService.findJob(jobId)).thenReturn(Optional.of(job));

    mockMvc.perform(get("/summaries/" + jobId))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.noteText").value("58yo M crushing chest pain."))
        .andExpect(jsonPath("$.traceId").value(traceId.toString()))
        .andExpect(jsonPath("$.humanReviewRequired").value(true))
        .andExpect(jsonPath("$.reviewPriority").value(ReviewPriority.NEEDS_URGENT_HUMAN_REVIEW));
  }

  @Test
  void submitRejectsOversizedNote() throws Exception {
    String tooLong = "a".repeat(2001);
    mockMvc.perform(post("/summaries")
            .header("X-User-Email", "testuser@test.com")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"patientId":"%s","noteText":"%s"}
                """.formatted(UUID.randomUUID(), tooLong)))
        .andExpect(status().isBadRequest());
  }

  @Test
  void getDetailReturnsNotYetAssessedForQueuedCleanJob() throws Exception {
    UUID jobId = UUID.randomUUID();
    SummaryJob queued = new SummaryJob(
        jobId, UUID.randomUUID(), UUID.randomUUID(), "testuser@test.com", "Routine check.",
        ReviewPriority.NOT_YET_ASSESSED, false, "[]", Instant.now());

    when(stateService.findJob(jobId)).thenReturn(Optional.of(queued));

    mockMvc.perform(get("/summaries/" + jobId))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("QUEUED"))
        .andExpect(jsonPath("$.reviewPriority").value(ReviewPriority.NOT_YET_ASSESSED))
        .andExpect(jsonPath("$.aiUrgencySuggestion").doesNotExist());
  }

  @Test
  void listByPatientIncludesTruncatedNotePreview() throws Exception {
    UUID patientId = UUID.randomUUID();
    String longNote = "58yo M   presents with crushing chest pain radiating to left arm and jaw for 45 minutes with diaphoresis.";
    SummaryJob job = new SummaryJob(
        UUID.randomUUID(), patientId, UUID.randomUUID(), "testuser@test.com", longNote,
        ReviewPriority.NOT_YET_ASSESSED, false, "[]", Instant.now());

    when(jobRepository.findByPatientIdOrderedForReview(eq(patientId), any()))
        .thenReturn(java.util.List.of(job));

    mockMvc.perform(get("/summaries").param("patientId", patientId.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].notePreview").value(SummaryController.toNotePreview(longNote)))
        .andExpect(jsonPath("$[0].reviewPriority").value(ReviewPriority.NOT_YET_ASSESSED));
  }
}

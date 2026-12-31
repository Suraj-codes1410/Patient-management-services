package com.pm.analyticsservice.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SummaryJobRepository extends JpaRepository<SummaryJob, UUID> {

  @Query("""
      SELECT j FROM SummaryJob j
      WHERE j.patientId = :patientId
      ORDER BY
        CASE
          WHEN j.status IN ('FAILED', 'DLT_FAILED') OR j.reviewPriority = 'NEEDS_URGENT_HUMAN_REVIEW' THEN 0
          WHEN j.reviewPriority = 'NOT_YET_ASSESSED' THEN 1
          ELSE 2
        END ASC,
        j.createdAt DESC
      """)
  List<SummaryJob> findByPatientIdOrderedForReview(
      @Param("patientId") UUID patientId,
      Pageable pageable);

  @Query("""
      SELECT j FROM SummaryJob j
      WHERE (j.status = 'QUEUED' AND j.queuedAt < :queuedCutoff)
         OR (j.status = 'PROCESSING' AND j.attemptStartedAt < :processingCutoff)
      """)
  List<SummaryJob> findExpiredJobs(
      @Param("queuedCutoff") Instant queuedCutoff,
      @Param("processingCutoff") Instant processingCutoff);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("""
      UPDATE SummaryJob j
      SET j.status = 'PROCESSING',
          j.attemptCount = j.attemptCount + 1,
          j.attemptStartedAt = :now,
          j.updatedAt = :now,
          j.version = j.version + 1
      WHERE j.id = :id
        AND j.version = :expectedVersion
        AND j.status IN ('QUEUED', 'PROCESSING')
        AND j.attemptCount < 2
      """)
  int claimForProcessing(
      @Param("id") UUID id,
      @Param("expectedVersion") long expectedVersion,
      @Param("now") Instant now);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("""
      UPDATE SummaryJob j
      SET j.status = 'READY_FOR_REVIEW',
          j.aiUrgencySuggestion = :urgency,
          j.reviewPriority = :reviewPriority,
          j.resultJson = :resultJson,
          j.model = :model,
          j.latencyMs = :latencyMs,
          j.lastError = NULL,
          j.updatedAt = :now,
          j.version = j.version + 1
      WHERE j.id = :id
        AND j.version = :expectedVersion
        AND j.status = 'PROCESSING'
      """)
  int markReadyForReview(
      @Param("id") UUID id,
      @Param("expectedVersion") long expectedVersion,
      @Param("urgency") String urgency,
      @Param("reviewPriority") String reviewPriority,
      @Param("resultJson") String resultJson,
      @Param("model") String model,
      @Param("latencyMs") long latencyMs,
      @Param("now") Instant now);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("""
      UPDATE SummaryJob j
      SET j.status = 'QUEUED',
          j.queuedAt = :now,
          j.lastError = :lastError,
          j.updatedAt = :now,
          j.version = j.version + 1
      WHERE j.id = :id
        AND j.version = :expectedVersion
        AND j.status = 'PROCESSING'
        AND j.attemptCount < 2
      """)
  int markRetryQueued(
      @Param("id") UUID id,
      @Param("expectedVersion") long expectedVersion,
      @Param("lastError") String lastError,
      @Param("now") Instant now);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("""
      UPDATE SummaryJob j
      SET j.status = :newStatus,
          j.reviewPriority = 'NEEDS_URGENT_HUMAN_REVIEW',
          j.lastError = :lastError,
          j.updatedAt = :now,
          j.version = j.version + 1
      WHERE j.id = :id
        AND j.version = :expectedVersion
        AND j.status = :expectedStatus
      """)
  int markTerminalFailure(
      @Param("id") UUID id,
      @Param("expectedVersion") long expectedVersion,
      @Param("expectedStatus") String expectedStatus,
      @Param("newStatus") String newStatus,
      @Param("lastError") String lastError,
      @Param("now") Instant now);
}

package com.pm.analyticsservice.ai;

/**
 * Human review is always required.
 * - Suspicious-flagged, URGENT, FAILED, and DLT_FAILED jobs -> NEEDS_URGENT_HUMAN_REVIEW
 * - Non-suspicious QUEUED / PROCESSING jobs -> NOT_YET_ASSESSED (never ROUTINE's lower priority)
 * - Non-suspicious READY_FOR_REVIEW ROUTINE jobs -> HUMAN_REVIEW_REQUIRED
 */
public final class ReviewPriority {

  public static final String NEEDS_URGENT_HUMAN_REVIEW = "NEEDS_URGENT_HUMAN_REVIEW";
  public static final String NOT_YET_ASSESSED = "NOT_YET_ASSESSED";
  public static final String HUMAN_REVIEW_REQUIRED = "HUMAN_REVIEW_REQUIRED";

  private ReviewPriority() {
  }

  public static String resolve(String status, String aiUrgencySuggestion, boolean suspiciousDetected) {
    if (suspiciousDetected
        || "URGENT".equals(aiUrgencySuggestion)
        || "FAILED".equals(status)
        || "DLT_FAILED".equals(status)) {
      return NEEDS_URGENT_HUMAN_REVIEW;
    }
    if ("QUEUED".equals(status) || "PROCESSING".equals(status)) {
      return NOT_YET_ASSESSED;
    }
    return HUMAN_REVIEW_REQUIRED;
  }
}

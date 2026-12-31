/**
 * Maps raw job status / priority enums into honest plain-English UI state.
 * - QUEUED / PROCESSING (non-suspicious): "Not yet assessed", "Analysing…"
 * - FAILED / DLT_FAILED: urgent + explicitly states no AI assessment exists
 * - READY_FOR_REVIEW ROUTINE: never uses reassuring words like safe/cleared
 *
 * @param {{ status: string, reviewPriority: string, aiUrgencySuggestion: string | null, suspiciousInstructionDetected: boolean }} job
 */
export function getJobDisplayState(job) {
  const isPending = job.status === "QUEUED" || job.status === "PROCESSING";
  const isFailed = job.status === "FAILED" || job.status === "DLT_FAILED";

  const statusLabel =
    job.status === "QUEUED"
      ? "Queued"
      : job.status === "PROCESSING"
        ? "Analysing"
        : job.status === "READY_FOR_REVIEW"
          ? "Ready for review"
          : job.status === "DLT_FAILED"
            ? "Failed (moved to dead-letter queue)"
            : job.status === "FAILED"
              ? "Failed (expired)"
              : "Unknown status";

  if (isFailed) {
    return {
      tone: "urgent",
      statusLabel,
      priorityLabel: "Urgent human review needed",
      aiSuggestionLabel: "No AI assessment available",
      emptyBulletsText: "No AI assessment available — review the note manually.",
      emptyRedFlagsText: "No AI assessment available — review the note manually.",
    };
  }

  if (isPending) {
    const urgentFlag =
      job.suspiciousInstructionDetected ||
      job.reviewPriority === "NEEDS_URGENT_HUMAN_REVIEW";
    return {
      tone: urgentFlag ? "urgent" : "pending",
      statusLabel,
      priorityLabel: urgentFlag ? "Urgent human review needed" : "Not yet assessed",
      aiSuggestionLabel: "Not yet assessed",
      emptyBulletsText: "Analysing…",
      emptyRedFlagsText: "Analysing…",
    };
  }

  const isUrgent =
    job.suspiciousInstructionDetected ||
    job.reviewPriority === "NEEDS_URGENT_HUMAN_REVIEW" ||
    job.aiUrgencySuggestion === "URGENT";

  return {
    tone: isUrgent ? "urgent" : "review",
    statusLabel,
    priorityLabel: isUrgent ? "Urgent human review needed" : "Human review required",
    aiSuggestionLabel:
      job.aiUrgencySuggestion === "URGENT"
        ? "Urgent (AI suggestion)"
        : job.aiUrgencySuggestion === "ROUTINE"
          ? "Routine (AI suggestion)"
          : "Not yet assessed",
    emptyBulletsText: "No bullets produced.",
    emptyRedFlagsText: "None extracted by model",
  };
}

/**
 * Formats an ISO timestamp as a short relative label (e.g. "just now", "4m ago").
 * @param {string} isoString
 * @param {number} [nowMs]
 */
export function formatRelativeTime(isoString, nowMs = Date.now()) {
  const thenMs = new Date(isoString).getTime();
  if (Number.isNaN(thenMs)) return "unknown time";
  const diffSec = Math.max(0, Math.floor((nowMs - thenMs) / 1000));
  if (diffSec < 60) return "just now";
  const diffMin = Math.floor(diffSec / 60);
  if (diffMin < 60) return `${diffMin}m ago`;
  const diffHr = Math.floor(diffMin / 60);
  if (diffHr < 24) return `${diffHr}h ago`;
  const diffDays = Math.floor(diffHr / 24);
  return `${diffDays}d ago`;
}

/**
 * Splits noteText into plain and highlighted segments matching sourceQuote
 * with case- and whitespace-normalized matching (safe React rendering, no HTML injection).
 * @param {string} noteText
 * @param {string | null | undefined} sourceQuote
 * @returns {Array<{ text: string, highlighted: boolean }>}
 */
export function splitNoteByQuote(noteText, sourceQuote) {
  if (!noteText) return [];
  if (!sourceQuote || !sourceQuote.trim()) {
    return [{ text: noteText, highlighted: false }];
  }
  const tokens = sourceQuote.trim().split(/\s+/).map((t) =>
    t.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")
  );
  const pattern = new RegExp(tokens.join("\\s+"), "i");
  const match = pattern.exec(noteText);
  if (!match || match.index === undefined) {
    return [{ text: noteText, highlighted: false }];
  }
  const start = match.index;
  const end = start + match[0].length;
  const segments = [];
  if (start > 0) segments.push({ text: noteText.slice(0, start), highlighted: false });
  segments.push({ text: noteText.slice(start, end), highlighted: true });
  if (end < noteText.length) segments.push({ text: noteText.slice(end), highlighted: false });
  return segments;
}

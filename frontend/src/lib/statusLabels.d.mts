export interface JobDisplayState {
  tone: "urgent" | "pending" | "review";
  statusLabel: string;
  priorityLabel: string;
  aiSuggestionLabel: string;
  emptyBulletsText: string;
  emptyRedFlagsText: string;
}

export interface TextSegment {
  text: string;
  highlighted: boolean;
}

export function getJobDisplayState(job: {
  status: string;
  reviewPriority: string;
  aiUrgencySuggestion: string | null;
  suspiciousInstructionDetected: boolean;
}): JobDisplayState;

export function formatRelativeTime(isoString: string, nowMs?: number): string;

export function splitNoteByQuote(
  noteText: string,
  sourceQuote: string | null | undefined
): TextSegment[];

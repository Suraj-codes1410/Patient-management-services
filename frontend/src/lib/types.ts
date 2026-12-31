export interface PatientSummary {
  id: string;
  name: string;
  email: string;
  billingAccountId?: string | null;
}

export interface BulletItem {
  summary: string;
  sourceQuote: string;
  quoteFound: boolean;
}

export interface RedFlagItem {
  flag: string;
  sourceQuote: string;
  quoteFound: boolean;
}

export type JobStatus =
  | "QUEUED"
  | "PROCESSING"
  | "READY_FOR_REVIEW"
  | "DLT_FAILED"
  | "FAILED";

export type ReviewPriority =
  | "NEEDS_URGENT_HUMAN_REVIEW"
  | "NOT_YET_ASSESSED"
  | "HUMAN_REVIEW_REQUIRED";

export interface SummaryListItem {
  jobId: string;
  patientId: string;
  traceId: string;
  notePreview: string;
  status: JobStatus;
  reviewPriority: ReviewPriority;
  aiUrgencySuggestion: "URGENT" | "ROUTINE" | null;
  humanReviewRequired: boolean;
  suspiciousInstructionDetected: boolean;
  attemptCount: number;
  createdAt: string;
  updatedAt: string;
}

export interface SummaryDetail {
  jobId: string;
  patientId: string;
  traceId: string;
  noteText: string;
  status: JobStatus;
  attemptCount: number;
  reviewPriority: ReviewPriority;
  aiUrgencySuggestion: "URGENT" | "ROUTINE" | null;
  humanReviewRequired: boolean;
  suspiciousInstructionDetected: boolean;
  suspiciousSignals: string[];
  bullets: BulletItem[];
  redFlags: RedFlagItem[];
  model: string | null;
  latencyMs: number | null;
  lastError: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface TraceHop {
  jobId: string | null;
  patientId: string | null;
  service: string;
  hop: string;
  status: string;
  durationMs: number;
  createdAt: string;
}

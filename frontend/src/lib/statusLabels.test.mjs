import assert from "node:assert/strict";
import test from "node:test";
import {
  formatRelativeTime,
  getJobDisplayState,
  splitNoteByQuote,
} from "./statusLabels.mjs";

test("QUEUED and PROCESSING jobs show Not yet assessed and Analysing, never lower priority", () => {
  for (const status of ["QUEUED", "PROCESSING"]) {
    const state = getJobDisplayState({
      status,
      reviewPriority: "NOT_YET_ASSESSED",
      aiUrgencySuggestion: null,
      suspiciousInstructionDetected: false,
    });
    assert.equal(state.priorityLabel, "Not yet assessed");
    assert.equal(state.aiSuggestionLabel, "Not yet assessed");
    assert.equal(state.emptyBulletsText, "Analysing…");
    assert.equal(state.emptyRedFlagsText, "Analysing…");
    assert.equal(state.tone, "pending");
  }
});

test("suspicious QUEUED/PROCESSING job escalates priority while keeping Analysing text", () => {
  const state = getJobDisplayState({
    status: "PROCESSING",
    reviewPriority: "NEEDS_URGENT_HUMAN_REVIEW",
    aiUrgencySuggestion: null,
    suspiciousInstructionDetected: true,
  });
  assert.equal(state.priorityLabel, "Urgent human review needed");
  assert.equal(state.aiSuggestionLabel, "Not yet assessed");
  assert.equal(state.emptyRedFlagsText, "Analysing…");
  assert.equal(state.tone, "urgent");
});

test("FAILED and DLT_FAILED jobs show urgent and state no AI assessment exists", () => {
  for (const status of ["FAILED", "DLT_FAILED"]) {
    const state = getJobDisplayState({
      status,
      reviewPriority: "NEEDS_URGENT_HUMAN_REVIEW",
      aiUrgencySuggestion: null,
      suspiciousInstructionDetected: false,
    });
    assert.equal(state.priorityLabel, "Urgent human review needed");
    assert.equal(state.tone, "urgent");
    assert.match(state.aiSuggestionLabel, /No AI assessment/i);
    assert.match(state.emptyBulletsText, /No AI assessment/i);
    assert.match(state.emptyRedFlagsText, /No AI assessment/i);
    assert.doesNotMatch(state.statusLabel, /DLT_FAILED|^FAILED$/);
  }
});

test("READY_FOR_REVIEW ROUTINE never uses reassuring words", () => {
  const state = getJobDisplayState({
    status: "READY_FOR_REVIEW",
    reviewPriority: "HUMAN_REVIEW_REQUIRED",
    aiUrgencySuggestion: "ROUTINE",
    suspiciousInstructionDetected: false,
  });
  assert.equal(state.priorityLabel, "Human review required");
  assert.equal(state.aiSuggestionLabel, "Routine (AI suggestion)");
  assert.equal(state.statusLabel, "Ready for review");
  assert.equal(state.emptyRedFlagsText, "None extracted by model");
  assert.doesNotMatch(state.priorityLabel, /safe|clear|low risk/i);
});

test("formatRelativeTime returns concise human labels", () => {
  const now = Date.parse("2026-12-31T10:00:00Z");
  assert.equal(formatRelativeTime("2026-12-31T09:59:30Z", now), "just now");
  assert.equal(formatRelativeTime("2026-12-31T09:55:00Z", now), "5m ago");
  assert.equal(formatRelativeTime("2026-12-31T07:00:00Z", now), "3h ago");
  assert.equal(formatRelativeTime("2026-12-29T10:00:00Z", now), "2d ago");
});

test("splitNoteByQuote highlights whitespace-normalized quote and handles misses", () => {
  const note = "Patient has severe   calf\nswelling and tenderness.";
  const hit = splitNoteByQuote(note, "SEVERE CALF SWELLING");
  assert.equal(hit.length, 3);
  assert.equal(hit[1].highlighted, true);
  assert.equal(hit[1].text, "severe   calf\nswelling");

  const miss = splitNoteByQuote(note, "not in note");
  assert.deepEqual(miss, [{ text: note, highlighted: false }]);
});

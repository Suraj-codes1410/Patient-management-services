import assert from "node:assert/strict";
import test from "node:test";
import { parseSseChunk } from "./sseParser.mjs";

test("handles SSE event split across multiple TCP chunks", () => {
  const part1 = parseSseChunk("", 'event: summary\ndata: {"status":"QUE');
  assert.deepEqual(part1.events, []);

  const part2 = parseSseChunk(part1.remainder, 'UED"}\n\n');
  assert.deepEqual(part2.events, ['{"status":"QUEUED"}']);
  assert.equal(part2.remainder, "");
});

test("extracts multiple events and ignores comment heartbeats", () => {
  const chunk =
    ': ping\n\ndata: {"status":"PROCESSING"}\n\nevent: summary\ndata: {"status":"READY_FOR_REVIEW"}\n\n';
  const result = parseSseChunk("", chunk);
  assert.deepEqual(result.events, [
    '{"status":"PROCESSING"}',
    '{"status":"READY_FOR_REVIEW"}',
  ]);
});

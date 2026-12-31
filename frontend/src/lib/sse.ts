import { API_BASE_URL } from "./api";
import { parseSseChunk } from "./sseParser.mjs";
import type { SummaryDetail } from "./types";

export { parseSseChunk };

export async function streamSummaryJob(
  jobId: string,
  token: string,
  onUpdate: (detail: SummaryDetail) => void,
  signal: AbortSignal
): Promise<void> {
  // Uses fetch() + ReadableStream so Authorization: Bearer stays out of URLs/logs.
  const response = await fetch(`${API_BASE_URL}/api/summaries/${jobId}/stream`, {
    method: "GET",
    headers: {
      Authorization: `Bearer ${token}`,
      Accept: "text/event-stream",
    },
    signal,
    cache: "no-store",
  });

  if (!response.ok) {
    throw new Error(`SSE stream failed with HTTP ${response.status}`);
  }
  if (!response.body) {
    throw new Error("SSE stream returned no readable body");
  }

  const reader = response.body.getReader();
  const decoder = new TextDecoder("utf-8");
  let buffer = "";

  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    const chunk = decoder.decode(value, { stream: true });
    const parsed = parseSseChunk(buffer, chunk);
    buffer = parsed.remainder;
    for (const raw of parsed.events) {
      onUpdate(JSON.parse(raw) as SummaryDetail);
    }
  }
}

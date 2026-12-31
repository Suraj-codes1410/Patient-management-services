/**
 * Parses SSE frames split arbitrarily across TCP chunks.
 * Ignores comment lines (`: ...`) and collects only `data:` payloads.
 * @param {string} buffer
 * @param {string} chunk
 * @returns {{ events: string[], remainder: string }}
 */
export function parseSseChunk(buffer, chunk) {
  const combined = (buffer + chunk).replace(/\r\n/g, "\n");
  const blocks = combined.split("\n\n");
  const remainder = blocks.pop() ?? "";
  const events = [];

  for (const block of blocks) {
    const dataLines = [];
    for (const line of block.split("\n")) {
      if (line.startsWith(":") || !line.trim()) continue;
      if (line.startsWith("data:")) {
        dataLines.push(line.slice(5).trimStart());
      }
    }
    if (dataLines.length > 0) {
      events.push(dataLines.join("\n"));
    }
  }
  return { events, remainder };
}

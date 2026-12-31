export interface ParseSseResult {
  events: string[];
  remainder: string;
}

export function parseSseChunk(buffer: string, chunk: string): ParseSseResult;

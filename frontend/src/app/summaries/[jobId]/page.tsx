"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { useParams, useRouter } from "next/navigation";
import {
  AlertTriangle,
  ArrowLeft,
  CheckCircle2,
  Clock,
  Loader2,
  ShieldAlert,
  XCircle,
} from "lucide-react";
import { apiFetch, getToken } from "@/lib/api";
import { streamSummaryJob } from "@/lib/sse";
import { getJobDisplayState, splitNoteByQuote } from "@/lib/statusLabels.mjs";
import type { SummaryDetail, TraceHop } from "@/lib/types";

function QuoteBadge({ found }: { found: boolean }) {
  return found ? (
    <span className="inline-flex items-center gap-1 rounded-full border border-emerald-700 bg-emerald-950/70 px-2 py-0.5 text-[11px] font-medium text-emerald-300">
      <CheckCircle2 className="h-3 w-3" /> Quote found
    </span>
  ) : (
    <span className="inline-flex items-center gap-1 rounded-full border border-red-700 bg-red-950/70 px-2 py-0.5 text-[11px] font-medium text-red-300">
      <XCircle className="h-3 w-3" /> Quote not found
    </span>
  );
}

function formatHopLabel(service: string, hop: string): string {
  const map: Record<string, string> = {
    gateway_auth_validate: "JWT verified & request routed",
    summary_enqueued: "Job saved & queued via outbox",
    ai_attempt_1: "Attempt 1 started",
    ai_attempt_2: "Attempt 2 started",
    ai_retry_queued: "Retry scheduled",
    ai_complete: "Summary completed",
    ai_dlt: "Moved to dead-letter queue",
    ai_sweeper_expired: "Expired by recovery sweeper",
  };
  return `${service} → ${map[hop] ?? hop.replaceAll("_", " ")}`;
}

export default function SummaryDetailPage() {
  const params = useParams<{ jobId: string }>();
  const router = useRouter();
  const jobId = params.jobId;

  const [detail, setDetail] = useState<SummaryDetail | null>(null);
  const [trace, setTrace] = useState<TraceHop[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [selectedQuote, setSelectedQuote] = useState<string | null>(null);
  const [elapsedSec, setElapsedSec] = useState(0);

  useEffect(() => {
    const token = getToken();
    if (!token) {
      router.replace("/login");
      return;
    }

    const controller = new AbortController();
    apiFetch<SummaryDetail>(`/api/summaries/${jobId}`)
      .then((initial) => {
        setDetail(initial);
        const terminal = ["READY_FOR_REVIEW", "DLT_FAILED", "FAILED"].includes(initial.status);
        if (!terminal) {
          streamSummaryJob(jobId, token, setDetail, controller.signal).catch(() => {
            // Stream closed or aborted cleanly
          });
        }
      })
      .catch((err) => setError(err instanceof Error ? err.message : "Failed to load job"));

    return () => controller.abort();
  }, [jobId, router]);

  useEffect(() => {
    if (!detail?.traceId) return;
    apiFetch<TraceHop[]>(`/api/traces/${detail.traceId}`)
      .then(setTrace)
      .catch(() => setTrace([]));
  }, [detail?.traceId, detail?.status, detail?.attemptCount]);

  useEffect(() => {
    if (!detail) return;
    const isPending = detail.status === "QUEUED" || detail.status === "PROCESSING";
    if (!isPending) return;

    const startMs = new Date(detail.createdAt).getTime();
    const update = () => {
      setElapsedSec(Math.max(0, Math.floor((Date.now() - startMs) / 1000)));
    };
    update();
    const timer = window.setInterval(update, 1000);
    return () => window.clearInterval(timer);
  }, [detail]);

  if (error) {
    return (
      <main className="mx-auto max-w-4xl px-6 py-10">
        <Link href="/summaries" className="text-xs text-blue-400 hover:underline">
          ← Back to summaries
        </Link>
        <div className="mt-4 rounded-lg border border-red-800 bg-red-950/60 p-4 text-sm text-red-300">
          {error}
        </div>
      </main>
    );
  }

  if (!detail) {
    return (
      <main className="mx-auto max-w-4xl px-6 py-10 text-sm text-slate-400">
        Loading summary…
      </main>
    );
  }

  const display = getJobDisplayState(detail);
  const isPending = detail.status === "QUEUED" || detail.status === "PROCESSING";
  const isFailed = detail.status === "FAILED" || detail.status === "DLT_FAILED";
  const noteSegments = splitNoteByQuote(detail.noteText, selectedQuote);

  const bannerClasses =
    display.tone === "urgent"
      ? "rounded-xl border border-red-700 bg-red-950/50 p-4 text-sm text-red-200"
      : display.tone === "pending"
        ? "rounded-xl border border-slate-600 bg-slate-800/60 p-4 text-sm text-slate-100"
        : "rounded-xl border border-amber-700 bg-amber-950/40 p-4 text-sm text-amber-200";

  function toggleQuote(quote: string) {
    setSelectedQuote((prev) => (prev === quote ? null : quote));
  }

  return (
    <main className="mx-auto max-w-4xl space-y-5 px-6 py-8">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <Link
          href="/summaries"
          className="inline-flex items-center gap-1.5 text-xs text-slate-400 hover:text-white"
        >
          <ArrowLeft className="h-3.5 w-3.5" /> Back to summaries
        </Link>
        <div className="flex items-center gap-3 text-xs">
          {isPending ? (
            <span className="inline-flex items-center gap-1.5 rounded-full bg-blue-950/70 px-3 py-1 text-blue-200 border border-blue-800">
              <Loader2 className="h-3.5 w-3.5 animate-spin" />
              {display.statusLabel} · {elapsedSec}s elapsed
            </span>
          ) : (
            <span className="rounded-full bg-slate-800 px-3 py-1 text-slate-200">
              {display.statusLabel}
            </span>
          )}
          <span className="text-slate-500">Attempt {detail.attemptCount} of 2</span>
          {!isPending && detail.latencyMs != null && (
            <span className="text-slate-400">
              {(detail.latencyMs / 1000).toFixed(1)}s
            </span>
          )}
        </div>
      </div>

      {/* 1. Priority & AI suggestion */}
      <section className={bannerClasses}>
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2 font-semibold">
            <AlertTriangle className="h-4 w-4" />
            {display.priorityLabel}
          </div>
          <span className="rounded-full border border-current/25 bg-black/20 px-2.5 py-0.5 text-xs font-medium">
            AI suggestion: {display.aiSuggestionLabel}
          </span>
        </div>
        <p className="mt-1.5 text-xs opacity-90">
          {isFailed
            ? "No AI assessment exists for this job. Please review the clinical note manually."
            : "Human review is always required. AI suggestions (including routine) do not rule out urgent illness, summaries may omit details, and prompt injection is unsolved."}
        </p>
      </section>

      {detail.suspiciousInstructionDetected && (
        <div className="rounded-xl border border-orange-700 bg-orange-950/50 p-4 text-xs text-orange-200">
          <div className="flex items-center gap-2 font-semibold">
            <ShieldAlert className="h-4 w-4" />
            Suspicious instruction-like text detected (note kept intact for review)
          </div>
          <p className="mt-1 text-[11px] text-orange-300">
            Signals: {detail.suspiciousSignals.map((s) => s.replaceAll("_", " ")).join(", ")}
          </p>
        </div>
      )}

      {detail.lastError && (
        <div className="rounded-lg border border-red-800 bg-red-950/40 px-4 py-2 text-xs text-red-300">
          Failure reason: {detail.lastError}
        </div>
      )}

      {/* 2. Red flags */}
      <section className="rounded-xl border border-slate-800 bg-slate-900/70 p-5">
        <div className="flex items-center justify-between">
          <h2 className="text-xs font-semibold uppercase tracking-wider text-slate-400">
            Active Red Flags
          </h2>
          {detail.redFlags.length > 0 && (
            <span className="text-[11px] text-slate-500">Click an item to highlight its quote below</span>
          )}
        </div>
        {detail.redFlags.length === 0 ? (
          <p className="mt-3 text-xs text-slate-400">{display.emptyRedFlagsText}</p>
        ) : (
          <ul className="mt-3 space-y-2.5">
            {detail.redFlags.map((rf, i) => {
              const active = selectedQuote === rf.sourceQuote;
              return (
                <li key={i}>
                  <button
                    type="button"
                    onClick={() => toggleQuote(rf.sourceQuote)}
                    className={`w-full rounded-lg border p-3 text-left text-xs transition ${
                      active
                        ? "border-amber-400 bg-red-950/50"
                        : "border-red-900/60 bg-slate-950 hover:border-red-600"
                    }`}
                  >
                    <div className="font-medium text-red-200">{rf.flag}</div>
                    <div className="mt-1.5 flex flex-wrap items-center gap-2">
                      <QuoteBadge found={rf.quoteFound} />
                      <span className="italic text-slate-400">&ldquo;{rf.sourceQuote}&rdquo;</span>
                    </div>
                  </button>
                </li>
              );
            })}
          </ul>
        )}
      </section>

      {/* 3. Summary bullets */}
      <section className="rounded-xl border border-slate-800 bg-slate-900/70 p-5">
        <div className="flex items-center justify-between">
          <h2 className="text-xs font-semibold uppercase tracking-wider text-slate-400">
            Summary Bullets
          </h2>
          {detail.bullets.length > 0 && (
            <span className="text-[11px] text-slate-500">Click a bullet to highlight its quote below</span>
          )}
        </div>
        {detail.bullets.length === 0 ? (
          <p className="mt-3 text-xs text-slate-400">{display.emptyBulletsText}</p>
        ) : (
          <ul className="mt-3 space-y-2.5">
            {detail.bullets.map((b, i) => {
              const active = selectedQuote === b.sourceQuote;
              return (
                <li key={i}>
                  <button
                    type="button"
                    onClick={() => toggleQuote(b.sourceQuote)}
                    className={`w-full rounded-lg border p-3 text-left text-xs transition ${
                      active
                        ? "border-blue-400 bg-blue-950/40"
                        : "border-slate-800 bg-slate-950 hover:border-slate-600"
                    }`}
                  >
                    <div className="font-medium text-white">{b.summary}</div>
                    <div className="mt-1.5 flex flex-wrap items-center gap-2">
                      <QuoteBadge found={b.quoteFound} />
                      <span className="italic text-slate-400">&ldquo;{b.sourceQuote}&rdquo;</span>
                    </div>
                  </button>
                </li>
              );
            })}
          </ul>
        )}
      </section>

      {/* 4. Original note (with quote highlighting) */}
      <section className="rounded-xl border border-slate-800 bg-slate-900/70 p-5">
        <div className="flex items-center justify-between">
          <h2 className="text-xs font-semibold uppercase tracking-wider text-slate-400">
            Original Clinical Note (verbatim)
          </h2>
          {selectedQuote && (
            <button
              type="button"
              onClick={() => setSelectedQuote(null)}
              className="text-[11px] text-blue-400 hover:underline"
            >
              Clear highlight
            </button>
          )}
        </div>
        <p className="mt-2 whitespace-pre-wrap rounded-lg bg-slate-950 p-3 text-sm leading-relaxed text-slate-200">
          {noteSegments.map((seg, idx) =>
            seg.highlighted ? (
              <mark
                key={idx}
                className="rounded bg-amber-300/90 px-0.5 text-slate-950"
              >
                {seg.text}
              </mark>
            ) : (
              <span key={idx}>{seg.text}</span>
            )
          )}
        </p>
      </section>

      {/* 5. Trace timeline */}
      <section className="rounded-xl border border-slate-800 bg-slate-900/70 p-5">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 className="flex items-center gap-2 text-xs font-semibold uppercase tracking-wider text-slate-400">
            <Clock className="h-3.5 w-3.5" /> Request Trace Timeline (metadata only)
          </h2>
          <span className="font-mono text-[11px] text-slate-500">Trace ID: {detail.traceId}</span>
        </div>

        {trace.length === 0 ? (
          <p className="mt-3 text-xs text-slate-500">No trace steps recorded yet.</p>
        ) : (
          <ol className="mt-4 space-y-2 border-l border-slate-700 pl-4">
            {trace.map((hop, idx) => (
              <li key={idx} className="flex items-center justify-between text-xs">
                <span className="text-slate-200">{formatHopLabel(hop.service, hop.hop)}</span>
                <span className="font-mono text-[11px] text-slate-400">{hop.durationMs} ms</span>
              </li>
            ))}
          </ol>
        )}
      </section>

      <footer className="flex justify-between text-[11px] text-slate-500">
        <span>Model: {detail.model ?? "—"}</span>
        <span>
          Inference latency: {detail.latencyMs != null ? `${detail.latencyMs} ms` : "Pending"}
        </span>
      </footer>
    </main>
  );
}

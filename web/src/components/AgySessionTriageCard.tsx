// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { Archive, ChevronDown, ChevronRight, Pin, Send, Square, Volume2, VolumeX } from "lucide-react";
import type { FleetSessionItem } from "../lib/agyFleetTypes";

interface AgySessionTriageCardProps {
  session: FleetSessionItem;
  childrenSessions?: ReadonlyArray<FleetSessionItem>;
  onAnswerOption: (session: FleetSessionItem, optionIndex: number, label: string) => void;
  onApprove: (session: FleetSessionItem, approve: boolean) => void;
  onLifecycle: (
    session: FleetSessionItem,
    action: "pin" | "unpin" | "archive" | "unarchive" | "mute" | "unmute" | "cancel" | "handoff",
  ) => void;
}

const ACCENT_BORDER: Record<FleetSessionItem["triage_state"], string> = {
  needs_input: "border-l-amber-500",
  waiting_approval: "border-l-amber-500",
  blocked_quota: "border-l-red-500",
  error: "border-l-red-500",
  running: "border-l-accent",
  done: "border-l-emerald-500",
  idle: "border-l-border",
  archived: "border-l-border",
};

export function AgySessionTriageCard({
  session,
  childrenSessions = [],
  onAnswerOption,
  onApprove,
  onLifecycle,
}: AgySessionTriageCardProps) {
  const [expanded, setExpanded] = useState(false);
  const steps = session.steps ?? [];
  const doneSteps = steps.filter((st) => st.status === "done" || st.status === "skipped").length;
  const activeStep = steps.find((st) => st.status === "in_progress") ?? steps.find((st) => st.status === "pending");
  const pct = steps.length > 0 ? Math.round((doneSteps / steps.length) * 100) : 0;
  const q = session.pending_question;
  const hasChildren = childrenSessions.length > 0 || session.child_session_ids.length > 0;
  const isApproval = q?.kind === "plan_approval" || q?.kind === "permission";

  return (
    <div
      className={`mb-2 space-y-2 rounded-xl border border-border border-l-4 ${ACCENT_BORDER[session.triage_state]} bg-surface p-4`}
    >
      <div className="flex items-start justify-between gap-2">
        <div className="min-w-0 flex-1 space-y-1">
          <div className="flex flex-wrap items-center gap-1.5">
            <h3 className="truncate text-sm font-semibold text-text">
              {session.pinned ? "★ " : ""}
              {session.title}
            </h3>
            <span className="rounded-md bg-surface-2 px-1.5 py-0.5 text-[10px] font-semibold uppercase tracking-wide text-text-muted">
              {session.source}
            </span>
            {session.node_name && (
              <span className="rounded-md bg-surface-2 px-1.5 py-0.5 text-[10px] text-text-muted">
                {session.node_name}
              </span>
            )}
            <span className="rounded-md bg-surface-2 px-1.5 py-0.5 text-[10px] text-text-muted">
              {session.summary_source === "omniroute_cached" ? "Cached AI" : "Local"}
            </span>
            {typeof session.context_pct === "number" && (
              <span className="rounded-md bg-surface-2 px-1.5 py-0.5 text-[10px] tabular-nums text-text-muted">
                {Math.round(session.context_pct)}% ctx
              </span>
            )}
          </div>
          {session.summary_1l && (
            <p className="line-clamp-2 text-xs text-text-muted">{session.summary_1l}</p>
          )}
        </div>
        {hasChildren && (
          <button
            type="button"
            aria-expanded={expanded}
            aria-label="Toggle subagents"
            onClick={() => setExpanded((v) => !v)}
            className="inline-flex min-h-[44px] min-w-[44px] items-center justify-center gap-0.5 rounded-xl border border-border bg-bg/50 px-2 text-xs tabular-nums text-text focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent"
          >
            {expanded ? <ChevronDown className="h-3.5 w-3.5" /> : <ChevronRight className="h-3.5 w-3.5" />}
            {childrenSessions.length || session.child_session_ids.length}
          </button>
        )}
      </div>

      {steps.length > 0 && (
        <div className="flex items-center gap-2 text-[11px] text-text-muted">
          <div className="h-1.5 w-20 overflow-hidden rounded-full bg-bg">
            <div className="h-full rounded-full bg-accent" style={{ width: `${pct}%` }} />
          </div>
          <span className="tabular-nums font-medium">
            {doneSteps}/{steps.length}
          </span>
          {activeStep && <span className="truncate">{activeStep.title}</span>}
        </div>
      )}

      {q && (
        <div className="space-y-2 rounded-xl border border-amber-500/35 bg-amber-500/10 p-2.5">
          <p className="text-xs font-medium text-text">{q.prompt}</p>
          <div className="flex flex-wrap gap-1.5">
            {q.options.slice(0, 4).map((opt) => (
              <button
                key={opt.index}
                type="button"
                onClick={() => onAnswerOption(session, opt.index, opt.label)}
                className={`min-h-[44px] rounded-xl border px-3 text-xs font-medium focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent ${
                  opt.recommended
                    ? "border-accent bg-accent text-on-accent"
                    : "border-border bg-surface text-text hover:border-accent/50"
                }`}
              >
                {opt.label}
                {opt.recommended ? " ★" : ""}
              </button>
            ))}
            {isApproval && (
              <>
                <button
                  type="button"
                  onClick={() => onApprove(session, true)}
                  className="min-h-[44px] rounded-xl bg-accent px-3 text-xs font-semibold text-on-accent focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent"
                >
                  Approve
                </button>
                <button
                  type="button"
                  onClick={() => onApprove(session, false)}
                  className="min-h-[44px] rounded-xl border border-red-500/40 px-3 text-xs font-semibold text-red-400 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-red-400"
                >
                  Reject
                </button>
              </>
            )}
          </div>
        </div>
      )}

      <div className="flex flex-wrap gap-1.5 pt-1">
        <button
          type="button"
          onClick={() => onLifecycle(session, session.pinned ? "unpin" : "pin")}
          className="inline-flex min-h-[36px] items-center gap-1 rounded-lg border border-border bg-bg/50 px-2.5 text-[11px] text-text hover:border-accent/40 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent"
        >
          <Pin className="h-3 w-3" /> {session.pinned ? "Unpin" : "Pin"}
        </button>
        <button
          type="button"
          onClick={() => onLifecycle(session, session.archived ? "unarchive" : "archive")}
          className="inline-flex min-h-[36px] items-center gap-1 rounded-lg border border-border bg-bg/50 px-2.5 text-[11px] text-text hover:border-accent/40 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent"
        >
          <Archive className="h-3 w-3" /> {session.archived ? "Restore" : "Archive"}
        </button>
        <button
          type="button"
          onClick={() => onLifecycle(session, session.muted ? "unmute" : "mute")}
          className="inline-flex min-h-[36px] items-center gap-1 rounded-lg border border-border bg-bg/50 px-2.5 text-[11px] text-text hover:border-accent/40 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent"
        >
          {session.muted ? <Volume2 className="h-3 w-3" /> : <VolumeX className="h-3 w-3" />}
          {session.muted ? "Unmute" : "Mute"}
        </button>
        {session.triage_state === "running" && (
          <button
            type="button"
            onClick={() => onLifecycle(session, "cancel")}
            className="inline-flex min-h-[36px] items-center gap-1 rounded-lg border border-red-500/40 px-2.5 text-[11px] text-red-400 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-red-400"
          >
            <Square className="h-3 w-3" /> Stop
          </button>
        )}
        <button
          type="button"
          onClick={() => onLifecycle(session, "handoff")}
          className="inline-flex min-h-[36px] items-center gap-1 rounded-lg border border-border bg-bg/50 px-2.5 text-[11px] text-text hover:border-accent/40 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent"
        >
          <Send className="h-3 w-3" /> Handoff
        </button>
      </div>

      {expanded && childrenSessions.length > 0 && (
        <div className="space-y-2 border-t border-border pt-2 pl-3">
          {childrenSessions.map((child) => (
            <AgySessionTriageCard
              key={child.session_id}
              session={child}
              onAnswerOption={onAnswerOption}
              onApprove={onApprove}
              onLifecycle={onLifecycle}
            />
          ))}
        </div>
      )}
    </div>
  );
}

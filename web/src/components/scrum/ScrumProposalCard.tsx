// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { CheckCircle2, Sparkles } from "lucide-react";
import { apiJson } from "../../lib/api";
import type { ScrumTask } from "../../lib/scrumTypes";

interface ScrumProposalCardProps {
  task: ScrumTask;
  onApproved: () => Promise<void>;
}

export function ScrumProposalCard({ task, onApproved }: ScrumProposalCardProps) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const isProposal = task.kind === "proposal" || Boolean(task.design_spec_md) || Boolean(task.complexity_tier);
  if (!isProposal) return null;

  const canApprove = task.kind === "proposal" && ["backlog", "planned", "paused_quota"].includes(task.status);
  const roiPct = typeof task.sanity_score === "number" ? `${Math.round(task.sanity_score * 100)}%` : null;

  const approve = async () => {
    setBusy(true);
    setError("");
    try {
      await apiJson(`/api/scrum/tasks/${encodeURIComponent(task.issue_key || task.task_id)}/approve`, {
        method: "POST",
        body: JSON.stringify({ reviewer: "user", dispatch: true }),
      });
      await onApproved();
    } catch {
      setError("Failed to approve proposal.");
    } finally {
      setBusy(false);
    }
  };

  return (
    <section className="space-y-2 rounded-2xl border border-accent/40 bg-accent-soft/40 p-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap items-center gap-2 text-xs font-semibold text-text">
          <Sparkles className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
          <span>Autopilot Proposal</span>
          {task.complexity_tier && (
            <span className="rounded-full border border-border bg-bg px-2 py-0.5 text-[10px] font-mono text-text-muted">
              {task.complexity_tier}
            </span>
          )}
          {roiPct && (
            <span className="rounded-full border border-ok/40 bg-ok/10 px-2 py-0.5 text-[10px] font-mono text-ok">
              ROI {roiPct}
            </span>
          )}
          {task.autopilot_session_id && (
            <span className="rounded-full border border-border bg-bg px-2 py-0.5 text-[10px] font-mono text-text-muted">
              {task.autopilot_session_id}
            </span>
          )}
        </div>
        {canApprove && (
          <button
            type="button"
            disabled={busy}
            onClick={() => void approve()}
            className="inline-flex items-center gap-1 rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent"
          >
            <CheckCircle2 className="h-3.5 w-3.5" aria-hidden="true" />
            Approve &amp; Queue for Autopilot
          </button>
        )}
      </div>
      {error && <p className="text-xs text-bad">{error}</p>}
      {task.design_spec_md && (
        <pre className="max-h-56 overflow-auto whitespace-pre-wrap rounded-xl border border-border bg-bg p-3 font-mono text-xs text-text">
          {task.design_spec_md}
        </pre>
      )}
    </section>
  );
}

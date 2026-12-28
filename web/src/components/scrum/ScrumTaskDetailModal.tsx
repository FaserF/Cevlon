// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { createPortal } from "react-dom";
import { ExternalLink, GitCommit, MessageSquare, Play, Send, Trash2, X } from "lucide-react";
import { apiJson } from "../../lib/api";
import {
  SCRUM_COLUMNS,
  type ScrumLabelMeta,
  type ScrumStatus,
  type ScrumTask,
} from "../../lib/scrumTypes";

import { ScrumProposalCard } from "./ScrumProposalCard";
interface ScrumTaskDetailModalProps {
  task: ScrumTask;
  labelTaxonomy: Record<string, ScrumLabelMeta>;
  onClose: () => void;
  onUpdated: () => Promise<void>;
}

const CHANNEL_STEPS = [
  { key: "reported", label: "Reported" },
  { key: "dev", label: "Dev" },
  { key: "beta", label: "Beta" },
  { key: "rc", label: "RC" },
  { key: "stable", label: "Stable" },
] as const;

export function ScrumTaskDetailModal({
  task,
  labelTaxonomy,
  onClose,
  onUpdated,
}: ScrumTaskDetailModalProps) {
  const [comment, setComment] = useState("");
  const [visibility, setVisibility] = useState<"internal" | "external">(task.internal_only ? "internal" : "external");
  const [subtask, setSubtask] = useState("");
  const [busy, setBusy] = useState(false);

  const patchTask = async (patch: Record<string, unknown>) => {
    setBusy(true);
    try {
      await apiJson(`/api/scrum/tasks/${encodeURIComponent(task.issue_key || task.task_id)}`, {
        method: "PATCH",
        body: JSON.stringify(patch),
      });
      await onUpdated();
    } finally {
      setBusy(false);
    }
  };

  const addComment = async () => {
    if (!comment.trim()) return;
    setBusy(true);
    try {
      await apiJson(`/api/scrum/tasks/${encodeURIComponent(task.issue_key || task.task_id)}/comments`, {
        method: "POST",
        body: JSON.stringify({
          body: comment.trim(),
          visibility: task.internal_only ? "internal" : visibility,
          kind: "note",
          author: "user",
        }),
      });
      setComment("");
      await onUpdated();
    } finally {
      setBusy(false);
    }
  };

  const addSubtask = async () => {
    if (!subtask.trim()) return;
    setBusy(true);
    try {
      await apiJson(`/api/scrum/tasks/${encodeURIComponent(task.issue_key || task.task_id)}/subtasks`, {
        method: "POST",
        body: JSON.stringify({ prompt: subtask.trim() }),
      });
      setSubtask("");
      await onUpdated();
    } finally {
      setBusy(false);
    }
  };

  const dispatchNow = async () => {
    setBusy(true);
    try {
      await apiJson(`/api/scrum/tasks/${encodeURIComponent(task.issue_key || task.task_id)}/dispatch`, {
        method: "POST",
        body: "{}",
      });
      await onUpdated();
    } finally {
      setBusy(false);
    }
  };

  const deleteTask = async () => {
    setBusy(true);
    try {
      await apiJson(`/api/scrum/tasks/${encodeURIComponent(task.issue_key || task.task_id)}`, {
        method: "DELETE",
      });
      await onUpdated();
      onClose();
    } finally {
      setBusy(false);
    }
  };

  const versionMap: Record<string, string | undefined> = {
    reported: task.reported_version || undefined,
    dev: task.fixed_in_dev_version || undefined,
    beta: task.fixed_in_beta_version || undefined,
    rc: task.fixed_in_rc_version || undefined,
    stable: task.fixed_in_stable_version || undefined,
  };

  const links = task.jump_links || {};

  const modal = (
    <div
      role="dialog"
      aria-modal="true"
      aria-label={`${task.issue_key} ${task.title}`}
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/65 p-4 backdrop-blur-sm"
      onClick={(e) => { if (e.target === e.currentTarget) onClose(); }}
    >
      <div className="max-h-[90vh] w-full max-w-2xl overflow-y-auto rounded-3xl border border-border bg-surface p-5 shadow-2xl space-y-4">
        <div className="flex items-start justify-between gap-3">
          <div className="space-y-1.5">
            <div className="flex flex-wrap items-center gap-2">
              <span className="rounded-lg bg-accent-soft px-2 py-0.5 font-mono text-xs font-bold text-accent-text">
                {task.issue_key || task.task_id}
              </span>
              {task.internal_only && (
                <span className="rounded-full border border-amber-500/40 bg-amber-500/10 px-2 py-0.5 text-[10px] font-semibold uppercase text-amber-300">
                  Internal Only
                </span>
              )}
              {(task.occurrence_count ?? 1) > 1 && (
                <span className="rounded-full border border-border px-2 py-0.5 text-[10px] font-semibold text-text-muted">
                  ×{task.occurrence_count}
                </span>
              )}
            </div>
            <h2 className="text-lg font-semibold text-text">{task.title}</h2>
            <p className="text-xs text-text-muted">
              {task.repo_full_name || "default"} · {task.source || "manual"} · Priority {task.priority}
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close detail modal"
            className="rounded-xl border border-border p-2 text-text-muted hover:text-text"
          >
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>

        <div className="flex flex-wrap gap-1.5">
          {(task.labels || []).map((lbl) => {
            const meta = labelTaxonomy[lbl];
            const color = meta?.color ? `#${meta.color}` : undefined;
            return (
              <span
                key={lbl}
                className="rounded-full border px-2 py-0.5 text-[11px] font-medium text-text"
                style={color ? { borderColor: `${color}80`, backgroundColor: `${color}22` } : undefined}
              >
                {lbl}
              </span>
            );
          })}
        </div>

        <div className="grid grid-cols-2 gap-2 sm:grid-cols-3">
          <select
            aria-label="Task status"
            value={task.status}
            disabled={busy}
            onChange={(e) => void patchTask({ status: e.target.value as ScrumStatus })}
            className="rounded-xl border border-border bg-bg px-3 py-2 text-xs text-text"
          >
            {SCRUM_COLUMNS.map((c) => (
              <option key={c.id} value={c.id}>{c.label}</option>
            ))}
          </select>
          <select
            aria-label="Task priority"
            value={task.priority}
            disabled={busy}
            onChange={(e) => void patchTask({ priority: e.target.value })}
            className="rounded-xl border border-border bg-bg px-3 py-2 text-xs text-text"
          >
            {["P0", "P1", "P2", "P3"].map((p) => (
              <option key={p} value={p}>{p}</option>
            ))}
          </select>
          <div className="flex gap-1.5">
            <button
              type="button"
              disabled={busy}
              onClick={() => void dispatchNow()}
              className="inline-flex flex-1 items-center justify-center gap-1 rounded-xl bg-accent px-3 py-2 text-xs font-semibold text-on-accent"
            >
              <Play className="h-3.5 w-3.5" aria-hidden="true" /> Dispatch
            </button>
            <button
              type="button"
              disabled={busy}
              onClick={() => void deleteTask()}
              aria-label="Delete task"
              className="rounded-xl border border-bad/40 px-2.5 text-bad hover:bg-bad/10"
            >
              <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
            </button>
          </div>
        </div>

        <div className="flex flex-wrap gap-2">
          {links.agy && (
            <a href={links.agy} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg px-2.5 py-1 text-xs text-accent-text hover:border-accent">
              Open in AGY Headless <ExternalLink className="h-3 w-3" aria-hidden="true" />
            </a>
          )}
          {links.sentinel && (
            <a href={links.sentinel} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg px-2.5 py-1 text-xs text-accent-text hover:border-accent">
              Open in HA Sentinel <ExternalLink className="h-3 w-3" aria-hidden="true" />
            </a>
          )}
          {links.github_issue && (
            <a href={links.github_issue} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg px-2.5 py-1 text-xs text-text hover:border-accent">
              GitHub #{task.issue_number} <ExternalLink className="h-3 w-3" aria-hidden="true" />
            </a>
          )}
          {links.github_pr && (
            <a href={links.github_pr} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg px-2.5 py-1 text-xs text-text hover:border-accent">
              PR #{task.pr_number} <ExternalLink className="h-3 w-3" aria-hidden="true" />
            </a>
          )}
          {links.github_release && (
            <a href={links.github_release} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg px-2.5 py-1 text-xs text-ok hover:border-ok">
              Release <ExternalLink className="h-3 w-3" aria-hidden="true" />
            </a>
          )}
        </div>

        <ScrumProposalCard task={task} onApproved={onUpdated} />

        <section className="rounded-2xl border border-border bg-bg/60 p-3 space-y-2">
          <h3 className="text-xs font-semibold text-text">Version Lifecycle</h3>
          <div className="grid grid-cols-5 gap-1.5 text-center">
            {CHANNEL_STEPS.map((step) => {
              const ver = versionMap[step.key];
              return (
                <div
                  key={step.key}
                  className={`rounded-xl border px-2 py-1.5 text-[10px] ${
                    ver ? "border-accent/50 bg-accent-soft text-text" : "border-border text-text-muted"
                  }`}
                >
                  <div className="font-semibold">{step.label}</div>
                  <div className="truncate font-mono">{ver || "—"}</div>
                </div>
              );
            })}
          </div>
        </section>

        <section className="space-y-1.5">
          <h3 className="text-xs font-semibold text-text">Description / Diagnostics</h3>
          <pre className="max-h-48 overflow-auto whitespace-pre-wrap rounded-2xl border border-border bg-bg p-3 font-mono text-xs text-text">
            {task.prompt}
          </pre>
        </section>

        {(task.commits || []).length > 0 && (
          <section className="space-y-1.5">
            <h3 className="flex items-center gap-1.5 text-xs font-semibold text-text">
              <GitCommit className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
              Linked Commits ({task.commits?.length})
            </h3>
            <div className="space-y-1">
              {(task.commits || []).map((c) => (
                <div key={c.sha} className="flex items-center justify-between gap-2 rounded-xl border border-border bg-bg px-3 py-1.5 text-xs">
                  <span className="truncate">
                    <code className="font-mono text-accent-text">{c.sha.slice(0, 7)}</code> {c.message}
                  </span>
                  <span className="shrink-0 text-[10px] uppercase text-text-muted">{c.version || c.branch || c.action}</span>
                </div>
              ))}
            </div>
          </section>
        )}

        <section className="space-y-2">
          <h3 className="text-xs font-semibold text-text">Subtasks ({task.subtasks?.length || 0})</h3>
          {(task.subtasks || []).map((s) => (
            <div key={s.subtask_id} className="rounded-xl border border-border bg-bg px-3 py-1.5 text-xs text-text">
              ↳ {s.prompt} <span className="text-text-muted">({s.status})</span>
            </div>
          ))}
          <div className="flex gap-2">
            <input
              value={subtask}
              onChange={(e) => setSubtask(e.target.value)}
              placeholder="Add subtask…"
              className="flex-1 rounded-xl border border-border bg-bg px-3 py-1.5 text-xs text-text"
            />
            <button type="button" disabled={busy} onClick={() => void addSubtask()} className="rounded-xl border border-border px-3 py-1.5 text-xs font-semibold text-text">
              + Add
            </button>
          </div>
        </section>

        <section className="space-y-2">
          <h3 className="flex items-center gap-1.5 text-xs font-semibold text-text">
            <MessageSquare className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
            Comments ({task.comments?.length || 0})
          </h3>
          <div className="max-h-48 space-y-1.5 overflow-y-auto">
            {(task.comments || []).map((c) => (
              <div key={c.comment_id} className="rounded-xl border border-border bg-bg p-2.5 text-xs space-y-1">
                <div className="flex items-center gap-2 text-[10px] text-text-muted">
                  <span className="rounded border border-border px-1.5 uppercase">{c.visibility === "internal" ? "INT" : "EXT"}</span>
                  <strong className="text-text">{c.author}</strong>
                  <span>{c.kind}</span>
                </div>
                <div className="whitespace-pre-wrap text-text">{c.body}</div>
              </div>
            ))}
          </div>
          <div className="flex gap-2">
            {!task.internal_only && (
              <select
                value={visibility}
                onChange={(e) => setVisibility(e.target.value as "internal" | "external")}
                className="rounded-xl border border-border bg-bg px-2 py-1.5 text-xs text-text"
              >
                <option value="internal">Internal</option>
                <option value="external">External</option>
              </select>
            )}
            <input
              value={comment}
              onChange={(e) => setComment(e.target.value)}
              placeholder={task.internal_only ? "Add internal comment…" : "Add comment…"}
              className="flex-1 rounded-xl border border-border bg-bg px-3 py-1.5 text-xs text-text"
            />
            <button type="button" disabled={busy} onClick={() => void addComment()} className="inline-flex items-center gap-1 rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent">
              <Send className="h-3.5 w-3.5" aria-hidden="true" /> Post
            </button>
          </div>
        </section>
      </div>
    </div>
  );
  return typeof document !== "undefined" ? createPortal(modal, document.body) : modal;
}

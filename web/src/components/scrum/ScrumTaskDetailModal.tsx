// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { createPortal } from "react-dom";
import { ArrowRight, ExternalLink, FlaskConical, GitCommit, MessageSquare, Play, Send, Terminal, Trash2, X } from "lucide-react";
import { apiJson } from "../../lib/api";
import { useDialogA11y } from "../../lib/useDialogA11y";
import { SCRUM_COLUMNS, type ScrumLabelMeta, type ScrumStatus, type ScrumTask } from "../../lib/scrumTypes";
import { ScrumProposalCard } from "./ScrumProposalCard";

interface ScrumTaskDetailModalProps {
  task: ScrumTask;
  labelTaxonomy: Record<string, ScrumLabelMeta>;
  onClose: () => void;
  onUpdated: () => Promise<void>;
}

type DrawerTab = "overview" | "logs" | "pr" | "sandbox" | "notes";
const CHANNEL_STEPS = [
  { key: "reported", label: "Reported" },
  { key: "dev", label: "Dev" },
  { key: "beta", label: "Beta" },
  { key: "rc", label: "RC" },
  { key: "stable", label: "Stable" },
] as const;

export function ScrumTaskDetailModal({ task, labelTaxonomy, onClose, onUpdated }: ScrumTaskDetailModalProps) {
  const [drawerTab, setDrawerTab] = useState<DrawerTab>("overview");
  const [comment, setComment] = useState("");
  const [visibility, setVisibility] = useState<"internal" | "external">(task.internal_only ? "internal" : "external");
  const [subtask, setSubtask] = useState("");
  const [followup, setFollowup] = useState("");
  const [busy, setBusy] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const dialogRef = useDialogA11y({ open: true, onClose });

  const key = encodeURIComponent(task.issue_key || task.task_id);
  const patchTask = async (patch: Record<string, unknown>) => {
    setBusy(true);
    setErrorMsg(null);
    try {
      await apiJson(`/api/scrum/tasks/${key}`, { method: "PATCH", body: JSON.stringify(patch) });
      await onUpdated();
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : "Failed to update task");
    } finally {
      setBusy(false);
    }
  };

  const postAction = async (path: string, body: Record<string, unknown> = {}) => {
    setBusy(true);
    setErrorMsg(null);
    try {
      await apiJson(`/api/scrum/tasks/${key}${path}`, { method: "POST", body: JSON.stringify(body) });
      await onUpdated();
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : "Failed to run action");
    } finally {
      setBusy(false);
    }
  };

  const deleteTask = async () => {
    setBusy(true);
    setErrorMsg(null);
    try {
      await apiJson(`/api/scrum/tasks/${key}`, { method: "DELETE" });
      await onUpdated();
      onClose();
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : "Failed to delete task");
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
  const sbx = task.sandbox_evidence;

  const drawer = (
    <div
      ref={dialogRef}
      role="dialog"
      aria-modal="true"
      aria-label={`${task.issue_key} ${task.title}`}
      className="fixed inset-0 z-50 flex justify-end bg-black/55 backdrop-blur-sm"
      onClick={(e) => { if (e.target === e.currentTarget) onClose(); }}
    >
      <div className="flex h-full w-full max-w-2xl flex-col overflow-hidden border-l border-border bg-surface shadow-2xl">
        <div className="flex items-start justify-between gap-3 border-b border-border p-4">
          <div className="min-w-0 space-y-1">
            <div className="flex flex-wrap items-center gap-1.5">
              <span className="rounded bg-accent-soft px-2 py-0.5 font-mono text-xs font-bold text-accent-text">{task.issue_key || task.task_id}</span>
              {task.internal_only && <span className="rounded-full border border-amber-500/40 bg-amber-500/10 px-2 py-0.5 text-[10px] font-semibold uppercase text-amber-300">Internal Only</span>}
              {(task.paseo_provider || task.resolved_executor) && (
                <span className="rounded-full border border-accent/40 px-2 py-0.5 font-mono text-[10px] text-accent-text">{task.paseo_provider || task.resolved_executor}</span>
              )}
            </div>
            <h2 className="truncate text-base font-semibold text-text">{task.title}</h2>
            <p className="text-[11px] text-text-muted">{task.repo_full_name || "default"} · {task.source || "manual"} · {task.priority}</p>
            {errorMsg && <p role="alert" className="rounded bg-err/15 px-2 py-1 text-[11px] font-medium text-err">{errorMsg}</p>}
          </div>
          <button type="button" onClick={onClose} aria-label="Close drawer" className="rounded-xl border border-border p-2 text-text-muted hover:text-text">
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>

        <div className="flex flex-wrap items-center gap-2 border-b border-border px-4 py-2">
          <select aria-label="Task status" value={task.status} disabled={busy} onChange={(e) => void patchTask({ status: e.target.value as ScrumStatus })} className="rounded-lg border border-border bg-bg px-2.5 py-1.5 text-xs text-text">
            {SCRUM_COLUMNS.map((c) => <option key={c.id} value={c.id}>{c.label}</option>)}
          </select>
          <select aria-label="Task priority" value={task.priority} disabled={busy} onChange={(e) => void patchTask({ priority: e.target.value })} className="rounded-lg border border-border bg-bg px-2.5 py-1.5 text-xs text-text">
            {["P0", "P1", "P2", "P3"].map((p) => <option key={p} value={p}>{p}</option>)}
          </select>
          <select aria-label="Executor override" value={task.executor || "auto"} disabled={busy} onChange={(e) => void patchTask({ executor: e.target.value })} className="rounded-lg border border-border bg-bg px-2.5 py-1.5 text-xs text-text">
            <option value="auto">Auto Route</option>
            <option value="paseo">Paseo (OpenCode/Kilo)</option>
            <option value="agy">AGY Headless</option>
          </select>
          {(task.status === "idea" || task.status === "triage") && (
            <button type="button" disabled={busy} onClick={() => void postAction("/promote", { target_status: "planned" })} className="inline-flex items-center gap-1 rounded-lg border border-accent/50 bg-accent-soft px-2.5 py-1.5 text-xs font-semibold text-accent-text">
              <ArrowRight className="h-3 w-3" /> Promote
            </button>
          )}
          <button type="button" disabled={busy} onClick={() => void postAction("/dispatch")} className="ml-auto inline-flex items-center gap-1 rounded-lg bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent">
            <Play className="h-3.5 w-3.5" aria-hidden="true" /> Dispatch
          </button>
          <button type="button" disabled={busy} onClick={() => void deleteTask()} aria-label="Delete task" className="rounded-lg border border-bad/40 p-1.5 text-bad hover:bg-bad/10">
            <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
          </button>
        </div>

        <div className="flex gap-1 border-b border-border px-4 py-1.5">
          {([
            ["overview", "Overview"],
            ["logs", "Live Logs"],
            ["pr", "Diff & PR"],
            ["sandbox", "Sandbox"],
            ["notes", `Notes (${task.comments?.length || 0})`],
          ] as Array<[DrawerTab, string]>).map(([id, label]) => (
            <button
              key={id}
              type="button"
              onClick={() => setDrawerTab(id)}
              className={`rounded-lg px-2.5 py-1 text-xs font-medium ${drawerTab === id ? "bg-accent-soft text-accent-text" : "text-text-muted hover:text-text"}`}
            >
              {label}
            </button>
          ))}
        </div>

        <div className="flex-1 overflow-y-auto p-4 space-y-4">
          {drawerTab === "overview" && (
            <>
              <div className="flex flex-wrap gap-1.5">
                {(task.labels || []).map((lbl) => {
                  const color = labelTaxonomy[lbl]?.color ? `#${labelTaxonomy[lbl].color}` : undefined;
                  return (
                    <span key={lbl} className="rounded-full border px-2 py-0.5 text-[11px] text-text" style={color ? { borderColor: `${color}80`, backgroundColor: `${color}22` } : undefined}>
                      {lbl}
                    </span>
                  );
                })}
              </div>
              <ScrumProposalCard task={task} onApproved={onUpdated} />
              <div className="flex flex-wrap gap-2">
                {links.agy && <a href={links.agy} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg px-2.5 py-1 text-xs text-accent-text">AGY <ExternalLink className="h-3 w-3" /></a>}
                {links.sentinel && <a href={links.sentinel} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg px-2.5 py-1 text-xs text-accent-text">Sentinel <ExternalLink className="h-3 w-3" /></a>}
                {links.github_issue && <a href={links.github_issue} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg px-2.5 py-1 text-xs text-text">Issue #{task.issue_number} <ExternalLink className="h-3 w-3" /></a>}
                {links.github_pr && <a href={links.github_pr} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg px-2.5 py-1 text-xs text-text">PR #{task.pr_number} <ExternalLink className="h-3 w-3" /></a>}
              </div>
              <section className="rounded-2xl border border-border bg-bg/60 p-3 space-y-2">
                <h3 className="text-xs font-semibold text-text">Version Lifecycle</h3>
                <div className="grid grid-cols-5 gap-1.5 text-center">
                  {CHANNEL_STEPS.map((step) => {
                    const ver = versionMap[step.key];
                    return (
                      <div key={step.key} className={`rounded-xl border px-2 py-1.5 text-[10px] ${ver ? "border-accent/50 bg-accent-soft text-text" : "border-border text-text-muted"}`}>
                        <div className="font-semibold">{step.label}</div>
                        <div className="truncate font-mono">{ver || "—"}</div>
                      </div>
                    );
                  })}
                </div>
              </section>
              <pre className="max-h-56 overflow-auto whitespace-pre-wrap rounded-2xl border border-border bg-bg p-3 font-mono text-xs text-text">{task.prompt}</pre>
              <section className="space-y-2">
                <h3 className="text-xs font-semibold text-text">Subtasks ({task.subtasks?.length || 0})</h3>
                {(task.subtasks || []).map((s) => (
                  <div key={s.subtask_id} className="rounded-xl border border-border bg-bg px-3 py-1.5 text-xs text-text">↳ {s.prompt} <span className="text-text-muted">({s.status})</span></div>
                ))}
                <div className="flex gap-2">
                  <input value={subtask} onChange={(e) => setSubtask(e.target.value)} placeholder="Add subtask…" className="flex-1 rounded-xl border border-border bg-bg px-3 py-1.5 text-xs text-text" />
                  <button type="button" disabled={busy || !subtask.trim()} onClick={() => { void postAction("/subtasks", { prompt: subtask.trim() }); setSubtask(""); }} className="rounded-xl border border-border px-3 py-1.5 text-xs font-semibold text-text">+ Add</button>
                </div>
              </section>
            </>
          )}

          {drawerTab === "logs" && (
            <div className="space-y-3">
              <div className="flex items-center gap-2 text-xs text-text-muted">
                <Terminal className="h-4 w-4 text-accent-text" aria-hidden="true" />
                <span>Executor: <strong className="text-text">{task.paseo_provider || task.resolved_executor || "idle"}</strong></span>
                {task.paseo_session_id && <code className="font-mono text-[10px]">{task.paseo_session_id}</code>}
              </div>
              <div className="space-y-1.5">
                {(task.comments || []).filter((c) => ["handoff", "permission", "followup", "sandbox"].includes(c.kind)).map((c) => (
                  <div key={c.comment_id} className="rounded-xl border border-border bg-bg p-2.5 text-xs font-mono whitespace-pre-wrap text-text">{c.body}</div>
                ))}
              </div>
              <div className="flex gap-2">
                <input value={followup} onChange={(e) => setFollowup(e.target.value)} placeholder="Send follow-up prompt to agent…" className="flex-1 rounded-xl border border-border bg-bg px-3 py-1.5 text-xs text-text" />
                <button type="button" disabled={busy || !followup.trim()} onClick={() => { void postAction("/prompt", { prompt: followup.trim() }); setFollowup(""); }} className="inline-flex items-center gap-1 rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent"><Send className="h-3.5 w-3.5" /> Send</button>
              </div>
            </div>
          )}

          {drawerTab === "pr" && (
            <div className="space-y-3">
              <div className="rounded-xl border border-border bg-bg p-3 text-xs space-y-1">
                <div><strong>Branch:</strong> <code className="font-mono">{task.branch_name || "—"}</code></div>
                <div><strong>Worktree:</strong> <code className="font-mono">{task.worktree_path || "—"}</code></div>
                <div><strong>PR:</strong> {links.github_pr ? <a href={links.github_pr} target="_blank" rel="noreferrer" className="text-accent-text underline">PR #{task.pr_number}</a> : "No Draft PR yet"}</div>
              </div>
              {(task.commits || []).length > 0 && (
                <div className="space-y-1">
                  <h3 className="flex items-center gap-1.5 text-xs font-semibold text-text"><GitCommit className="h-3.5 w-3.5 text-accent-text" /> Linked Commits ({task.commits?.length})</h3>
                  {(task.commits || []).map((c) => (
                    <div key={c.sha} className="flex items-center justify-between gap-2 rounded-xl border border-border bg-bg px-3 py-1.5 text-xs">
                      <span className="truncate"><code className="font-mono text-accent-text">{c.sha.slice(0, 7)}</code> {c.message}</span>
                      <span className="shrink-0 text-[10px] uppercase text-text-muted">{c.version || c.branch || c.action}</span>
                    </div>
                  ))}
                </div>
              )}
            </div>
          )}

          {drawerTab === "sandbox" && (
            <div className="space-y-3">
              <div className="flex items-center justify-between rounded-xl border border-border bg-bg p-3 text-xs">
                <span className="inline-flex items-center gap-1.5">
                  <FlaskConical className="h-4 w-4 text-accent-text" aria-hidden="true" />
                  <span>Target: <strong>{sbx?.target || "auto"}</strong> · Status: <strong>{task.sandbox_status || sbx?.status || "not run"}</strong></span>
                </span>
                <button type="button" disabled={busy} onClick={() => void postAction("/sandbox")} className="rounded-lg bg-accent px-2.5 py-1 text-xs font-semibold text-on-accent">Run Sandbox</button>
              </div>
              {(task.sandbox_url || sbx?.url) && (
                <a href={task.sandbox_url || sbx?.url} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 text-xs text-accent-text underline">
                  Open Sandbox Preview <ExternalLink className="h-3 w-3" />
                </a>
              )}
              {sbx?.log_tail && (
                <pre className="max-h-72 overflow-auto whitespace-pre-wrap rounded-xl border border-border bg-bg p-3 font-mono text-[11px] text-text">{sbx.log_tail}</pre>
              )}
            </div>
          )}

          {drawerTab === "notes" && (
            <div className="space-y-2">
              <h3 className="flex items-center gap-1.5 text-xs font-semibold text-text"><MessageSquare className="h-3.5 w-3.5 text-accent-text" /> Comments</h3>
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
              <div className="flex gap-2">
                {!task.internal_only && (
                  <select aria-label="Comment visibility" value={visibility} onChange={(e) => setVisibility(e.target.value as "internal" | "external")} className="rounded-xl border border-border bg-bg px-2 py-1.5 text-xs text-text">
                    <option value="internal">Internal</option>
                    <option value="external">External</option>
                  </select>
                )}
                <input value={comment} onChange={(e) => setComment(e.target.value)} placeholder="Add note…" className="flex-1 rounded-xl border border-border bg-bg px-3 py-1.5 text-xs text-text" />
                <button type="button" disabled={busy || !comment.trim()} onClick={() => { void postAction("/comments", { body: comment.trim(), visibility: task.internal_only ? "internal" : visibility, kind: "note", author: "user" }); setComment(""); }} className="inline-flex items-center gap-1 rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent"><Send className="h-3.5 w-3.5" /> Post</button>
              </div>
            </div>
          )}
        </div>
      </div>
    </div>
  );

  return createPortal(drawer, document.body);
}

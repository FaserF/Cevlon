// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useMemo, useState } from "react";
import { createPortal } from "react-dom";
import { ArrowRight, Check, Clock, ExternalLink, Kanban, Lightbulb, Plus, RefreshCw, Search, ShieldAlert, X } from "lucide-react";
import { apiJson } from "../../lib/api";
import type { ScrumLabelMeta, ScrumPeerLinks, ScrumStateResponse, ScrumStatus, ScrumTask } from "../../lib/scrumTypes";
import { ScrumTaskDetailModal } from "./ScrumTaskDetailModal";

interface ScrumBoardViewProps {
  initialIssueKey?: string | null;
}

type ViewTab = "board" | "triage" | "ideas";
type FilterChip = "all" | "active" | "approval" | "blocked" | "security";

const BOARD_LANES: Array<{ id: string; label: string; statuses: ScrumStatus[] }> = [
  { id: "ready", label: "Ready", statuses: ["planned", "queued"] },
  { id: "in_progress", label: "In Progress", statuses: ["running"] },
  { id: "review", label: "In Review", statuses: ["in_review", "awaiting_release"] },
  { id: "done", label: "Done", statuses: ["done"] },
];

export function ScrumBoardView({ initialIssueKey = null }: ScrumBoardViewProps) {
  const [tasks, setTasks] = useState<ScrumTask[]>([]);
  const [labelTaxonomy, setLabelTaxonomy] = useState<Record<string, ScrumLabelMeta>>({});
  const [links, setLinks] = useState<ScrumPeerLinks>({});
  const [dbMode, setDbMode] = useState<string>("sqlite");
  const [pendingOutbox, setPendingOutbox] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [tab, setTab] = useState<ViewTab>("board");
  const [chip, setChip] = useState<FilterChip>("all");
  const [search, setSearch] = useState("");
  const [repoFilter, setRepoFilter] = useState("all");
  const [showBacklog, setShowBacklog] = useState(false);
  const [cmdOpen, setCmdOpen] = useState(false);
  const [selectedKey, setSelectedKey] = useState<string | null>(initialIssueKey);

  const [ideaTitle, setIdeaTitle] = useState("");
  const [ideaRepo, setIdeaRepo] = useState("FaserF/Cevlon");
  const [ideaText, setIdeaText] = useState("");
  const [creating, setCreating] = useState(false);

  const loadBoard = useCallback(async () => {
    setLoading(true);
    setError("");
    try {
      const data = await apiJson<ScrumStateResponse>("/api/scrum/state");
      setTasks(Array.isArray(data.tasks) ? data.tasks : []);
      if (data.labelTaxonomy) setLabelTaxonomy(data.labelTaxonomy);
      if (data.links) setLinks(data.links);
      setDbMode(data.dbBackend?.db_mode || data.dbBackend?.backend || "sqlite");
      setPendingOutbox(data.dbBackend?.pending_outbox || 0);
    } catch {
      setError("Failed to load centralized Scrum board.");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadBoard();
  }, [loadBoard]);

  useEffect(() => {
    if (initialIssueKey) setSelectedKey(initialIssueKey);
  }, [initialIssueKey]);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        setCmdOpen((prev) => !prev);
      } else if (e.key === "Escape") {
        setCmdOpen(false);
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, []);

  const repos = useMemo(() => {
    const s = new Set<string>();
    for (const t of tasks) if (t.repo_full_name) s.add(t.repo_full_name);
    return Array.from(s).sort();
  }, [tasks]);

  const counts = useMemo(() => ({
    triage: tasks.filter((t) => t.status === "triage").length,
    ideas: tasks.filter((t) => t.status === "idea").length,
    backlog: tasks.filter((t) => t.status === "backlog").length,
  }), [tasks]);

  const filtered = useMemo(() => {
    const needle = search.trim().toLowerCase();
    return tasks.filter((t) => {
      if (repoFilter !== "all" && t.repo_full_name !== repoFilter) return false;
      if (chip === "active" && !["running", "queued"].includes(t.status)) return false;
      if (chip === "approval" && t.kind !== "proposal" && t.status !== "in_review") return false;
      if (chip === "blocked" && !["paused_quota", "failed"].includes(t.status)) return false;
      if (chip === "security" && !(t.internal_only && (t.source || "").match(/security|alert|dependabot|code_scanning|gitguardian/i))) return false;
      if (!needle) return true;
      return (
        (t.issue_key || "").toLowerCase().includes(needle) ||
        (t.title || "").toLowerCase().includes(needle) ||
        (t.repo_full_name || "").toLowerCase().includes(needle) ||
        (t.labels || []).some((l) => l.toLowerCase().includes(needle))
      );
    });
  }, [chip, repoFilter, search, tasks]);

  const selectedTask = useMemo(
    () => selectedKey ? tasks.find((t) => t.issue_key?.toUpperCase() === selectedKey.toUpperCase() || t.task_id === selectedKey) ?? null : null,
    [selectedKey, tasks],
  );

  const captureIdea = async (asIssue = false) => {
    if (!ideaTitle.trim()) return;
    setCreating(true);
    try {
      const endpoint = asIssue ? "/api/scrum/issues/report" : "/api/scrum/ideas";
      const payload = asIssue
        ? { repo: ideaRepo.trim() || "FaserF/Cevlon", title: ideaTitle.trim(), body: ideaText.trim() || ideaTitle.trim(), severity: "error", source_app: "Cevlon Web" }
        : { repo_full_name: ideaRepo.trim() || "FaserF/Cevlon", title: ideaTitle.trim(), text: ideaText.trim() || ideaTitle.trim(), source: "cevlon_ui" };
      await apiJson(endpoint, { method: "POST", body: JSON.stringify(payload) });
      setIdeaTitle("");
      setIdeaText("");
      await loadBoard();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to create Scrum item.");
    } finally {
      setCreating(false);
    }
  };

  const promoteTask = async (t: ScrumTask, autoDispatch = false) => {
    try {
      await apiJson(`/api/scrum/tasks/${encodeURIComponent(t.issue_key || t.task_id)}/promote`, {
        method: "POST",
        body: JSON.stringify({ target_status: "planned", auto_dispatch: autoDispatch }),
      });
      await loadBoard();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to promote task.");
    }
  };

  const triageTask = async (t: ScrumTask, action: "accept" | "duplicate" | "snooze" | "decline") => {
    try {
      await apiJson(`/api/scrum/tasks/${encodeURIComponent(t.issue_key || t.task_id)}/triage`, {
        method: "POST",
        body: JSON.stringify({ action }),
      });
      await loadBoard();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to triage task.");
    }
  };

  const renderCard = (t: ScrumTask) => {
    const execLabel = t.paseo_provider || t.resolved_executor || t.executor || "";
    return (
      <button
        key={t.task_id}
        type="button"
        onClick={() => setSelectedKey(t.issue_key || t.task_id)}
        className="block w-full space-y-1.5 rounded-xl border border-border bg-bg p-2.5 text-left transition-colors hover:border-accent/60"
      >
        <div className="flex items-center justify-between gap-1">
          <span className="flex items-center gap-1.5">
            {t.status === "running" && <span className="h-2 w-2 rounded-full bg-ok animate-pulse" aria-label="running" />}
            {["failed", "paused_quota"].includes(t.status) && <span className="h-2 w-2 rounded-full bg-bad" aria-label="blocked" />}
            <span className="rounded bg-accent-soft px-1.5 py-0.5 font-mono text-[10px] font-bold text-accent-text">
              {t.issue_key || t.task_id}
            </span>
          </span>
          <span className="text-[10px] font-semibold text-text-muted">{t.priority}</span>
        </div>
        <div className="line-clamp-2 text-xs font-semibold text-text">{t.title}</div>
        <div className="flex flex-wrap gap-1">
          {execLabel && execLabel !== "auto" && (
            <span className="rounded-full border border-accent/40 bg-accent-soft px-1.5 py-0.5 text-[9px] font-mono text-accent-text">{execLabel}</span>
          )}
          {t.pr_number && (
            <span className="rounded-full border border-ok/40 bg-ok/10 px-1.5 py-0.5 text-[9px] font-mono text-ok">PR #{t.pr_number}</span>
          )}
          {t.sandbox_status && (
            <span className={`rounded-full border px-1.5 py-0.5 text-[9px] font-mono ${t.sandbox_status === "passed" ? "border-ok/40 text-ok" : t.sandbox_status === "failed" ? "border-bad/40 text-bad" : "border-border text-text-muted"}`}>
              sbx:{t.sandbox_status}
            </span>
          )}
          {t.internal_only && (
            <span className="rounded-full border border-amber-500/40 bg-amber-500/10 px-1.5 py-0.5 text-[9px] font-semibold text-amber-300">Internal</span>
          )}
          {(t.labels || []).slice(0, 2).map((lbl) => {
            const color = labelTaxonomy[lbl]?.color ? `#${labelTaxonomy[lbl].color}` : undefined;
            return (
              <span key={lbl} className="rounded-full border px-1.5 py-0.5 text-[9px] text-text" style={color ? { borderColor: `${color}80`, backgroundColor: `${color}22` } : undefined}>
                {lbl}
              </span>
            );
          })}
        </div>
      </button>
    );
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <Kanban className="h-5 w-5 text-accent-text" aria-hidden="true" />
          <h2 className="text-lg font-semibold text-text">Dev Command Center</h2>
          <span className="rounded-full border border-border px-2 py-0.5 font-mono text-[10px] text-text-muted">
            {dbMode}{pendingOutbox > 0 ? ` · outbox:${pendingOutbox}` : ""}
          </span>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <button type="button" onClick={() => setCmdOpen(true)} className="rounded-xl border border-border bg-surface px-2.5 py-1.5 font-mono text-[11px] text-text-muted hover:border-accent">
            ⌘K
          </button>
          {links.agy_headless_url && (
            <a href={links.agy_headless_url} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-2.5 py-1.5 text-xs text-text hover:border-accent">
              AGY <ExternalLink className="h-3 w-3" aria-hidden="true" />
            </a>
          )}
          <button type="button" onClick={() => void loadBoard()} disabled={loading} className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text hover:border-accent">
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" /> Refresh
          </button>
        </div>
      </div>

      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="inline-flex rounded-xl border border-border bg-surface p-0.5">
          {([
            ["board", "Board", 0],
            ["triage", "Triage", counts.triage],
            ["ideas", "Ideas", counts.ideas],
          ] as Array<[ViewTab, string, number]>).map(([id, label, cnt]) => (
            <button
              key={id}
              type="button"
              onClick={() => setTab(id)}
              className={`rounded-lg px-3 py-1 text-xs font-medium transition-colors ${tab === id ? "bg-accent text-on-accent" : "text-text-muted hover:text-text"}`}
            >
              {label}{cnt > 0 ? ` (${cnt})` : ""}
            </button>
          ))}
        </div>

        <div className="flex flex-wrap items-center gap-1.5">
          {([
            ["all", "All"],
            ["active", "Active Agents"],
            ["approval", "Needs Approval"],
            ["blocked", "Blocked"],
            ["security", "Security"],
          ] as Array<[FilterChip, string]>).map(([id, label]) => (
            <button
              key={id}
              type="button"
              onClick={() => setChip(id)}
              className={`rounded-full border px-2.5 py-1 text-[11px] ${chip === id ? "border-accent bg-accent-soft text-accent-text font-semibold" : "border-border bg-surface text-text-muted"}`}
            >
              {label}
            </button>
          ))}
          <select aria-label="Filter by repository" value={repoFilter} onChange={(e) => setRepoFilter(e.target.value)} className="rounded-xl border border-border bg-surface px-2.5 py-1 text-xs text-text">
            <option value="all">All Repos</option>
            {repos.map((r) => <option key={r} value={r}>{r}</option>)}
          </select>
        </div>
      </div>

      <div className="grid gap-2 rounded-2xl border border-border bg-surface/60 p-2.5 md:grid-cols-[160px_1fr_1fr_auto_auto]">
        <input value={ideaRepo} onChange={(e) => setIdeaRepo(e.target.value)} placeholder="owner/repo" aria-label="Repository" className="rounded-xl border border-border bg-bg px-3 py-1.5 text-xs text-text" />
        <input value={ideaTitle} onChange={(e) => setIdeaTitle(e.target.value)} placeholder={tab === "ideas" ? "Quick-capture idea…" : "New task or idea…"} aria-label="Quick capture title" className="rounded-xl border border-border bg-bg px-3 py-1.5 text-xs text-text" />
        <input value={ideaText} onChange={(e) => setIdeaText(e.target.value)} placeholder="Notes (optional)…" aria-label="Quick capture details" className="rounded-xl border border-border bg-bg px-3 py-1.5 text-xs text-text" />
        <button type="button" disabled={creating || !ideaTitle.trim()} onClick={() => void captureIdea(false)} className="inline-flex items-center justify-center gap-1 rounded-xl border border-border bg-bg px-3 py-1.5 text-xs font-medium text-text hover:border-accent">
          <Lightbulb className="h-3.5 w-3.5" aria-hidden="true" /> Idea
        </button>
        <button type="button" disabled={creating || !ideaTitle.trim()} onClick={() => void captureIdea(true)} className="inline-flex items-center justify-center gap-1 rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent">
          <Plus className="h-3.5 w-3.5" aria-hidden="true" /> Issue
        </button>
      </div>

      {error && <p className="text-xs text-bad">{error}</p>}

      {tab === "board" && (
        <div className="space-y-3">
          <div className="grid gap-3 md:grid-cols-2 xl:grid-cols-4">
            {BOARD_LANES.map((lane) => {
              const laneTasks = filtered.filter((t) => lane.statuses.includes(t.status));
              return (
                <div key={lane.id} className="space-y-2 rounded-2xl border border-border bg-surface/50 p-3">
                  <div className="flex items-center justify-between text-xs font-semibold text-text">
                    <span>{lane.label}</span>
                    <span className="rounded-full bg-bg px-2 py-0.5 text-[10px] text-text-muted">{laneTasks.length}</span>
                  </div>
                  {laneTasks.map(renderCard)}
                </div>
              );
            })}
          </div>
          {counts.backlog > 0 && (
            <div className="rounded-2xl border border-border bg-surface/40 p-3">
              <button type="button" onClick={() => setShowBacklog((v) => !v)} className="flex w-full items-center justify-between text-xs font-semibold text-text-muted">
                <span>Backlog ({counts.backlog})</span>
                <span>{showBacklog ? "Hide" : "Expand"}</span>
              </button>
              {showBacklog && (
                <div className="mt-2 grid gap-2 sm:grid-cols-2 lg:grid-cols-4">
                  {filtered.filter((t) => t.status === "backlog").map(renderCard)}
                </div>
              )}
            </div>
          )}
        </div>
      )}

      {tab === "triage" && (
        <div className="space-y-2">
          {filtered.filter((t) => t.status === "triage" || t.status === "failed" || t.status === "paused_quota").map((t) => (
            <div key={t.task_id} className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-border bg-surface/60 p-3">
              <button type="button" onClick={() => setSelectedKey(t.issue_key || t.task_id)} className="min-w-0 flex-1 text-left">
                <div className="flex items-center gap-2 text-[10px] text-text-muted">
                  <ShieldAlert className="h-3.5 w-3.5 text-amber-400" aria-hidden="true" />
                  <span className="font-mono text-accent-text">{t.issue_key || t.task_id}</span>
                  <span>{t.repo_full_name}</span>
                  <span>{t.priority}</span>
                </div>
                <div className="truncate text-sm font-semibold text-text">{t.title}</div>
              </button>
              <div className="flex gap-1.5">
                <button type="button" onClick={() => void triageTask(t, "accept")} className="inline-flex items-center gap-1 rounded-lg bg-accent px-2.5 py-1 text-xs font-semibold text-on-accent"><Check className="h-3 w-3" /> Accept</button>
                <button type="button" onClick={() => void triageTask(t, "snooze")} className="inline-flex items-center gap-1 rounded-lg border border-border px-2.5 py-1 text-xs text-text"><Clock className="h-3 w-3" /> Snooze</button>
                <button type="button" onClick={() => void triageTask(t, "duplicate")} className="rounded-lg border border-border px-2 py-1 text-xs text-text-muted">Dup</button>
                <button type="button" onClick={() => void triageTask(t, "decline")} className="rounded-lg border border-border px-2 py-1 text-xs text-text-muted"><X className="h-3 w-3" /></button>
              </div>
            </div>
          ))}
        </div>
      )}

      {tab === "ideas" && (
        <div className="grid gap-2 sm:grid-cols-2 lg:grid-cols-3">
          {filtered.filter((t) => t.status === "idea").map((t) => (
            <div key={t.task_id} className="flex flex-col justify-between gap-2 rounded-2xl border border-border bg-surface/60 p-3">
              <button type="button" onClick={() => setSelectedKey(t.issue_key || t.task_id)} className="text-left space-y-1">
                <div className="flex items-center gap-1.5 text-[10px] text-text-muted">
                  <Lightbulb className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
                  <span>{t.source || "idea"}</span>
                  {t.repo_full_name && <span>· {t.repo_full_name}</span>}
                </div>
                <div className="text-sm font-semibold text-text">{t.title}</div>
                <div className="line-clamp-2 text-xs text-text-muted">{t.prompt}</div>
              </button>
              <div className="flex gap-1.5">
                <button type="button" onClick={() => void promoteTask(t, false)} className="inline-flex flex-1 items-center justify-center gap-1 rounded-lg border border-accent/50 bg-accent-soft px-2.5 py-1 text-xs font-semibold text-accent-text">
                  Promote <ArrowRight className="h-3 w-3" />
                </button>
                <button type="button" onClick={() => void promoteTask(t, true)} className="rounded-lg bg-accent px-2.5 py-1 text-xs font-semibold text-on-accent">Run</button>
              </div>
            </div>
          ))}
        </div>
      )}

      {cmdOpen && createPortal(
        <div className="fixed inset-0 z-50 flex items-start justify-center bg-black/60 p-4 pt-20" onClick={() => setCmdOpen(false)}>
          <div className="w-full max-w-lg rounded-2xl border border-border bg-surface p-3 space-y-2" onClick={(e) => e.stopPropagation()}>
            <div className="flex items-center gap-2 border-b border-border pb-2">
              <Search className="h-4 w-4 text-text-muted" aria-hidden="true" />
              <input autoFocus value={search} onChange={(e) => setSearch(e.target.value)} placeholder="Search key, title, repo, label…" className="flex-1 bg-transparent text-sm text-text outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] rounded" />
            </div>
            <div className="max-h-64 space-y-1 overflow-y-auto">
              {filtered.slice(0, 12).map((t) => (
                <button key={t.task_id} type="button" onClick={() => { setSelectedKey(t.issue_key || t.task_id); setCmdOpen(false); }} className="flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-left text-xs hover:bg-accent-soft">
                  <span className="truncate"><code className="mr-2 font-mono text-accent-text">{t.issue_key || t.task_id}</code>{t.title}</span>
                  <span className="shrink-0 text-[10px] text-text-muted">{t.status}</span>
                </button>
              ))}
            </div>
          </div>
        </div>,
        document.body,
      )}

      {selectedTask && (
        <ScrumTaskDetailModal task={selectedTask} labelTaxonomy={labelTaxonomy} onClose={() => setSelectedKey(null)} onUpdated={loadBoard} />
      )}
    </div>
  );
}

// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useMemo, useState } from "react";
import { ExternalLink, Kanban, Plus, RefreshCw, Search } from "lucide-react";
import { apiJson } from "../../lib/api";
import {
  SCRUM_COLUMNS,
  type ScrumLabelMeta,
  type ScrumPeerLinks,
  type ScrumStateResponse,
  type ScrumTask,
} from "../../lib/scrumTypes";
import { ScrumTaskDetailModal } from "./ScrumTaskDetailModal";

interface ScrumBoardViewProps {
  initialIssueKey?: string | null;
}

export function ScrumBoardView({ initialIssueKey = null }: ScrumBoardViewProps) {
  const [tasks, setTasks] = useState<ScrumTask[]>([]);
  const [labelTaxonomy, setLabelTaxonomy] = useState<Record<string, ScrumLabelMeta>>({});
  const [links, setLinks] = useState<ScrumPeerLinks>({});
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [search, setSearch] = useState("");
  const [repoFilter, setRepoFilter] = useState("all");
  const [originFilter, setOriginFilter] = useState<"all" | "internal" | "github" | "proposals">("all");
  const [selectedKey, setSelectedKey] = useState<string | null>(initialIssueKey);

  const [newTitle, setNewTitle] = useState("");
  const [newRepo, setNewRepo] = useState("FaserF/Cevlon");
  const [newBody, setNewBody] = useState("");
  const [creating, setCreating] = useState(false);

  const loadBoard = useCallback(async () => {
    setLoading(true);
    setError("");
    try {
      const data = await apiJson<ScrumStateResponse>("/api/scrum/state");
      setTasks(Array.isArray(data.tasks) ? data.tasks : []);
      if (data.labelTaxonomy) setLabelTaxonomy(data.labelTaxonomy);
      if (data.links) setLinks(data.links);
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

  const repos = useMemo(() => {
    const set = new Set<string>();
    for (const t of tasks) if (t.repo_full_name) set.add(t.repo_full_name);
    return Array.from(set).sort();
  }, [tasks]);

  const filtered = useMemo(() => {
    const needle = search.trim().toLowerCase();
    return tasks.filter((t) => {
      if (repoFilter !== "all" && t.repo_full_name !== repoFilter) return false;
      if (originFilter === "internal" && !t.internal_only) return false;
      if (originFilter === "github" && t.internal_only) return false;
      if (originFilter === "proposals" && t.kind !== "proposal") return false;
      if (!needle) return true;
      return (
        (t.issue_key || "").toLowerCase().includes(needle) ||
        (t.title || "").toLowerCase().includes(needle) ||
        (t.labels || []).some((l) => l.toLowerCase().includes(needle))
      );
    });
  }, [originFilter, repoFilter, search, tasks]);

  const selectedTask = useMemo(
    () =>
      selectedKey
        ? tasks.find(
            (t) =>
              t.issue_key?.toUpperCase() === selectedKey.toUpperCase() ||
              t.task_id === selectedKey,
          ) ?? null
        : null,
    [selectedKey, tasks],
  );

  const createInternalIssue = async () => {
    if (!newTitle.trim()) return;
    setCreating(true);
    try {
      const res = await apiJson<{ issue_key?: string }>("/api/scrum/issues/report", {
        method: "POST",
        body: JSON.stringify({
          repo: newRepo.trim() || "FaserF/Cevlon",
          title: newTitle.trim(),
          body: newBody.trim() || newTitle.trim(),
          severity: "error",
          source_app: "Cevlon Web",
        }),
      });
      setNewTitle("");
      setNewBody("");
      await loadBoard();
      if (res.issue_key) setSelectedKey(res.issue_key);
    } finally {
      setCreating(false);
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <Kanban className="h-5 w-5 text-accent-text" aria-hidden="true" />
          <h2 className="text-lg font-semibold text-text">Cevlon Scrum Board</h2>
          <span className="rounded-full border border-border px-2 py-0.5 text-[11px] text-text-muted">
            {filtered.length}
          </span>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          {links.agy_headless_url && (
            <a
              href={links.agy_headless_url}
              target="_blank"
              rel="noreferrer"
              className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text hover:border-accent"
            >
              AGY Headless <ExternalLink className="h-3 w-3" aria-hidden="true" />
            </a>
          )}
          {links.ha_sentinel_url && (
            <a
              href={links.ha_sentinel_url}
              target="_blank"
              rel="noreferrer"
              className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text hover:border-accent"
            >
              HA Sentinel <ExternalLink className="h-3 w-3" aria-hidden="true" />
            </a>
          )}
          <button
            type="button"
            onClick={() => void loadBoard()}
            disabled={loading}
            className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text hover:border-accent"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
            Refresh
          </button>
        </div>
      </div>

      <div className="grid gap-2 rounded-2xl border border-border bg-surface/60 p-3 md:grid-cols-[180px_1fr_1fr_auto]">
        <input
          value={newRepo}
          onChange={(e) => setNewRepo(e.target.value)}
          placeholder="owner/repo"
          aria-label="Issue repository"
          className="rounded-xl border border-border bg-bg px-3 py-1.5 text-xs text-text"
        />
        <input
          value={newTitle}
          onChange={(e) => setNewTitle(e.target.value)}
          placeholder="New internal issue title…"
          aria-label="New internal issue title"
          className="rounded-xl border border-border bg-bg px-3 py-1.5 text-xs text-text"
        />
        <input
          value={newBody}
          onChange={(e) => setNewBody(e.target.value)}
          placeholder="Details (optional)…"
          aria-label="New internal issue details"
          className="rounded-xl border border-border bg-bg px-3 py-1.5 text-xs text-text"
        />
        <button
          type="button"
          disabled={creating || !newTitle.trim()}
          onClick={() => void createInternalIssue()}
          className="inline-flex items-center justify-center gap-1 rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent"
        >
          <Plus className="h-3.5 w-3.5" aria-hidden="true" /> Report
        </button>
      </div>

      <div className="flex flex-wrap items-center gap-2">
        <div className="relative flex-1 min-w-[200px]">
          <Search className="pointer-events-none absolute left-3 top-2.5 h-3.5 w-3.5 text-text-muted" aria-hidden="true" />
          <input
            type="search"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder="Filter by key (CEV-42), title, or label…"
            className="w-full rounded-xl border border-border bg-surface py-1.5 pl-8 pr-3 text-xs text-text"
          />
        </div>
        <select
          aria-label="Filter by repository"
          value={repoFilter}
          onChange={(e) => setRepoFilter(e.target.value)}
          className="rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text"
        >
          <option value="all">All Repos</option>
          {repos.map((r) => (
            <option key={r} value={r}>{r}</option>
          ))}
        </select>
        {(["all", "internal", "github", "proposals"] as const).map((o) => (
          <button
            key={o}
            type="button"
            onClick={() => setOriginFilter(o)}
            className={`rounded-xl border px-3 py-1.5 text-xs font-medium capitalize ${
              originFilter === o ? "border-accent bg-accent text-on-accent" : "border-border bg-surface text-text-muted"
            }`}
          >
            {o}
          </button>
        ))}
      </div>

      {error && <p className="text-xs text-bad">{error}</p>}

      <div className="flex gap-3 overflow-x-auto pb-2">
        {SCRUM_COLUMNS.map((col) => {
          const colTasks = filtered.filter((t) => t.status === col.id);
          return (
            <div key={col.id} className="w-[270px] shrink-0 space-y-2 rounded-2xl border border-border bg-surface/50 p-3">
              <div className="flex items-center justify-between text-xs font-semibold text-text">
                <span>{col.label}</span>
                <span className="rounded-full bg-bg px-2 py-0.5 text-[10px] text-text-muted">{colTasks.length}</span>
              </div>
              {colTasks.map((t) => (
                <button
                  key={t.task_id}
                  type="button"
                  onClick={() => setSelectedKey(t.issue_key || t.task_id)}
                  className="block w-full space-y-1.5 rounded-xl border border-border bg-bg p-2.5 text-left hover:border-accent/60"
                >
                  <div className="flex items-center justify-between gap-1">
                    <span className="rounded bg-accent-soft px-1.5 py-0.5 font-mono text-[10px] font-bold text-accent-text">
                      {t.issue_key || t.task_id}
                    </span>
                    <span className="text-[10px] font-semibold text-text-muted">
                      {t.priority}{(t.occurrence_count ?? 1) > 1 ? ` · ×${t.occurrence_count}` : ""}
                    </span>
                  </div>
                  <div className="line-clamp-2 text-xs font-semibold text-text">{t.title}</div>
                  <div className="flex flex-wrap gap-1">
                    {t.kind === "proposal" && (
                      <span className="rounded-full border border-accent/40 bg-accent-soft px-1.5 py-0.5 text-[9px] font-semibold text-accent-text">
                        Proposal
                      </span>
                    )}
                    {typeof t.sanity_score === "number" && (
                      <span className="rounded-full border border-ok/40 bg-ok/10 px-1.5 py-0.5 text-[9px] font-mono text-ok">
                        ROI {Math.round(t.sanity_score * 100)}%
                      </span>
                    )}
                    {t.internal_only && (
                      <span className="rounded-full border border-amber-500/40 bg-amber-500/10 px-1.5 py-0.5 text-[9px] font-semibold text-amber-300">
                        Internal
                      </span>
                    )}
                    {t.fixed_in_version && (
                      <span className="rounded-full border border-ok/40 bg-ok/10 px-1.5 py-0.5 text-[9px] font-mono text-ok">
                        {t.fixed_channel}:{t.fixed_in_version}
                      </span>
                    )}
                    {(t.labels || []).slice(0, 3).map((lbl) => {
                      const color = labelTaxonomy[lbl]?.color ? `#${labelTaxonomy[lbl].color}` : undefined;
                      return (
                        <span
                          key={lbl}
                          className="rounded-full border px-1.5 py-0.5 text-[9px] text-text"
                          style={color ? { borderColor: `${color}80`, backgroundColor: `${color}22` } : undefined}
                        >
                          {lbl}
                        </span>
                      );
                    })}
                  </div>
                </button>
              ))}
            </div>
          );
        })}
      </div>

      {selectedTask && (
        <ScrumTaskDetailModal
          task={selectedTask}
          labelTaxonomy={labelTaxonomy}
          onClose={() => setSelectedKey(null)}
          onUpdated={loadBoard}
        />
      )}
    </div>
  );
}

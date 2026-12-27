import { useCallback, useEffect, useState } from "react";
import { Code2, ExternalLink, Kanban, RefreshCw, Send, Square } from "lucide-react";
import { apiJson } from "../../lib/api";

interface CodingSession {
  id: string;
  title?: string;
  provider?: string;
  repo?: string;
  branch?: string;
  status?: string;
  pr_url?: string;
  ci_status?: string;
  last_output?: string;
}

interface KanbanTask {
  id: string;
  title: string;
  column: "todo" | "in_progress" | "done" | string;
  assignee?: string;
}

const COLUMNS: Array<{ id: "todo" | "in_progress" | "done"; label: string }> = [
  { id: "todo", label: "To Do" },
  { id: "in_progress", label: "In Progress" },
  { id: "done", label: "Done" },
];

export function AgentsCodingAgoraPanel({ mode }: { mode: "coding" | "agora" }) {
  const [sessions, setSessions] = useState<CodingSession[]>([]);
  const [tasks, setTasks] = useState<KanbanTask[]>([]);
  const [prompt, setPrompt] = useState("");
  const [repo, setRepo] = useState("FaserF/smarthome-launcher");
  const [topic, setTopic] = useState("");
  const [notice, setNotice] = useState("");
  const [loading, setLoading] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      if (mode === "coding") {
        const res = await apiJson<{ sessions?: CodingSession[] }>("/api/v1/coding/sessions");
        setSessions(Array.isArray(res.sessions) ? res.sessions : []);
      } else {
        const res = await apiJson<{ tasks?: KanbanTask[] }>("/api/v1/agora/threads");
        setTasks(Array.isArray(res.tasks) ? res.tasks : []);
      }
      setNotice("");
    } catch {
      setNotice("Endpoint unavailable.");
    } finally {
      setLoading(false);
    }
  }, [mode]);

  useEffect(() => {
    void load();
  }, [load]);

  const dispatchCoding = async () => {
    if (!prompt.trim()) return;
    try {
      await apiJson("/api/v1/coding/dispatch", {
        method: "POST",
        body: JSON.stringify({ prompt: prompt.trim(), repo: repo.trim(), branch: "main", provider: "auto" }),
      });
      setPrompt("");
      setNotice("Dispatched coding task (Jules / Paseo).");
      void load();
    } catch {
      setNotice("Dispatch failed.");
    }
  };

  const cancelSession = async (id: string) => {
    try {
      await apiJson(`/api/v1/coding/sessions/${encodeURIComponent(id)}/cancel`, { method: "POST" });
      void load();
    } catch {
      setNotice("Cancel failed.");
    }
  };

  const triggerCycle = async () => {
    if (!topic.trim()) return;
    try {
      await apiJson("/api/v1/agora/cycles", { method: "POST", body: JSON.stringify({ topic: topic.trim() }) });
      setTopic("");
      setNotice("Started Agora council cycle.");
    } catch {
      setNotice("Cycle failed.");
    }
  };

  const moveTask = async (taskId: string, column: string) => {
    try {
      await apiJson(`/api/v1/agora/kanban/${encodeURIComponent(taskId)}`, {
        method: "PATCH",
        body: JSON.stringify({ column }),
      });
      setTasks((prev) => prev.map((t) => (t.id === taskId ? { ...t, column } : t)));
    } catch {
      setNotice("Move failed.");
    }
  };

  if (mode === "coding") {
    return (
      <div className="space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 className="flex items-center gap-2 text-sm font-semibold text-text">
            <Code2 className="h-4 w-4 text-accent" aria-hidden="true" /> Coding Fleet (Paseo &amp; Jules)
          </h2>
          <button type="button" onClick={() => void load()} className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text">
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" /> Refresh
          </button>
        </div>
        {notice && <p className="text-xs text-text-muted">{notice}</p>}
        <div className="grid gap-2 rounded-2xl border border-border bg-surface/50 p-3 sm:grid-cols-[200px_1fr_auto]">
          <input value={repo} onChange={(e) => setRepo(e.target.value)} placeholder="owner/repo" className="rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text" />
          <input value={prompt} onChange={(e) => setPrompt(e.target.value)} placeholder="Describe coding task…" className="rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text" />
          <button type="button" onClick={() => void dispatchCoding()} className="inline-flex items-center gap-1 rounded-xl bg-accent px-3 py-1.5 text-xs font-medium text-on-accent">
            <Send className="h-3.5 w-3.5" aria-hidden="true" /> Dispatch
          </button>
        </div>
        <div className="space-y-2">
          {sessions.length === 0 ? (
            <p className="rounded-2xl border border-border bg-surface/50 p-4 text-xs text-text-muted">No active coding sessions.</p>
          ) : (
            sessions.map((s) => (
              <div key={s.id} className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-border bg-surface/60 p-3">
                <div>
                  <div className="text-xs font-semibold text-text">
                    {s.title || s.id} <span className="ml-1 rounded bg-surface px-1.5 py-0.5 text-[10px] uppercase text-text-muted">{s.provider || "paseo"}</span>
                  </div>
                  <div className="text-[11px] text-text-muted">{s.repo || ""} · {s.status || "idle"} {s.ci_status ? `· CI ${s.ci_status}` : ""}</div>
                </div>
                <div className="flex gap-2">
                  {s.pr_url && (
                    <a href={s.pr_url} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 rounded-lg border border-border px-2 py-1 text-[11px] text-accent">
                      PR <ExternalLink className="h-3 w-3" aria-hidden="true" />
                    </a>
                  )}
                  <button type="button" onClick={() => void cancelSession(s.id)} className="inline-flex items-center gap-1 rounded-lg border border-border px-2 py-1 text-[11px] text-text">
                    <Square className="h-3 w-3" aria-hidden="true" /> Stop
                  </button>
                </div>
              </div>
            ))
          )}
        </div>
      </div>
    );
  }

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="flex items-center gap-2 text-sm font-semibold text-text">
          <Kanban className="h-4 w-4 text-accent" aria-hidden="true" /> Team Agora &amp; Kanban
        </h2>
        <button type="button" onClick={() => void load()} className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text">
          <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" /> Refresh
        </button>
      </div>
      {notice && <p className="text-xs text-text-muted">{notice}</p>}
      <div className="flex gap-2">
        <input value={topic} onChange={(e) => setTopic(e.target.value)} placeholder="New Agora council topic…" className="flex-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text" />
        <button type="button" onClick={() => void triggerCycle()} className="rounded-xl bg-accent px-3 py-1.5 text-xs font-medium text-on-accent">Start Cycle</button>
      </div>
      <div className="grid grid-cols-1 gap-3 md:grid-cols-3">
        {COLUMNS.map((col) => (
          <div key={col.id} className="space-y-2 rounded-2xl border border-border bg-surface/50 p-3">
            <h3 className="text-xs font-semibold text-text">{col.label}</h3>
            {tasks.filter((t) => t.column === col.id).map((t) => (
              <div key={t.id} className="rounded-xl border border-border bg-surface p-2.5 text-xs">
                <div className="font-medium text-text">{t.title}</div>
                <div className="mt-2 flex flex-wrap gap-1">
                  {COLUMNS.filter((c) => c.id !== col.id).map((next) => (
                    <button key={next.id} type="button" onClick={() => void moveTask(t.id, next.id)} className="rounded border border-border px-1.5 py-0.5 text-[10px] text-text-muted hover:text-text">
                      → {next.label}
                    </button>
                  ))}
                </div>
              </div>
            ))}
          </div>
        ))}
      </div>
    </div>
  );
}

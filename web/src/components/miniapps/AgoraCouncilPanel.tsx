// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";
import { MessageSquare, Play, Plus, RefreshCw, Send, Users, Vote } from "lucide-react";
import { apiJson } from "../../lib/api";
import { ScrumBoardView } from "../scrum/ScrumBoardView";

interface AgoraProject {
  name: string;
  title?: string;
  status?: string;
  heartbeat_state?: string;
  description?: string;
}

interface AgoraMotion {
  id?: string;
  title?: string;
  status?: string;
  summary?: string;
  votes_for?: number;
  votes_against?: number;
}

interface AgoraMessage {
  id?: string;
  sender?: string;
  role?: string;
  text?: string;
  content?: string;
  timestamp?: string;
}

interface AgoraEntity {
  name?: string;
  id?: string;
  role?: string;
  members?: string[];
  description?: string;
}

type AgoraSubTab = "council" | "chat" | "teams" | "board";

function asList<T>(res: unknown, keys: string[]): T[] {
  if (Array.isArray(res)) return res as T[];
  if (res && typeof res === "object") {
    const rec = res as Record<string, unknown>;
    for (const k of keys) {
      if (Array.isArray(rec[k])) return rec[k] as T[];
    }
  }
  return [];
}

export function AgoraCouncilPanel() {
  const [subTab, setSubTab] = useState<AgoraSubTab>("council");
  const [projects, setProjects] = useState<AgoraProject[]>([]);
  const [selected, setSelected] = useState<string>("");
  const [motions, setMotions] = useState<AgoraMotion[]>([]);
  const [messages, setMessages] = useState<AgoraMessage[]>([]);
  const [teams, setTeams] = useState<AgoraEntity[]>([]);
  const [workers, setWorkers] = useState<AgoraEntity[]>([]);
  const [newProject, setNewProject] = useState("");
  const [chatDraft, setChatDraft] = useState("");
  const [loading, setLoading] = useState(false);
  const [notice, setNotice] = useState("");

  const loadBase = useCallback(async () => {
    setLoading(true);
    try {
      const [projRes, teamRes, workerRes] = await Promise.allSettled([
        apiJson<unknown>("/api/agora/projects"),
        apiJson<unknown>("/api/agora/teams"),
        apiJson<unknown>("/api/agora/workers"),
      ]);
      if (projRes.status === "fulfilled") {
        const list = asList<AgoraProject>(projRes.value, ["projects", "items"]);
        setProjects(list);
        setSelected((cur) => cur || list[0]?.name || "");
        setNotice("");
      } else {
        setNotice("Hermes Agora daemon unreachable (Scrum Board remains available).");
      }
      if (teamRes.status === "fulfilled") setTeams(asList<AgoraEntity>(teamRes.value, ["teams", "items"]));
      if (workerRes.status === "fulfilled") setWorkers(asList<AgoraEntity>(workerRes.value, ["workers", "profiles", "items"]));
    } finally {
      setLoading(false);
    }
  }, []);

  const loadProjectDetail = useCallback(async (name: string) => {
    if (!name) return;
    const [mRes, cRes] = await Promise.allSettled([
      apiJson<unknown>(`/api/agora/projects/${encodeURIComponent(name)}/motions`),
      apiJson<unknown>(`/api/agora/projects/${encodeURIComponent(name)}/chat`),
    ]);
    if (mRes.status === "fulfilled") setMotions(asList<AgoraMotion>(mRes.value, ["motions", "items"]));
    if (cRes.status === "fulfilled") setMessages(asList<AgoraMessage>(cRes.value, ["messages", "chat", "items"]));
  }, []);

  useEffect(() => {
    void loadBase();
  }, [loadBase]);

  useEffect(() => {
    if (selected) void loadProjectDetail(selected);
  }, [selected, loadProjectDetail]);

  const createProject = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newProject.trim()) return;
    try {
      await apiJson("/api/agora/projects", { method: "POST", body: JSON.stringify({ name: newProject.trim() }) });
      setNewProject("");
      setNotice("Created Agora council project.");
      void loadBase();
    } catch {
      setNotice("Failed to create Agora project.");
    }
  };

  const triggerHeartbeat = async (name: string) => {
    try {
      await apiJson(`/api/agora/projects/${encodeURIComponent(name)}/trigger`, { method: "POST" });
      setNotice(`Triggered heartbeat cycle for ${name}.`);
      void loadProjectDetail(name);
    } catch {
      setNotice("Heartbeat trigger failed.");
    }
  };

  const sendChat = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!selected || !chatDraft.trim()) return;
    try {
      await apiJson(`/api/agora/projects/${encodeURIComponent(selected)}/chat`, {
        method: "POST",
        body: JSON.stringify({ text: chatDraft.trim(), message: chatDraft.trim() }),
      });
      setChatDraft("");
      void loadProjectDetail(selected);
    } catch {
      setNotice("Failed to post message.");
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <Vote className="h-4 w-4 text-accent" aria-hidden="true" />
          <h2 className="text-sm font-semibold text-text">Agora Council</h2>
        </div>
        <div className="flex flex-wrap items-center gap-1.5" role="tablist" aria-label="Agora Council views">
          {([
            ["council", "Council"],
            ["chat", "Chat"],
            ["teams", "Teams"],
            ["board", "Scrum Board"],
          ] as const).map(([id, label]) => (
            <button
              key={id}
              type="button"
              role="tab"
              aria-selected={subTab === id}
              onClick={() => setSubTab(id)}
              className={`rounded-full px-3 py-1 text-xs font-medium ${subTab === id ? "bg-accent text-on-accent" : "border border-border bg-surface text-text-muted"}`}
            >
              {label}
            </button>
          ))}
          <button
            type="button"
            onClick={() => {
              void loadBase();
              if (selected) void loadProjectDetail(selected);
            }}
            aria-label="Refresh Agora Council"
            className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-2.5 py-1 text-xs text-text"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
          </button>
        </div>
      </div>

      {notice && <p className="text-xs text-text-muted" role="status">{notice}</p>}

      {subTab === "council" && (
        <div className="space-y-4">
          <form onSubmit={(e) => void createProject(e)} className="flex gap-2">
            <input
              value={newProject}
              onChange={(e) => setNewProject(e.target.value)}
              placeholder="New Agora council project…"
              className="flex-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text"
            />
            <button type="submit" className="inline-flex items-center gap-1 rounded-xl bg-accent px-3 py-1.5 text-xs font-medium text-on-accent">
              <Plus className="h-3.5 w-3.5" aria-hidden="true" /> Start Project
            </button>
          </form>

          <div className="grid gap-4 lg:grid-cols-[240px_1fr]">
            <div className="space-y-2">
              <h3 className="text-xs font-semibold text-text">Projects</h3>
              {projects.length === 0 ? (
                <p className="rounded-2xl border border-border bg-surface/50 p-3 text-xs text-text-muted">No active Agora projects.</p>
              ) : (
                projects.map((p) => (
                  <button
                    key={p.name}
                    type="button"
                    onClick={() => setSelected(p.name)}
                    className={`w-full rounded-xl border p-3 text-left text-xs transition ${selected === p.name ? "border-accent bg-accent/10 text-text" : "border-border bg-surface/60 text-text-muted"}`}
                  >
                    <div className="font-semibold text-text">{p.title || p.name}</div>
                    <div className="text-[11px]">{p.status || p.heartbeat_state || "idle"}</div>
                  </button>
                ))
              )}
            </div>

            <div className="space-y-2 rounded-2xl border border-border bg-surface/50 p-4">
              <div className="flex items-center justify-between gap-2">
                <h3 className="text-xs font-semibold text-text">Motions {selected ? `· ${selected}` : ""}</h3>
                {selected && (
                  <button
                    type="button"
                    onClick={() => void triggerHeartbeat(selected)}
                    className="inline-flex items-center gap-1 rounded-lg border border-border bg-surface px-2.5 py-1 text-[11px] text-text"
                  >
                    <Play className="h-3 w-3" aria-hidden="true" /> Run Heartbeat
                  </button>
                )}
              </div>
              {motions.length === 0 ? (
                <p className="text-xs text-text-muted">No motions recorded for this project.</p>
              ) : (
                motions.map((m, i) => (
                  <div key={m.id || i} className="rounded-xl border border-border bg-surface/60 p-3 text-xs">
                    <div className="flex items-center justify-between gap-2">
                      <span className="font-semibold text-text">{m.title || `Motion #${i + 1}`}</span>
                      <span className="rounded-full bg-surface px-2 py-0.5 text-[10px] uppercase text-text-muted">{m.status || "open"}</span>
                    </div>
                    {m.summary && <p className="mt-1 text-text-muted">{m.summary}</p>}
                  </div>
                ))
              )}
            </div>
          </div>
        </div>
      )}

      {subTab === "chat" && (
        <div className="space-y-3 rounded-2xl border border-border bg-surface/50 p-4">
          <h3 className="flex items-center gap-1.5 text-xs font-semibold text-text">
            <MessageSquare className="h-3.5 w-3.5 text-accent" aria-hidden="true" /> Council Channel {selected ? `· ${selected}` : ""}
          </h3>
          <div className="max-h-72 space-y-2 overflow-y-auto">
            {messages.length === 0 ? (
              <p className="text-xs text-text-muted">No channel messages yet.</p>
            ) : (
              messages.map((msg, i) => (
                <div key={msg.id || i} className="rounded-xl bg-surface/70 px-3 py-2 text-xs">
                  <div className="font-semibold text-text">{msg.sender || msg.role || "Agent"}</div>
                  <p className="text-text-muted">{msg.text || msg.content || ""}</p>
                </div>
              ))
            )}
          </div>
          <form onSubmit={(e) => void sendChat(e)} className="flex gap-2">
            <input
              value={chatDraft}
              onChange={(e) => setChatDraft(e.target.value)}
              disabled={!selected}
              placeholder={selected ? "Send operator instruction…" : "Select a project first"}
              className="flex-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text disabled:opacity-50"
            />
            <button type="submit" disabled={!selected} className="inline-flex items-center gap-1 rounded-xl bg-accent px-3 py-1.5 text-xs font-medium text-on-accent disabled:opacity-50">
              <Send className="h-3.5 w-3.5" aria-hidden="true" /> Send
            </button>
          </form>
        </div>
      )}

      {subTab === "teams" && (
        <div className="grid gap-4 lg:grid-cols-2">
          <section className="space-y-2 rounded-2xl border border-border bg-surface/50 p-4">
            <h3 className="flex items-center gap-1.5 text-xs font-semibold text-text">
              <Users className="h-3.5 w-3.5 text-accent" aria-hidden="true" /> Teams ({teams.length})
            </h3>
            {teams.length === 0 ? (
              <p className="text-xs text-text-muted">No multi-agent teams active.</p>
            ) : (
              teams.map((t, i) => (
                <div key={t.id || t.name || i} className="rounded-xl bg-surface/60 px-3 py-2 text-xs">
                  <div className="font-semibold text-text">{t.name || t.id}</div>
                  {t.description && <p className="text-text-muted">{t.description}</p>}
                </div>
              ))
            )}
          </section>
          <section className="space-y-2 rounded-2xl border border-border bg-surface/50 p-4">
            <h3 className="text-xs font-semibold text-text">Worker Profiles ({workers.length})</h3>
            {workers.length === 0 ? (
              <p className="text-xs text-text-muted">No worker templates available.</p>
            ) : (
              workers.map((w, i) => (
                <div key={w.id || w.name || i} className="rounded-xl bg-surface/60 px-3 py-2 text-xs">
                  <div className="font-semibold text-text">{w.name || w.id}</div>
                  <div className="text-[11px] text-text-muted">{w.role || w.description || "specialist"}</div>
                </div>
              ))
            )}
          </section>
        </div>
      )}

      {subTab === "board" && <ScrumBoardView />}
    </div>
  );
}

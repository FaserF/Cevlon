import { useCallback, useEffect, useState } from "react";
import { Cpu, Play, RefreshCw, RotateCcw, Send, Sparkles, Square, Terminal } from "lucide-react";
import { apiJson } from "../lib/api";
import {
  AGY_EXECUTION_MODES,
  AGY_RELAY_FALLBACKS,
  applyExecutionModePrefix,
  normalizeAgyMode,
  normalizeAgyRelayFallback,
  type AgyExecutionMode,
  type AgyRelayFallback,
} from "../lib/agyModes";
import { handleTablistKeyDown } from "../lib/useDialogA11y";
import { useOptionalI18n } from "../i18n";
import { HandoffActionButton } from "./handoff/HandoffActionButton";
import { AgentsCodingAgoraPanel } from "./miniapps/AgentsCodingAgoraPanel";
import type { UniversalHandoffPayload } from "../lib/handoffTypes";

type AntigravityTab = "sessions" | "fleet" | "coding" | "agora" | "node";

function formatErr(err: unknown): string {
  return err instanceof Error && err.message ? err.message : String(err || "Unknown error");
}

interface AgyNode {
  id: string;
  name: string;
  state: string;
  online: boolean;
  gemini5hPct?: number;
  activeAccount?: string;
  cliVersion?: string;
}

interface AgyAccount {
  email: string;
  tierLabel: string;
  effectivePct?: number;
  isActive?: boolean;
}

interface PaseoWorker {
  id: string;
  title: string;
  status: string;
  node?: string;
  repo?: string;
}

interface AgySessionSummary {
  id: string;
  title: string;
  node?: string;
  status?: string;
}

function normalizeQuotas(raw: unknown): { nodes: AgyNode[]; accounts: AgyAccount[] } {
  const root = (raw && typeof raw === "object" ? raw : {}) as Record<string, unknown>;
  const activeGlobal = typeof root.active_account === "string" ? root.active_account : "";
  const nodes: AgyNode[] = [];
  if (root.nodes && typeof root.nodes === "object" && !Array.isArray(root.nodes)) {
    for (const [key, val] of Object.entries(root.nodes as Record<string, Record<string, unknown>>)) {
      const online = Boolean(val.online ?? val.state !== "offline");
      nodes.push({
        id: key,
        name: String(val.remote_name ?? val.name ?? key),
        state: String(val.state ?? (online ? "idle" : "offline")),
        online,
        gemini5hPct: typeof val.gemini_5h_pct === "number" ? val.gemini_5h_pct : undefined,
        activeAccount: String(val.active_account ?? activeGlobal),
        cliVersion: typeof val.cli_version === "string" ? val.cli_version : undefined,
      });
    }
  }
  const rawAcc = Array.isArray(root.accounts) ? (root.accounts as Array<Record<string, unknown>>) : [];
  const accounts: AgyAccount[] = rawAcc
    .filter((a) => typeof a.email === "string" && a.email)
    .map((a) => ({
      email: String(a.email),
      tierLabel: String(a.tier_label ?? a.plan_tier ?? "Unknown"),
      effectivePct: typeof a.effective_pct === "number" ? a.effective_pct : typeof a.gemini_5h_pct === "number" ? a.gemini_5h_pct : undefined,
      isActive: Boolean(a.is_active ?? (activeGlobal && a.email === activeGlobal)),
    }));
  return { nodes, accounts };
}

function normalizeWorkers(raw: unknown): PaseoWorker[] {
  const arr = Array.isArray(raw)
    ? raw
    : ((raw as { agents?: unknown[]; workers?: unknown[] } | null)?.agents ??
      (raw as { workers?: unknown[] } | null)?.workers ??
      []);
  return (arr as Array<Record<string, unknown>>)
    .filter((w) => w && (w.id || w.agent_id))
    .map((w) => ({
      id: String(w.id ?? w.agent_id),
      title: String(w.title ?? w.task ?? w.id),
      status: String(w.status ?? "running"),
      node: typeof w.node === "string" ? w.node : undefined,
      repo: typeof w.repo === "string" ? w.repo : undefined,
    }));
}

function normalizeSessions(raw: unknown): AgySessionSummary[] {
  const arr = Array.isArray(raw)
    ? raw
    : ((raw as { sessions?: unknown[]; agents?: unknown[] } | null)?.sessions ??
      (raw as { agents?: unknown[] } | null)?.agents ??
      []);
  return (arr as Array<Record<string, unknown>>)
    .filter((s) => s && (s.id || s.session_id))
    .map((s) => ({
      id: String(s.id ?? s.session_id),
      title: String(s.title ?? s.name ?? s.id),
      node: typeof s.node === "string" ? s.node : undefined,
      status: typeof s.status === "string" ? s.status : "idle",
    }));
}

export function AntigravityView({
  onHandoff,
}: {
  onHandoff?: (payload: UniversalHandoffPayload) => void;
}) {
  const { lang, t } = useOptionalI18n();
  const [tab, setTab] = useState<AntigravityTab>("sessions");
  const [nodes, setNodes] = useState<AgyNode[]>([]);
  const [accounts, setAccounts] = useState<AgyAccount[]>([]);
  const [workers, setWorkers] = useState<PaseoWorker[]>([]);
  const [sessions, setSessions] = useState<AgySessionSummary[]>([]);
  const [selectedSessionId, setSelectedSessionId] = useState<string | null>(null);
  const [draft, setDraft] = useState("");
  const [execMode, setExecMode] = useState<AgyExecutionMode>("standard");
  const [relayFallback, setRelayFallback] = useState<AgyRelayFallback>("off");
  const [loading, setLoading] = useState(false);
  const [statusMsg, setStatusMsg] = useState("");

  const refresh = useCallback(async () => {
    setLoading(true);
    try {
      const [qRes, pRes, sRes, mRes] = await Promise.allSettled([
        apiJson<unknown>("/api/agy/quotas"),
        apiJson<unknown>("/api/paseo/agents"),
        apiJson<unknown>("/api/agents"),
        apiJson<{ default_mode?: string; relay_fallback?: string }>("/api/agy/modes"),
      ]);
      if (qRes.status === "fulfilled") {
        const parsed = normalizeQuotas(qRes.value);
        setNodes(parsed.nodes);
        setAccounts(parsed.accounts);
      }
      if (pRes.status === "fulfilled") setWorkers(normalizeWorkers(pRes.value));
      if (sRes.status === "fulfilled") setSessions(normalizeSessions(sRes.value));
      if (mRes.status === "fulfilled") {
        if (mRes.value.default_mode) setExecMode(normalizeAgyMode(mRes.value.default_mode));
        if (mRes.value.relay_fallback) setRelayFallback(normalizeAgyRelayFallback(mRes.value.relay_fallback));
      }
    } finally {
      setLoading(false);
    }
  }, []);

  const persistModes = useCallback(
    async (next: { default_mode?: AgyExecutionMode; relay_fallback?: AgyRelayFallback }) => {
      try {
        const res = await apiJson<{ ok?: boolean; default_mode?: string; relay_fallback?: string }>("/api/agy/modes", {
          method: "POST",
          body: JSON.stringify(next),
        });
        if (res.default_mode) setExecMode(normalizeAgyMode(res.default_mode));
        if (res.relay_fallback) setRelayFallback(normalizeAgyRelayFallback(res.relay_fallback));
      } catch (err) {
        setStatusMsg(`Failed to save mode preferences: ${formatErr(err)}`);
      }
    },
    [],
  );

  useEffect(() => {
    void refresh();
  }, [refresh]);

  const dispatchTask = async () => {
    const prompt = applyExecutionModePrefix(draft, execMode);
    if (!prompt) return;
    setDraft("");
    try {
      await apiJson("/api/hmas/dispatch", { method: "POST", body: JSON.stringify({ prompt }) });
      setStatusMsg("Task dispatched to Code Agents.");
      await refresh();
    } catch (err) {
      setStatusMsg(`Failed to dispatch task: ${formatErr(err)}`);
    }
  };

  const stopWorker = async (id: string) => {
    try {
      await apiJson(`/api/paseo/agents/${encodeURIComponent(id)}/stop`, { method: "POST", body: "{}" });
      setStatusMsg(`Stopped worker ${id}.`);
      await refresh();
    } catch (err) {
      setStatusMsg(`Failed to stop worker ${id}: ${formatErr(err)}`);
    }
  };

  const triggerNode = async (node: string, action: string) => {
    try {
      await apiJson(`/api/agy/nodes/${encodeURIComponent(node)}/${action}`, { method: "POST", body: "{}" });
      setStatusMsg(`Triggered ${action} on ${node}.`);
      await refresh();
    } catch (err) {
      setStatusMsg(`Failed to trigger ${action} on ${node}: ${formatErr(err)}`);
    }
  };

  const switchAccount = async (email: string, node?: string) => {
    try {
      const payload: Record<string, string> = { account: email, email };
      if (node) payload.node = node;
      await apiJson("/api/agy/switch", { method: "POST", body: JSON.stringify(payload) });
      setStatusMsg(`Switched active account to ${email}${node ? ` on ${node}` : ""}.`);
      await refresh();
    } catch (err) {
      setStatusMsg(`Failed to switch account to ${email}: ${formatErr(err)}`);
    }
  };

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-3">
          <div className="flex h-10 w-10 items-center justify-center rounded-2xl border border-accent/30 bg-accent-soft text-accent-text">
            <Sparkles className="h-5 w-5" aria-hidden="true" />
          </div>
          <div>
            <h1 className="text-xl font-semibold text-text">Antigravity</h1>
            <p className="text-xs text-text-muted">
              {nodes.filter((n) => n.online).length}/{nodes.length} nodes online · {workers.length} Code Agent(s)
            </p>
          </div>
        </div>
        <div className="flex items-center gap-2">
          <HandoffActionButton
            onOpen={onHandoff}
            payload={{ kind: "virtual_app", title: "Antigravity", virtual_app_id: "agents", virtual_app_route: "antigravity" }}
          />
          <button
            type="button"
            onClick={() => void refresh()}
            className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs font-medium text-text hover:border-accent/40"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
            Refresh
          </button>
        </div>
      </div>

      <div role="tablist" aria-label={t("nav.antigravity")} onKeyDown={handleTablistKeyDown} className="flex gap-2 border-b border-border pb-2">
        {(
          [
            ["sessions", `${t("antigravity.tab_sessions")} (${sessions.length + workers.length})`],
            ["coding", "Coding"],
            ["agora", "Agora & Kanban"],
            ["fleet", `${t("antigravity.tab_fleet")} (${nodes.length})`],
            ["node", t("antigravity.tab_node")],
          ] as const
        ).map(([id, label]) => (
          <button
            key={id}
            id={`agy-tab-${id}`}
            type="button"
            role="tab"
            aria-selected={tab === id}
            aria-controls={`agy-panel-${id}`}
            tabIndex={tab === id ? 0 : -1}
            onClick={() => setTab(id)}
            className={`min-h-[36px] rounded-full px-4 py-1.5 text-xs font-semibold transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent ${
              tab === id ? "bg-accent-soft text-accent-text ring-1 ring-accent/45" : "text-text-muted hover:bg-surface hover:text-text"
            }`}
          >
            {label}
          </button>
        ))}
      </div>

      {statusMsg && (
        <div role="status" className="rounded-xl border border-accent/25 bg-accent-soft px-3 py-2 text-xs text-accent-text">
          {statusMsg}
        </div>
      )}

      {tab === "sessions" && (
        <div id="agy-panel-sessions" role="tabpanel" aria-labelledby="agy-tab-sessions" className="grid grid-cols-1 gap-4 lg:grid-cols-3">
          <div className="space-y-2 rounded-2xl border border-border bg-surface p-4 lg:col-span-1">
            <h2 className="text-xs font-semibold uppercase tracking-wider text-text-muted">Sessions &amp; Workers</h2>
            {workers.map((w) => (
              <div key={`w-${w.id}`} className="flex items-center justify-between gap-2 rounded-xl border border-accent/25 bg-accent-soft px-3 py-2">
                <div className="min-w-0">
                  <p className="truncate text-xs font-semibold text-text">{w.title}</p>
                  <p className="text-[11px] text-text-muted">{w.status.toUpperCase()} {w.node ? `· ${w.node}` : ""}</p>
                </div>
                <button type="button" onClick={() => void stopWorker(w.id)} className="min-h-[32px] min-w-[32px] grid place-items-center rounded-lg p-1.5 text-[var(--faserf-err)] hover:bg-err/25" aria-label="Stop worker">
                  <Square className="h-3.5 w-3.5" aria-hidden="true" />
                </button>
              </div>
            ))}
            {sessions.map((s) => (
              <button
                key={s.id}
                type="button"
                onClick={() => setSelectedSessionId(s.id)}
                className={`w-full rounded-xl border px-3 py-2 text-left transition ${
                  selectedSessionId === s.id ? "border-accent/50 bg-accent-soft" : "border-border bg-bg/40 hover:border-border"
                }`}
              >
                <p className="truncate text-xs font-semibold text-text">{s.title}</p>
                <p className="text-[11px] text-text-muted">{s.status ?? "idle"} {s.node ? `· ${s.node}` : ""}</p>
              </button>
            ))}
            {sessions.length === 0 && workers.length === 0 && (
              <p className="py-4 text-xs text-text-muted">No active sessions yet. Dispatch a task on the right.</p>
            )}
          </div>
          <div className="flex flex-col justify-between gap-4 rounded-2xl border border-border bg-surface p-4 lg:col-span-2">
            <div className="space-y-2">
              <h2 className="text-sm font-semibold text-text">
                {selectedSessionId ? `Session ${selectedSessionId}` : "Dispatch New Task"}
              </h2>
              <p className="text-xs text-text-muted">
                Tasks are automatically routed across healthy Antigravity nodes and Paseo Code Agents via Hermes Hub.
              </p>
            </div>
            <div className="space-y-2.5">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex flex-wrap gap-1.5" role="group" aria-label={t("antigravity.execution_mode")}>
                  {AGY_EXECUTION_MODES.map((mode) => (
                    <button
                      key={mode.id}
                      type="button"
                      aria-pressed={execMode === mode.id}
                      onClick={() => {
                        setExecMode(mode.id);
                        void persistModes({ default_mode: mode.id });
                      }}
                      className={`min-h-[28px] rounded-full border px-2.5 py-1 text-[11px] font-medium transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent ${
                        execMode === mode.id
                          ? "border-accent bg-accent-soft text-accent-text"
                          : "border-border bg-bg/50 text-text-muted hover:border-accent/40 hover:text-text"
                      }`}
                    >
                      {lang === "de" ? mode.labelDe : mode.labelEn}
                    </button>
                  ))}
                </div>
                <label className="inline-flex items-center gap-1.5 text-[11px] text-text-muted">
                  <span>{t("antigravity.relay_fallback")}</span>
                  <select
                    aria-label={t("antigravity.relay_fallback")}
                    value={relayFallback}
                    onChange={(e) => {
                      const next = normalizeAgyRelayFallback(e.target.value);
                      setRelayFallback(next);
                      void persistModes({ relay_fallback: next });
                    }}
                    className="min-h-[28px] rounded-lg border border-border bg-bg/60 px-2 text-[11px] text-text focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent"
                  >
                    {AGY_RELAY_FALLBACKS.map((opt) => (
                      <option key={opt.id} value={opt.id}>
                        {lang === "de" ? opt.labelDe : opt.labelEn}
                      </option>
                    ))}
                  </select>
                </label>
              </div>
              <div className="flex gap-2">
                <input
                  type="text"
                  aria-label={t("antigravity.prompt_label")}
                  value={draft}
                  onChange={(e) => setDraft(e.target.value)}
                  onKeyDown={(e) => { if (e.key === "Enter") void dispatchTask(); }}
                  placeholder={t("antigravity.prompt_placeholder")}
                  className="min-h-[40px] flex-1 rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs text-text placeholder:text-text-muted focus:border-accent focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent"
                />
                <button
                  type="button"
                  onClick={() => void dispatchTask()}
                  disabled={!draft.trim()}
                  className="inline-flex min-h-[40px] items-center gap-1.5 rounded-xl bg-accent px-4 py-2 text-xs font-semibold text-on-accent hover:opacity-90 disabled:opacity-40"
                >
                  <Send className="h-3.5 w-3.5" aria-hidden="true" />
                  {t("antigravity.send")}
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {tab === "fleet" && (
        <div id="agy-panel-fleet" role="tabpanel" aria-labelledby="agy-tab-fleet" className="space-y-4">
          {accounts.length > 0 && (
            <div className="rounded-2xl border border-accent/25 bg-accent-soft p-4">
              <h2 className="mb-2 text-xs font-semibold uppercase tracking-wider text-accent-text">Quota Accounts</h2>
              <div className="flex flex-wrap gap-2">
                {accounts.map((acc) => {
                  const targetNode = nodes.find((n) => n.activeAccount === acc.email)?.id ?? nodes.find((n) => n.online)?.id ?? nodes[0]?.id;
                  return (
                    <button
                      key={acc.email}
                      type="button"
                      onClick={() => void switchAccount(acc.email, targetNode)}
                      className={`rounded-xl border px-3 py-1.5 text-xs transition ${
                        acc.isActive ? "border-accent bg-accent/25 text-text" : "border-border bg-surface text-text-muted hover:text-text"
                      }`}
                    >
                      {acc.email} · {acc.tierLabel} ({Math.round(acc.effectivePct ?? 0)}%)
                    </button>
                  );
                })}
              </div>
            </div>
          )}
          <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
            {nodes.map((node) => {
              const pct = Math.max(0, Math.min(100, Math.round(node.gemini5hPct ?? 0)));
              return (
                <div key={node.id} className="space-y-3 rounded-2xl border border-border bg-surface p-4">
                  <div className="flex items-center justify-between gap-2">
                    <div>
                      <h3 className="text-sm font-semibold text-text">{node.name}</h3>
                      <p className="text-xs text-text-muted">{node.activeAccount || "No account"} {node.cliVersion ? `· v${node.cliVersion}` : ""}</p>
                    </div>
                    <span className={`rounded-full px-2.5 py-0.5 text-[11px] font-semibold ${node.online ? "bg-ok-soft text-ok" : "bg-surface-2 text-text-muted"}`}>
                      {node.state.toUpperCase()} · {pct}%
                    </span>
                  </div>
                  <div className="h-1.5 w-full overflow-hidden rounded-full bg-bg">
                    <div className="h-full rounded-full bg-accent" style={{ width: `${pct}%` }} />
                  </div>
                  <div className="flex gap-2">
                    <button type="button" onClick={() => void triggerNode(node.id, "start")} className="inline-flex flex-1 items-center justify-center gap-1 rounded-xl border border-border bg-bg/50 px-3 py-1.5 text-xs text-text hover:border-accent/40">
                      <Play className="h-3.5 w-3.5" aria-hidden="true" /> Wake
                    </button>
                    <button type="button" onClick={() => void triggerNode(node.id, "restart")} className="inline-flex flex-1 items-center justify-center gap-1 rounded-xl border border-border bg-bg/50 px-3 py-1.5 text-xs text-text hover:border-accent/40">
                      <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" /> Restart
                    </button>
                  </div>
                </div>
              );
            })}
          </div>
          {nodes.length === 0 && <p className="text-xs text-text-muted">No fleet nodes reported by Hermes Hub.</p>}
        </div>
      )}

      {tab === "coding" && (
        <div id="agy-panel-coding" role="tabpanel" aria-labelledby="agy-tab-coding">
          <AgentsCodingAgoraPanel mode="coding" />
        </div>
      )}

      {tab === "agora" && (
        <div id="agy-panel-agora" role="tabpanel" aria-labelledby="agy-tab-agora">
          <AgentsCodingAgoraPanel mode="agora" />
        </div>
      )}

      {tab === "node" && (
        <div id="agy-panel-node" role="tabpanel" aria-labelledby="agy-tab-node" className="rounded-2xl border border-border bg-surface p-5 space-y-3">
          <div className="flex items-center gap-2 text-text">
            <Cpu className="h-4 w-4 text-accent-text" aria-hidden="true" />
            <h2 className="text-sm font-semibold">Runtime &amp; Local Nodes</h2>
          </div>
          <p className="text-xs text-text-muted">
            Android 17+ AVF Debian node controls live natively on your Pixel phone. On Web, this surface connects directly to Hermes Hub (`/api/agy/quotas`, `/api/agents`, `/api/paseo/agents`).
          </p>
          <div className="flex items-center gap-2 rounded-xl border border-border bg-bg/50 px-3 py-2 text-xs text-text-muted">
            <Terminal className="h-4 w-4 text-accent-text" aria-hidden="true" />
            <span>{nodes.length} fleet node(s) · {workers.length} active Code Agent worker(s)</span>
          </div>
        </div>
      )}
    </div>
  );
}

// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Cpu, Mic, Play, RefreshCw, RotateCcw, Send, Sparkles, Terminal } from "lucide-react";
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
import {
  computeFleetCounts,
  filterFleetRoots,
  normalizeFleetSessions,
  normalizeQuotas,
  type AgyAccount,
  type AgyNode,
  type FleetSessionItem,
  type FleetSessionSource,
  type TriageFilter,
} from "../lib/agyFleetTypes";
import { handleTablistKeyDown } from "../lib/useDialogA11y";
import { useOptionalI18n } from "../i18n";
import { HandoffActionButton } from "./handoff/HandoffActionButton";
import type { UniversalHandoffPayload } from "../lib/handoffTypes";
import { AgentsCodingAgoraPanel } from "./miniapps/AgentsCodingAgoraPanel";
import { AgySessionTriageCard } from "./AgySessionTriageCard";
import { ScrumBoardView } from "./scrum/ScrumBoardView";
type AntigravityTab = "sessions" | "scrum" | "fleet" | "coding" | "agora" | "node";

function formatErr(err: unknown): string {
  return err instanceof Error && err.message ? err.message : String(err || "Unknown error");
}

const AGY_TABS: readonly AntigravityTab[] = ["sessions", "scrum", "fleet", "coding", "agora", "node"];
export function AntigravityView({ onHandoff, initialTab }: { onHandoff?: (payload: UniversalHandoffPayload) => void; initialTab?: string | null }) {
  const { lang, t } = useOptionalI18n();
  const [tab, setTab] = useState<AntigravityTab>(AGY_TABS.includes(initialTab as AntigravityTab) ? (initialTab as AntigravityTab) : "sessions");
  useEffect(() => { if (initialTab && AGY_TABS.includes(initialTab as AntigravityTab)) setTab(initialTab as AntigravityTab); }, [initialTab]);
  const [nodes, setNodes] = useState<AgyNode[]>([]);
  const [accounts, setAccounts] = useState<AgyAccount[]>([]);
  const [sessions, setSessions] = useState<FleetSessionItem[]>([]);
  const [triageFilter, setTriageFilter] = useState<TriageFilter>("all");
  const [sourceFilter, setSourceFilter] = useState<"all" | FleetSessionSource>("all");
  const [search, setSearch] = useState("");
  const [draft, setDraft] = useState("");
  const [dictating, setDictating] = useState(false);
  const speechRecRef = useRef<{ stop: () => void } | null>(null);
  useEffect(() => () => { try { speechRecRef.current?.stop(); } catch { /* ignore */ } speechRecRef.current = null; }, []);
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
      const merged: FleetSessionItem[] = [];
      const seen = new Set<string>();
      if (sRes.status === "fulfilled") {
        for (const item of normalizeFleetSessions(sRes.value, "agy")) {
          seen.add(item.session_id);
          merged.push(item);
        }
      }
      if (pRes.status === "fulfilled") {
        for (const item of normalizeFleetSessions(pRes.value, "paseo")) {
          if (!seen.has(item.session_id)) merged.push(item);
        }
      }
      setSessions(merged);
      if (mRes.status === "fulfilled") {
        if (mRes.value.default_mode) setExecMode(normalizeAgyMode(mRes.value.default_mode));
        if (mRes.value.relay_fallback) setRelayFallback(normalizeAgyRelayFallback(mRes.value.relay_fallback));
      }
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void refresh();
  }, [refresh]);

  const counts = useMemo(() => computeFleetCounts(sessions), [sessions]);
  const attentionTotal = counts.needs_input + counts.waiting_approval + counts.blocked_quota + counts.error;
  const swarmTotal = useMemo(
    () => sessions.filter((s) => s.source === "swarm" || Boolean(s.swarm_role) || s.child_session_ids.length > 0).length,
    [sessions],
  );
  const byId = useMemo(() => new Map(sessions.map((s) => [s.session_id, s])), [sessions]);
  const filteredRoots = useMemo(
    () => filterFleetRoots(sessions, triageFilter, sourceFilter, search),
    [sessions, triageFilter, sourceFilter, search],
  );

  const persistModes = async (next: { default_mode?: AgyExecutionMode; relay_fallback?: AgyRelayFallback }) => {
    try {
      const res = await apiJson<{ default_mode?: string; relay_fallback?: string }>("/api/agy/modes", {
        method: "POST",
        body: JSON.stringify(next),
      });
      if (res.default_mode) setExecMode(normalizeAgyMode(res.default_mode));
      if (res.relay_fallback) setRelayFallback(normalizeAgyRelayFallback(res.relay_fallback));
    } catch (err) {
      setStatusMsg(`Failed to save mode: ${formatErr(err)}`);
    }
  };

  const dispatchTask = async () => {
    const rawDraft = draft;
    const prompt = applyExecutionModePrefix(rawDraft, execMode);
    if (!prompt) return;
    setDraft("");
    try {
      await apiJson("/api/hmas/dispatch", { method: "POST", body: JSON.stringify({ prompt }) });
      setStatusMsg("Task dispatched to fleet.");
    } catch (err) { setDraft((cur) => (cur.trim() ? cur : rawDraft)); setStatusMsg(`Dispatch failed: ${formatErr(err)}`); return; }
    try { await refresh(); } catch { setStatusMsg("Task dispatched to fleet, but list refresh failed."); }
  };

  const answerOption = async (s: FleetSessionItem, optionIndex: number, label: string) => {
    try {
      await apiJson(`/api/agy/sessions/${encodeURIComponent(s.session_id)}/answer`, {
        method: "POST",
        body: JSON.stringify({ option_indices: [optionIndex], text: label }),
      });
      setStatusMsg(`Answered "${label}" on ${s.title}.`);
      await refresh();
    } catch (err) {
      setStatusMsg(`Answer failed: ${formatErr(err)}`);
    }
  };

  const approveSession = async (s: FleetSessionItem, approve: boolean) => {
    try {
      await apiJson(`/api/agy/sessions/${encodeURIComponent(s.session_id)}/answer`, {
        method: "POST",
        body: JSON.stringify({ approve }),
      });
      setStatusMsg(`${approve ? "Approved" : "Rejected"} ${s.title}.`);
      await refresh();
    } catch (err) {
      setStatusMsg(`Approval failed: ${formatErr(err)}`);
    }
  };

  const lifecycleAction = async (
    s: FleetSessionItem,
    action: "pin" | "unpin" | "archive" | "unarchive" | "mute" | "unmute" | "cancel" | "handoff",
  ) => {
    try {
      if (action === "cancel" && s.source === "paseo") {
        await apiJson(`/api/paseo/agents/${encodeURIComponent(s.session_id)}/stop`, { method: "POST", body: "{}" });
      } else if (action === "handoff" && onHandoff) {
        onHandoff({ kind: "virtual_app", title: s.title, uri: `faserf-app://agents?session_id=${encodeURIComponent(s.session_id)}` } as unknown as UniversalHandoffPayload);
        return;
      } else {
        await apiJson(`/api/agy/sessions/${encodeURIComponent(s.session_id)}/${action}`, { method: "POST", body: "{}" });
      }
      setStatusMsg(`${action} completed on ${s.title}.`);
      await refresh();
    } catch (err) {
      setStatusMsg(`Action ${action} failed: ${formatErr(err)}`);
    }
  };

  const triggerNode = async (node: string, action: string) => {
    try {
      await apiJson(`/api/agy/nodes/${encodeURIComponent(node)}/${action}`, { method: "POST", body: "{}" });
      setStatusMsg(`Triggered ${action} on ${node}.`);
      await refresh();
    } catch (err) {
      setStatusMsg(`Failed to trigger ${action}: ${formatErr(err)}`);
    }
  };

  const switchAccount = async (email: string, node?: string) => {
    try {
      const payload: Record<string, string> = { account: email, email };
      if (node) payload.node = node;
      await apiJson("/api/agy/switch", { method: "POST", body: JSON.stringify(payload) });
      setStatusMsg(`Switched active account to ${email}.`);
      await refresh();
    } catch (err) {
      setStatusMsg(`Switch failed: ${formatErr(err)}`);
    }
  };

  const canDictate = typeof window !== "undefined" && ("SpeechRecognition" in window || "webkitSpeechRecognition" in window);
  const startDictation = () => {
    if (speechRecRef.current) { try { speechRecRef.current.stop(); } catch { /* ignore */ } speechRecRef.current = null; setDictating(false); return; }
    const w = window as unknown as Record<string, (new () => { lang: string; onresult: (e: unknown) => void; onend: () => void; onerror: () => void; start: () => void; stop: () => void }) | undefined>;
    const SR = w.SpeechRecognition ?? w.webkitSpeechRecognition;
    if (!SR) return;
    const rec = new SR();
    rec.lang = navigator.language || "en-US";
    speechRecRef.current = rec;
    rec.onresult = (ev: unknown) => {
      if (speechRecRef.current !== rec) return;
      const txt = (ev as { results?: Array<Array<{ transcript?: string }>> })?.results?.[0]?.[0]?.transcript ?? "";
      if (txt) setDraft((d) => (d ? `${d} ${txt}` : txt));
    };
    rec.onend = () => { if (speechRecRef.current === rec) { speechRecRef.current = null; setDictating(false); } };
    rec.onerror = () => { if (speechRecRef.current === rec) { speechRecRef.current = null; setDictating(false); } };
    try { setDictating(true); rec.start(); } catch { speechRecRef.current = null; setDictating(false); }
  };

  const tabs: Array<{ id: AntigravityTab; label: string }> = [
    { id: "sessions", label: `Sessions${attentionTotal > 0 ? ` (${attentionTotal})` : ""}` },
    { id: "scrum", label: "Scrum Board" }, { id: "coding", label: "Coding" }, { id: "agora", label: "Agora" },
    { id: "fleet", label: "Fleet & Quota" }, { id: "node", label: "Node" },
  ];
  const triageChips: Array<{ id: TriageFilter; label: string; count: number }> = [
    { id: "all", label: "All", count: counts.total }, { id: "needs_attention", label: "Attention", count: attentionTotal },
    { id: "running", label: "Running", count: counts.running }, { id: "swarms", label: "Swarms", count: swarmTotal },
    { id: "done", label: "Done", count: counts.done }, { id: "archived", label: "Archived", count: counts.archived },
  ];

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
              {nodes.filter((n) => n.online).length}/{nodes.length} nodes online · {counts.total} session(s)
            </p>
          </div>
        </div>
        <div className="flex items-center gap-2">
          {onHandoff && (
            <HandoffActionButton
              payload={{ kind: "virtual_app", title: "Antigravity" } as unknown as UniversalHandoffPayload}
              onOpen={onHandoff}
            />
          )}
          <button
            type="button"
            onClick={() => void refresh()}
            disabled={loading}
            className="inline-flex min-h-[44px] items-center gap-1.5 rounded-xl border border-border bg-surface px-3.5 text-xs font-medium text-text hover:border-accent/40 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
            Refresh
          </button>
        </div>
      </div>

      {statusMsg && (
        <div role="status" className="rounded-xl border border-border bg-surface px-3 py-2 text-xs text-text-muted">
          {statusMsg}
        </div>
      )}

      <div
        role="tablist"
        aria-label="Antigravity Workspace"
        className="flex flex-wrap gap-2"
        onKeyDown={(e) => handleTablistKeyDown(e)}
      >
        {tabs.map((item) => (
          <button
            key={item.id}
            id={`agy-tab-${item.id}`}
            role="tab"
            type="button"
            aria-selected={tab === item.id}
            aria-controls={`agy-panel-${item.id}`}
            onClick={() => setTab(item.id)}
            className={`min-h-[44px] rounded-xl border px-4 text-xs font-semibold focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent ${
              tab === item.id ? "border-accent bg-accent text-on-accent" : "border-border bg-surface text-text-muted hover:text-text"
            }`}
          >
            {item.label}
          </button>
        ))}
      </div>

      {tab === "sessions" && (
        <div id="agy-panel-sessions" role="tabpanel" aria-labelledby="agy-tab-sessions" className="space-y-4">
          <div className="flex flex-wrap gap-2" role="tablist" aria-label="Session triage filters">
            {triageChips.map((chip) => (
              <button
                key={chip.id}
                type="button"
                role="tab"
                aria-selected={triageFilter === chip.id}
                onClick={() => setTriageFilter(chip.id)}
                className={`inline-flex min-h-[44px] items-center gap-2 rounded-xl border px-3.5 text-xs font-medium tabular-nums focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent ${
                  triageFilter === chip.id
                    ? "border-accent bg-accent text-on-accent"
                    : "border-border bg-surface text-text hover:border-accent/40"
                }`}
              >
                <span>{chip.label}</span>
                <span className="font-bold opacity-85">{chip.count}</span>
              </button>
            ))}
          </div>

          <div className="flex flex-wrap items-center gap-2">
            {(["all", "agy", "swarm", "paseo", "hermes"] as const).map((src) => (
              <button
                key={src}
                type="button"
                onClick={() => setSourceFilter(src)}
                className={`min-h-[36px] rounded-lg border px-2.5 text-[11px] font-semibold uppercase focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent ${
                  sourceFilter === src ? "border-accent bg-accent-soft text-accent-text" : "border-border bg-surface text-text-muted"
                }`}
              >
                {src === "all" ? "All Sources" : src}
              </button>
            ))}
            <input
              type="search"
              aria-label="Search sessions"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Search chats, summaries, nodes…"
              className="min-h-[44px] flex-1 min-w-[180px] rounded-xl border border-border bg-surface px-3 text-xs text-text placeholder:text-text-muted focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent"
            />
          </div>

          <div className="grid grid-cols-1 gap-3 lg:grid-cols-2">
            {filteredRoots.map((session) => (
              <AgySessionTriageCard
                key={session.session_id}
                session={session}
                childrenSessions={session.child_session_ids.map((cid) => byId.get(cid)).filter((x): x is FleetSessionItem => Boolean(x))}
                onAnswerOption={(s, idx, label) => void answerOption(s, idx, label)}
                onApprove={(s, ok) => void approveSession(s, ok)}
                onLifecycle={(s, action) => void lifecycleAction(s, action)}
              />
            ))}
          </div>
          {filteredRoots.length === 0 && (
            <p className="rounded-2xl border border-border bg-surface p-6 text-center text-xs text-text-muted">
              No matching sessions. Adjust filters or dispatch a new task below.
            </p>
          )}

          <div className="rounded-2xl border border-border bg-surface p-4 space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex flex-wrap gap-1.5">
                {AGY_EXECUTION_MODES.map((m) => (
                  <button
                    key={m.id}
                    type="button"
                    onClick={() => { setExecMode(m.id); void persistModes({ default_mode: m.id }); }}
                    className={`min-h-[32px] rounded-lg border px-2.5 text-[11px] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent ${
                      execMode === m.id ? "border-accent bg-accent-soft text-accent-text" : "border-border bg-bg/50 text-text-muted"
                    }`}
                  >
                    {lang === "de" ? m.labelDe : m.labelEn}
                  </button>
                ))}
              </div>
              <select
                aria-label={t("antigravity.relay_fallback")}
                value={relayFallback}
                onChange={(e) => { const next = normalizeAgyRelayFallback(e.target.value); setRelayFallback(next); void persistModes({ relay_fallback: next }); }}
                className="min-h-[36px] rounded-lg border border-border bg-bg/60 px-2 text-[11px] text-text focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent"
              >
                {AGY_RELAY_FALLBACKS.map((opt) => (
                  <option key={opt.id} value={opt.id}>{lang === "de" ? opt.labelDe : opt.labelEn}</option>
                ))}
              </select>
            </div>
            <div className="flex gap-2">
              {canDictate && (
                <button
                  type="button"
                  aria-label="Voice dictation"
                  onClick={startDictation}
                  className={`inline-flex min-h-[44px] min-w-[44px] items-center justify-center rounded-xl border ${
                    dictating ? "border-red-500 text-red-400" : "border-border bg-bg/50 text-text"
                  }`}
                >
                  <Mic className="h-4 w-4" aria-hidden="true" />
                </button>
              )}
              <input
                type="text"
                aria-label={t("antigravity.prompt_label")}
                value={draft}
                onChange={(e) => setDraft(e.target.value)}
                onKeyDown={(e) => { if (e.key === "Enter") void dispatchTask(); }}
                placeholder={t("antigravity.prompt_placeholder")}
                className="min-h-[44px] flex-1 rounded-xl border border-border bg-bg/60 px-3 text-xs text-text placeholder:text-text-muted focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent"
              />
              <button
                type="button"
                onClick={() => void dispatchTask()}
                disabled={!draft.trim()}
                className="inline-flex min-h-[44px] items-center gap-1.5 rounded-xl bg-accent px-4 text-xs font-semibold text-on-accent disabled:opacity-40"
              >
                <Send className="h-3.5 w-3.5" aria-hidden="true" />
                {t("antigravity.send")}
              </button>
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
                      className={`min-h-[40px] rounded-xl border px-3 text-xs ${
                        acc.isActive ? "border-accent bg-accent/25 text-text" : "border-border bg-surface text-text-muted"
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
                      <p className="text-xs text-text-muted">{node.activeAccount || "No account"}{node.cliVersion ? ` · v${node.cliVersion}` : ""}</p>
                    </div>
                    <span className="rounded-full bg-surface-2 px-2.5 py-0.5 text-[11px] font-semibold tabular-nums text-text">
                      {node.state.toUpperCase()} · {pct}%
                    </span>
                  </div>
                  <div className="h-1.5 w-full overflow-hidden rounded-full bg-bg">
                    <div className="h-full rounded-full bg-accent" style={{ width: `${pct}%` }} />
                  </div>
                  <div className="flex gap-2">
                    <button type="button" onClick={() => void triggerNode(node.id, "start")} className="inline-flex min-h-[40px] flex-1 items-center justify-center gap-1 rounded-xl border border-border bg-bg/50 text-xs text-text">
                      <Play className="h-3.5 w-3.5" aria-hidden="true" /> Wake
                    </button>
                    <button type="button" onClick={() => void triggerNode(node.id, "restart")} className="inline-flex min-h-[40px] flex-1 items-center justify-center gap-1 rounded-xl border border-border bg-bg/50 text-xs text-text">
                      <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" /> Restart
                    </button>
                  </div>
                </div>
              );
            })}
          </div>
        </div>
      )}

      {tab === "scrum" && (
        <div id="agy-panel-scrum" role="tabpanel" aria-labelledby="agy-tab-scrum"><ScrumBoardView /></div>
      )}
      {(tab === "coding" || tab === "agora") && (
        <div id={`agy-panel-${tab}`} role="tabpanel" aria-labelledby={`agy-tab-${tab}`}><AgentsCodingAgoraPanel mode={tab} /></div>
      )}
      {tab === "node" && (
        <div id="agy-panel-node" role="tabpanel" aria-labelledby="agy-tab-node" className="space-y-3 rounded-2xl border border-border bg-surface p-5">
          <div className="flex items-center gap-2 text-text">
            <Cpu className="h-4 w-4 text-accent-text" aria-hidden="true" />
            <h2 className="text-sm font-semibold">Runtime &amp; Local Nodes</h2>
          </div>
          <div className="flex items-center gap-2 rounded-xl border border-border bg-bg/50 px-3 py-2 text-xs text-text-muted">
            <Terminal className="h-4 w-4 text-accent-text" aria-hidden="true" />
            <span>{nodes.length} fleet node(s) · {counts.total} unified session(s)</span>
          </div>
        </div>
      )}
    </div>
  );
}

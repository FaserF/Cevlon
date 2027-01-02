import React, { useCallback, useEffect, useRef, useState } from "react";
import { Mic, Pin, RefreshCw, RotateCcw, Send } from "lucide-react";
import { useI18n } from "../i18n";
import { apiJson, fetchAgents, fetchTopology } from "../lib/api";
import { hasSessionAuth } from "../lib/sessionAuth";
import { ExternalPanelEmbed } from "./miniapps/ExternalPanelEmbed";
import {
  fetchChatThreads,
  fetchThreadMessages,
  runThreadAction,
  sendThreadMessage,
  subscribeThreadStream,
} from "../lib/chatApi";
import {
  CANONICAL_TOPICS,
  type ChatMessageDTO,
  type ChatThreadDTO,
  type InlineActionSpec,
} from "../lib/chatTypes";
import { ThreadMessageBubble } from "./ThreadMessageBubble";
import { HandoffActionButton } from "./handoff/HandoffActionButton";
import type { UniversalHandoffPayload } from "../lib/handoffTypes";

function buildFallbackThreads(tr: (key: string) => string): ChatThreadDTO[] {
  return CANONICAL_TOPICS.map((t) => ({
    thread_id: `sp_local_${t.slug}`,
    title: t.title,
    topic_slug: t.slug,
    badge: t.badge,
    persona: `Hermes · ${t.title}`,
    rbac_role: "member",
    unread_count: 0,
    pinned_card: {
      badge: t.badge,
      title: `${t.title} · ${tr("hermes.pin_title_suffix")}`,
      lead: tr("hermes.pin_lead"),
    },
  }));
}

interface TopologyNodeSummary {
  id: string;
  label: string;
  sublabel?: string;
  category?: string;
  status?: string;
  tier?: number;
}

interface TopologyPayload {
  nodes?: TopologyNodeSummary[];
}

export function HermesView({
  onHandoff,
  initialPrompt,
  onInitialPromptConsumed,
}: {
  onHandoff?: (payload: UniversalHandoffPayload) => void;
  initialPrompt?: string | null;
  onInitialPromptConsumed?: () => void;
} = {}) {
  const { t } = useI18n();
  const [threads, setThreads] = useState<ChatThreadDTO[]>(() => buildFallbackThreads(t));
  const [activeId, setActiveId] = useState<string>("sp_local_assistant");
  const [messages, setMessages] = useState<ChatMessageDTO[]>([]);
  const [draftStream, setDraftStream] = useState<string>("");
  const [prompt, setPrompt] = useState("");
  const [sending, setSending] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);
  const [pendingConfirm, setPendingConfirm] = useState<{ msgId: string; actionId: string; token: string } | null>(null);
  const [showFleet, setShowFleet] = useState(false);
  const [agents, setAgents] = useState<string | null>(null);
  const [topology, setTopology] = useState<TopologyPayload | null>(null);

  useEffect(() => {
    if (initialPrompt && initialPrompt.trim()) {
      setPrompt(initialPrompt);
      onInitialPromptConsumed?.();
    }
  }, [initialPrompt, onInitialPromptConsumed]);

  const activeThread = threads.find((th) => th.thread_id === activeId) ?? threads[0];

  const loadWorkspace = useCallback(async () => {
    if (!(await hasSessionAuth())) return;
    try {
      const list = await fetchChatThreads();
      if (list.length > 0) {
        setThreads(list);
        setActiveId((prev) => (list.some((x) => x.thread_id === prev) ? prev : list[0].thread_id));
      }
    } catch {
      // Keep canonical 10 fallback topics when offline
    }
    fetchAgents().then((d) => setAgents(JSON.stringify(d, null, 2))).catch(() => setAgents(null));
    fetchTopology()
      .then((d) => {
        if (d && typeof d === "object" && Array.isArray((d as TopologyPayload).nodes)) {
          setTopology(d as TopologyPayload);
        } else {
          setTopology(null);
        }
      })
      .catch(() => setTopology(null));
  }, []);

  useEffect(() => {
    void loadWorkspace();
  }, [loadWorkspace]);

  useEffect(() => {
    if (!activeThread?.thread_id) return;
    let cancelled = false;
    setDraftStream("");
    void hasSessionAuth()
      .then((authed) => {
        if (cancelled || !authed) return;
        return fetchThreadMessages(activeThread.thread_id).then((res) => {
          if (!cancelled) setMessages(res.messages);
        });
      })
      .catch(() => { if (!cancelled) setMessages([]); });
    return () => { cancelled = true; };
  }, [activeThread?.thread_id]);

  const activeIdRef = useRef(activeId);
  useEffect(() => { activeIdRef.current = activeId; }, [activeId]);

  useEffect(() => {
    let cancelled = false;
    let unsub: (() => void) | null = null;
    void hasSessionAuth()
      .then((authed) => {
        if (cancelled || !authed) return;
        unsub = subscribeThreadStream({
          onDraft: (d) => {
            if (d.thread_id === activeIdRef.current && typeof d.text === "string") setDraftStream(d.text);
          },
          onMessage: (m) => {
            if (m.thread_id !== activeIdRef.current) return;
            setDraftStream("");
            setMessages((prev) => (prev.some((x) => x.msg_id === m.msg_id) ? prev : [...prev, m]));
          },
          onActionSync: (sync) => {
            if (!sync.message_id || !sync.resolved_by) return;
            setMessages((prev) =>
              prev.map((m) => (m.msg_id === sync.message_id ? { ...m, resolved_by: sync.resolved_by } : m)),
            );
          },
          onPinUpdate: (pin) => {
            if (!pin.thread_id) return;
            setThreads((prev) =>
              prev.map((th) => (th.thread_id === pin.thread_id ? { ...th, pinned_card: pin.pinned_card } : th)),
            );
          },
        });
      })
      .catch(() => undefined);
    return () => {
      cancelled = true;
      unsub?.();
    };
  }, []);

  const onSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    const text = prompt.trim();
    if (!text || !activeThread || sending) return;
    setSending(true);
    setPrompt("");
    const optimistic: ChatMessageDTO = {
      msg_id: `tmp_${Date.now()}`,
      thread_id: activeThread.thread_id,
      role: "user",
      content: text,
    };
    setMessages((prev) => [...prev, optimistic]);
    try {
      const reply = await sendThreadMessage(activeThread.thread_id, text, (d) => setDraftStream(d));
      setDraftStream("");
      if (reply) {
        setMessages((prev) => (prev.some((x) => x.msg_id === reply.msg_id) ? prev : [...prev, reply]));
      }
    } catch {
      setPrompt((cur) => (cur.trim() ? cur : text));
      setMessages((prev) => [
        ...prev.filter((x) => x.msg_id !== optimistic.msg_id),
        { msg_id: `err_${Date.now()}`, thread_id: activeThread.thread_id, role: "assistant", content: t("common.error") },
      ]);
    } finally {
      setSending(false);
    }
  };

  const handleAction = async (msg: ChatMessageDTO, action: InlineActionSpec) => {
    setActionError(null);
    try {
      const res = await runThreadAction(msg.thread_id, {
        message_id: msg.msg_id,
        action_id: action.callback_data ?? action.id,
      });
      if (res.requires_confirmation && res.confirm_token) {
        setPendingConfirm({ msgId: msg.msg_id, actionId: action.callback_data ?? action.id, token: res.confirm_token });
        return;
      }
      if (res.ok && res.resolved_by) {
        setMessages((prev) => prev.map((m) => (m.msg_id === msg.msg_id ? { ...m, resolved_by: res.resolved_by } : m)));
      }
    } catch (err) {
      setActionError(err instanceof Error ? err.message : t("common.error"));
    }
  };

  const handleConfirm = async (msg: ChatMessageDTO, actionId: string, token: string) => {
    setPendingConfirm(null);
    setActionError(null);
    try {
      const res = await runThreadAction(msg.thread_id, {
        message_id: msg.msg_id,
        action_id: actionId,
        confirm_token: token,
      });
      if (res.ok && res.resolved_by) {
        setMessages((prev) => prev.map((m) => (m.msg_id === msg.msg_id ? { ...m, resolved_by: res.resolved_by } : m)));
      }
    } catch (err) {
      setActionError(err instanceof Error ? err.message : t("common.error"));
    }
  };

  const [voiceReply, setVoiceReply] = useState<{ text: string; receiptId?: string; action?: string } | null>(null);

  const sendVoiceQuery = async () => {
    const q = prompt.trim();
    if (!q || sending) return;
    setSending(true);
    setActionError(null);
    try {
      const res = await apiJson<{ reply?: string; text?: string; receipt?: { receipt_id?: string; action?: string } }>(
        "/api/v1/voice/talker",
        { method: "POST", body: JSON.stringify({ text: q, surface: "web" }) },
      );
      setVoiceReply({
        text: res.reply || res.text || "Done.",
        receiptId: res.receipt?.receipt_id,
        action: res.receipt?.action,
      });
      setPrompt("");
    } catch (err) {
      setActionError(err instanceof Error ? err.message : t("common.error"));
    } finally {
      setSending(false);
    }
  };

  const undoVoiceReceipt = async (receiptId: string) => {
    try {
      await apiJson(`/api/v1/receipts/${encodeURIComponent(receiptId)}/rollback`, { method: "POST" });
      setVoiceReply(null);
    } catch (err) {
      setActionError(err instanceof Error ? err.message : t("common.error"));
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h1 className="text-xl font-semibold text-text">{t("hermes.title")}</h1>
          <p className="text-sm text-text-muted">{t("hermes.subtitle")}</p>
        </div>
        <div className="flex gap-2">
          <HandoffActionButton
            onOpen={onHandoff}
            payload={{
              kind: "virtual_app",
              title: activeThread ? `${t("hermes.title")} · ${activeThread.title}` : t("hermes.title"),
              virtual_app_id: "hermes",
              virtual_app_route: "hermes",
              virtual_app_state_json: JSON.stringify({ thread_id: activeThread?.thread_id, topic: activeThread?.topic_slug }),
            }}
          />
          <button
            type="button"
            onClick={() => setShowFleet((v) => !v)}
            aria-label={t("hermes.agents")}
            title={t("hermes.agents")}
            className="rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text hover:bg-surface-2"
          >
            {t("hermes.agents")}
          </button>
          <button
            type="button"
            onClick={() => void loadWorkspace()}
            aria-label={t("hermes.refresh")}
            title={t("hermes.refresh")}
            className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text hover:bg-surface-2"
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
            {t("hermes.refresh")}
          </button>
        </div>
      </div>

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-[240px_1fr]">
        <aside className="space-y-1.5 rounded-2xl border border-border bg-surface/60 p-3">
          {threads.map((th) => {
            const active = th.thread_id === activeThread?.thread_id;
            return (
              <button
                key={th.thread_id}
                type="button"
                onClick={() => setActiveId(th.thread_id)}
                aria-label={t("hermes.open_topic", { title: th.title })}
                title={th.title}
                aria-current={active ? "true" : undefined}
                className={`flex w-full items-center justify-between rounded-xl px-3 py-2 text-left text-xs transition ${
                  active
                    ? "bg-accent-soft text-accent-text border border-accent/30"
                    : "border border-transparent text-text-muted hover:bg-surface-2/70"
                }`}
              >
                <span className="truncate font-medium">{th.badge ?? th.title}</span>
                <span className="flex items-center gap-1">
                  {th.rbac_role && (
                    <span className="rounded bg-surface-2 px-1.5 py-0.5 text-[10px] uppercase text-text-muted">
                      {th.rbac_role}
                    </span>
                  )}
                  {(th.unread_count ?? 0) > 0 && (
                    <span className="rounded-full bg-accent px-1.5 text-[10px] font-bold text-on-accent">
                      {th.unread_count}
                    </span>
                  )}
                </span>
              </button>
            );
          })}
        </aside>

        <section className="flex min-h-[420px] flex-col rounded-2xl border border-border bg-surface/50 p-4">
          {actionError && (
            <div role="alert" className="mb-3 rounded-xl border border-err/30 bg-err-soft px-3 py-2 text-xs text-err">
              {actionError}
            </div>
          )}

          {activeThread?.pinned_card && (
            <div className="mb-3 flex items-start gap-2 rounded-xl border border-accent/25 bg-accent-soft px-3 py-2 text-xs text-accent-text">
              <Pin className="mt-0.5 h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
              <div>
                <div className="font-semibold">{activeThread.pinned_card.title}</div>
                {activeThread.pinned_card.lead && <div className="text-text-muted">{activeThread.pinned_card.lead}</div>}
              </div>
            </div>
          )}

          <div className="flex-1 space-y-3 overflow-y-auto pr-1">
            {messages.length === 0 && !draftStream && (
              <div className="rounded-xl border border-dashed border-border p-6 text-center text-xs text-text-muted">
                {t("hermes.empty_thread", { topic: activeThread?.badge ?? activeThread?.title ?? "Hermes" })}
              </div>
            )}
            {messages.map((m) => (
              <ThreadMessageBubble
                key={m.msg_id}
                msg={m}
                pendingConfirm={pendingConfirm?.msgId === m.msg_id ? pendingConfirm : null}
                onAction={(msg, act) => void handleAction(msg, act)}
                onConfirm={(msg, aid, tok) => void handleConfirm(msg, aid, tok)}
                onCancelConfirm={() => setPendingConfirm(null)}
              />
            ))}
            {draftStream && (
              <div className="flex justify-start">
                <div className="max-w-[85%] rounded-2xl border border-accent/25 bg-accent-soft px-4 py-3 text-sm text-text whitespace-pre-wrap">
                  {draftStream}
                  <span className="ml-1 inline-block h-3 w-1.5 animate-pulse bg-accent align-middle" />
                </div>
              </div>
            )}
          </div>

          {voiceReply && (
            <div className="mb-3 flex flex-wrap items-center justify-between gap-2 rounded-xl border border-accent/30 bg-accent-soft px-3 py-2 text-xs text-text">
              <span>{voiceReply.text}</span>
              {voiceReply.receiptId && (
                <button
                  type="button"
                  onClick={() => void undoVoiceReceipt(voiceReply.receiptId!)}
                  className="inline-flex items-center gap-1 rounded-lg border border-border bg-surface px-2 py-0.5 text-[11px] text-text"
                >
                  <RotateCcw className="h-3 w-3" aria-hidden="true" /> Undo
                </button>
              )}
            </div>
          )}

          <form onSubmit={(e) => void onSubmit(e)} className="mt-3 flex gap-2">
            <input
              value={prompt}
              aria-label={t("hermes.chat_placeholder")}
              onChange={(e) => setPrompt(e.target.value)}
              placeholder={t("hermes.chat_placeholder")}
              className="flex-1 rounded-xl border border-border bg-surface px-4 py-2.5 text-sm text-text placeholder:text-text-subtle focus:border-accent focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
            />
            <button
              type="button"
              disabled={sending}
              onClick={() => void sendVoiceQuery()}
              aria-label="Run Duplex Voice command"
              title="Run Duplex Voice command"
              className="flex items-center gap-1 rounded-xl border border-border bg-surface px-3 py-2.5 text-sm text-text hover:border-accent/40 disabled:opacity-50"
            >
              <Mic className="h-4 w-4 text-accent" aria-hidden="true" />
            </button>
            <button
              type="submit"
              disabled={sending}
              aria-label={t("hermes.send")}
              title={t("hermes.send")}
              className="flex items-center gap-1.5 rounded-xl bg-accent px-4 py-2.5 text-sm font-medium text-on-accent hover:bg-accent-hover disabled:opacity-50"
            >
              <Send className="h-4 w-4" aria-hidden="true" />
              <span>{t("hermes.send")}</span>
            </button>
          </form>
        </section>
      </div>

      {showFleet && (
        <div className="space-y-4 rounded-2xl border border-border bg-surface/50 p-4">
          {topology?.nodes && topology.nodes.length > 0 && (
            <div className="space-y-2">
              <div className="flex items-center justify-between gap-2">
                <h2 className="text-sm font-semibold text-text">Fleet Topology</h2>
                <span className="text-[11px] text-text-muted tabular-nums">
                  {topology.nodes.length} nodes
                </span>
              </div>
              <div className="grid grid-cols-1 gap-2 sm:grid-cols-2 lg:grid-cols-3">
                {topology.nodes.map((node) => {
                  const online = String(node.status ?? "").toLowerCase() === "online";
                  return (
                    <div
                      key={node.id}
                      className="rounded-xl border border-border bg-surface px-3 py-2.5 text-xs"
                    >
                      <div className="flex items-center justify-between gap-2">
                        <span className="truncate font-semibold text-text">{node.label}</span>
                        <span
                          className={`shrink-0 rounded-full px-2 py-0.5 text-[10px] font-medium ${
                            online
                              ? "border border-emerald-500/35 bg-emerald-500/15 text-[var(--faserf-ok,var(--faserf-text))]"
                              : "border border-border bg-surface-2 text-text-muted"
                          }`}
                        >
                          {node.status || "unknown"}
                        </span>
                      </div>
                      {(node.sublabel || node.category) && (
                        <div className="mt-1 truncate text-[11px] text-text-muted">
                          {node.sublabel || node.category}
                        </div>
                      )}
                    </div>
                  );
                })}
              </div>
            </div>
          )}
          <ExternalPanelEmbed kind="monitor" />
        </div>
      )}
    </div>
  );
}

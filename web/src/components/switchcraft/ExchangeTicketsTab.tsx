// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { Mail, MessageSquare, Plus, RefreshCw, Send, Ticket } from "lucide-react";
import { useI18n } from "../../i18n";
import {
  commentSwitchCraftTicket,
  createSwitchCraftTicket,
  fetchExchangeMailboxes,
  fetchSwitchCraftTickets,
  sendExchangeMail,
  updateExchangeOoof,
  type ExchangeMailboxItem,
} from "../../lib/switchcraftApi";

export function ExchangeTicketsTab({ disabled = false }: { disabled?: boolean }) {
  const { t } = useI18n();
  const [mailboxes, setMailboxes] = useState<ExchangeMailboxItem[]>([]);
  const [tickets, setTickets] = useState<Array<Record<string, unknown>>>([]);
  const [title, setTitle] = useState("");
  const [description, setDescription] = useState("");
  const [provider, setProvider] = useState<"jira" | "otobo">("jira");
  const [commentText, setCommentText] = useState("");
  const [mailTo, setMailTo] = useState("");
  const [mailSubject, setMailSubject] = useState("SwitchCraft Test");
  const [status, setStatus] = useState("");
  const [busy, setBusy] = useState(false);

  const loadAll = async () => {
    if (disabled) return;
    setBusy(true);
    setStatus("");
    try {
      const [mRes, tRes] = await Promise.allSettled([
        fetchExchangeMailboxes(),
        fetchSwitchCraftTickets(provider),
      ]);
      if (mRes.status === "fulfilled") setMailboxes(mRes.value.mailboxes ?? []);
      if (tRes.status === "fulfilled") setTickets(tRes.value.tickets ?? []);
      const errs = [mRes, tRes]
        .filter((r): r is PromiseRejectedResult => r.status === "rejected")
        .map((r) => (r.reason instanceof Error ? r.reason.message : t("common.error")));
      setStatus(errs.length > 0 ? errs.join(" · ") : t("switchcraft.refreshed"));
    } finally {
      setBusy(false);
    }
  };

  const handleCreateTicket = async () => {
    if (!title.trim() || disabled) return;
    setBusy(true);
    try {
      const res = await createSwitchCraftTicket({ provider, title: title.trim(), description: description.trim() });
      setStatus(`${provider.toUpperCase()}: ${res.ticket_id ?? "ok"}`);
      setTitle("");
      setDescription("");
      await loadAll();
    } catch (err) {
      setStatus(err instanceof Error ? err.message : t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleComment = async (ticketId: string) => {
    if (!commentText.trim() || disabled) return;
    try {
      await commentSwitchCraftTicket(ticketId, provider, commentText.trim());
      setCommentText("");
      setStatus(`${t("switchcraft.comment_added")}: ${ticketId}`);
    } catch (err) {
      setStatus(err instanceof Error ? err.message : t("common.error"));
    }
  };

  const handleQuickSend = async (fromAddr: string) => {
    if (!mailTo.trim() || disabled) return;
    try {
      await sendExchangeMail({ from: fromAddr, to: mailTo.trim(), subject: mailSubject.trim() || "SwitchCraft", body: "SwitchCraft E2E test" });
      setStatus(`${t("switchcraft.mail_sent")}: ${mailTo.trim()}`);
    } catch (err) {
      setStatus(err instanceof Error ? err.message : t("common.error"));
    }
  };

  const handleToggleOoof = async (mailboxId: string, enable: boolean) => {
    if (disabled) return;
    try {
      await updateExchangeOoof(mailboxId, { status: enable ? "alwaysEnabled" : "disabled", internal_message: enable ? "Out of office" : "" });
      setStatus(`${t("switchcraft.ooof_updated")}: ${mailboxId}`);
    } catch (err) {
      setStatus(err instanceof Error ? err.message : t("common.error"));
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2 text-xs font-semibold text-[var(--faserf-text)]">
          <Mail className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
          {t("switchcraft.exchange_tickets_title")}
        </div>
        <div className="flex items-center gap-2">
          <select
            aria-label={t("switchcraft.ticket_provider")}
            value={provider}
            disabled={disabled}
            onChange={(e) => setProvider(e.target.value as "jira" | "otobo")}
            className="min-h-[36px] rounded-lg border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-2 text-xs text-[var(--faserf-text)] disabled:opacity-50"
          >
            <option value="jira">Jira</option>
            <option value="otobo">OTOBO / Znuny</option>
          </select>
          <button
            type="button"
            onClick={() => void loadAll()}
            disabled={disabled || busy}
            className="inline-flex min-h-[36px] items-center gap-1.5 rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-3.5 text-xs font-medium text-[var(--faserf-text)] disabled:opacity-50"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${busy ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" /> {t("smarthome.refresh")}
          </button>
        </div>
      </div>

      {status && (
        <div className="rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-3 py-2 text-xs text-[var(--faserf-text)]" role="status">
          {status}
        </div>
      )}

      <div className="grid gap-3 md:grid-cols-2">
        <div className="space-y-2 rounded-2xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] p-4">
          <div className="text-xs font-semibold text-[var(--faserf-text)]">
            {t("switchcraft.mailboxes_label")} ({mailboxes.length})
          </div>
          <div className="flex gap-2">
            <input value={mailTo} disabled={disabled} onChange={(e) => setMailTo(e.target.value)} placeholder={t("switchcraft.mail_to_placeholder")} className="min-h-[32px] flex-1 rounded-lg border border-[var(--faserf-border)] bg-[var(--faserf-bg)] px-2 text-[11px] text-[var(--faserf-text)]" />
            <input value={mailSubject} disabled={disabled} onChange={(e) => setMailSubject(e.target.value)} placeholder={t("switchcraft.mail_subject_placeholder")} className="min-h-[32px] w-28 rounded-lg border border-[var(--faserf-border)] bg-[var(--faserf-bg)] px-2 text-[11px] text-[var(--faserf-text)]" />
          </div>
          {mailboxes.length === 0 ? (
            <p className="text-xs text-[var(--faserf-text-muted)]">{t("switchcraft.none_loaded")}</p>
          ) : (
            mailboxes.map((m) => (
              <div key={m.id} className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-[var(--faserf-border)] px-3 py-2 text-xs">
                <div className="min-w-0">
                  <div className="truncate font-medium text-[var(--faserf-text)]">{m.displayName || m.id}</div>
                  <div className="truncate text-[var(--faserf-text-muted)]">{m.mail}</div>
                </div>
                <div className="flex shrink-0 gap-1">
                  <button type="button" disabled={disabled} onClick={() => void handleToggleOoof(m.id, true)} className="rounded border border-[var(--faserf-border)] px-2 py-0.5 text-[10px] text-[var(--faserf-text)] disabled:opacity-50">
                    {t("switchcraft.ooof_btn")}
                  </button>
                  {m.mail && (
                    <button type="button" disabled={disabled || !mailTo.trim()} onClick={() => void handleQuickSend(m.mail!)} aria-label={t("switchcraft.send_mail")} className="inline-flex items-center rounded border border-[var(--faserf-border)] px-1.5 py-0.5 text-[10px] text-[var(--faserf-text)] disabled:opacity-40">
                      <Send className="h-3 w-3" aria-hidden="true" />
                    </button>
                  )}
                </div>
              </div>
            ))
          )}
        </div>

        <div className="space-y-2 rounded-2xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] p-4">
          <div className="flex items-center gap-1.5 text-xs font-semibold text-[var(--faserf-text)]">
            <Ticket className="h-3.5 w-3.5 text-[var(--faserf-accent)]" aria-hidden="true" /> {t("switchcraft.tickets_title")} ({tickets.length})
          </div>
          <input type="text" value={title} disabled={disabled} onChange={(e) => setTitle(e.target.value)} placeholder={t("switchcraft.ticket_title_placeholder")} className="min-h-[38px] w-full rounded-lg border border-[var(--faserf-border)] bg-[var(--faserf-bg)] px-3 text-xs text-[var(--faserf-text)] disabled:opacity-50" />
          <textarea rows={2} value={description} disabled={disabled} onChange={(e) => setDescription(e.target.value)} placeholder={t("switchcraft.stack_desc")} className="w-full rounded-lg border border-[var(--faserf-border)] bg-[var(--faserf-bg)] p-2.5 text-xs text-[var(--faserf-text)] disabled:opacity-50" />
          <button type="button" onClick={() => void handleCreateTicket()} disabled={disabled || busy || !title.trim()} className="inline-flex min-h-[36px] items-center gap-1.5 rounded-full bg-[var(--faserf-accent)] px-4 text-xs font-semibold text-[var(--faserf-on-accent)] disabled:opacity-50">
            <Plus className="h-3.5 w-3.5" aria-hidden="true" /> {t("switchcraft.create_ticket")}
          </button>

          {tickets.length > 0 && (
            <div className="space-y-1.5 border-t border-[var(--faserf-border)] pt-2">
              <input value={commentText} disabled={disabled} onChange={(e) => setCommentText(e.target.value)} placeholder={t("switchcraft.comment_placeholder")} className="min-h-[30px] w-full rounded-lg border border-[var(--faserf-border)] bg-[var(--faserf-bg)] px-2 text-[11px] text-[var(--faserf-text)]" />
              {tickets.map((tk, idx) => {
                const tid = String(tk.key ?? tk.id ?? tk.TicketID ?? idx);
                const fields = tk.fields as Record<string, unknown> | undefined;
                const summary = String(fields?.summary ?? tk.title ?? tk.Title ?? tid);
                return (
                  <div key={tid} className="flex items-center justify-between gap-2 rounded-lg border border-[var(--faserf-border)] px-2.5 py-1.5 text-[11px]">
                    <div className="min-w-0">
                      <span className="font-mono font-semibold text-[var(--faserf-accent)]">{tid}</span>{" "}
                      <span className="truncate text-[var(--faserf-text)]">{summary}</span>
                    </div>
                    <button type="button" disabled={disabled || !commentText.trim()} onClick={() => void handleComment(tid)} aria-label={t("switchcraft.comment_btn")} className="text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)] disabled:opacity-40">
                      <MessageSquare className="h-3 w-3" aria-hidden="true" />
                    </button>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}

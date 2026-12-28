// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { Mail, Plus, RefreshCw, Ticket } from "lucide-react";
import {
  createSwitchCraftTicket,
  fetchExchangeMailboxes,
  fetchSwitchCraftTickets,
} from "../../lib/switchcraftApi";

export function ExchangeTicketsTab() {
  const [mailboxes, setMailboxes] = useState<Array<{ id: string; displayName?: string; mail?: string }>>([]);
  const [tickets, setTickets] = useState<Array<Record<string, unknown>>>([]);
  const [title, setTitle] = useState("");
  const [description, setDescription] = useState("");
  const [provider, setProvider] = useState<"jira" | "otobo">("jira");
  const [status, setStatus] = useState("");
  const [busy, setBusy] = useState(false);

  const loadAll = async () => {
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
        .map((r) => (r.reason instanceof Error ? r.reason.message : "unavailable"));
      setStatus(errs.length > 0 ? `Partial load: ${errs.join(" · ")}` : "Refreshed mailboxes & tickets.");
    } finally {
      setBusy(false);
    }
  };

  const handleCreateTicket = async () => {
    if (!title.trim()) return;
    setBusy(true);
    try {
      const res = await createSwitchCraftTicket({ provider, title: title.trim(), description: description.trim() });
      setStatus(`Created ${provider.toUpperCase()} ticket: ${res.ticket_id ?? "ok"}`);
      setTitle("");
      setDescription("");
    } catch (err) {
      setStatus(err instanceof Error ? err.message : "Ticket creation failed");
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2 text-xs font-semibold text-[var(--faserf-text)]">
          <Mail className="h-4 w-4 text-[var(--faserf-accent)]" />
          Exchange Online / On-Prem &amp; IT Ticketing (Jira / OTOBO)
        </div>
        <div className="flex items-center gap-2">
          <select
            aria-label="Ticket provider"
            value={provider}
            onChange={(e) => setProvider(e.target.value as "jira" | "otobo")}
            className="min-h-[36px] rounded-lg border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-2 text-xs text-[var(--faserf-text)]"
          >
            <option value="jira">Jira</option>
            <option value="otobo">OTOBO / Znuny</option>
          </select>
          <button
            type="button"
            onClick={() => void loadAll()}
            disabled={busy}
            className="inline-flex min-h-[36px] items-center gap-1.5 rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-3.5 text-xs font-medium text-[var(--faserf-text)]"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${busy ? "faserf-nonlinear-spin" : ""}`} /> Refresh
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
          <div className="text-xs font-semibold text-[var(--faserf-text)]">Mailboxes ({mailboxes.length})</div>
          {mailboxes.length === 0 ? (
            <p className="text-xs text-[var(--faserf-text-muted)]">Click Refresh to load Exchange mailboxes.</p>
          ) : (
            mailboxes.map((m) => (
              <div key={m.id} className="rounded-lg border border-[var(--faserf-border)] px-3 py-2 text-xs">
                <div className="font-medium text-[var(--faserf-text)]">{m.displayName || m.id}</div>
                <div className="text-[var(--faserf-text-muted)]">{m.mail}</div>
              </div>
            ))
          )}
        </div>

        <div className="space-y-2 rounded-2xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] p-4">
          <div className="flex items-center gap-1.5 text-xs font-semibold text-[var(--faserf-text)]">
            <Ticket className="h-3.5 w-3.5 text-[var(--faserf-accent)]" /> Create Ticket ({tickets.length} open)
          </div>
          <input
            type="text"
            value={title}
            onChange={(e) => setTitle(e.target.value)}
            placeholder="Ticket title"
            className="min-h-[38px] w-full rounded-lg border border-[var(--faserf-border)] bg-[var(--faserf-bg)] px-3 text-xs text-[var(--faserf-text)]"
          />
          <textarea
            rows={3}
            value={description}
            onChange={(e) => setDescription(e.target.value)}
            placeholder="Description"
            className="w-full rounded-lg border border-[var(--faserf-border)] bg-[var(--faserf-bg)] p-2.5 text-xs text-[var(--faserf-text)]"
          />
          <button
            type="button"
            onClick={() => void handleCreateTicket()}
            disabled={busy || !title.trim()}
            className="inline-flex min-h-[38px] items-center gap-1.5 rounded-full bg-[var(--faserf-accent)] px-4 text-xs font-semibold text-[var(--faserf-on-accent)] disabled:opacity-50"
          >
            <Plus className="h-3.5 w-3.5" /> Create Ticket
          </button>
        </div>
      </div>
    </div>
  );
}

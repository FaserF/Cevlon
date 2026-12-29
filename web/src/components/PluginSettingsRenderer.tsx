// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { Eye, EyeOff, Plus, Puzzle, X } from "lucide-react";
import { runPluginAction, saveExtensionOptions } from "../lib/pluginsApi";
import {
  enforcePluginMountPolicy,
  schemaOptionsToPluginSettingsEntries,
  type PluginSettingsContribution,
  type PluginSettingsEntry,
  type PluginSettingsMountMode,
  type UnifiedSettingsGroupId,
} from "../lib/uiCoreContracts";

function stripNamespace(slug: string, entryId: string): string {
  const prefix = `plugin:${slug.trim().toLowerCase()}:`;
  return entryId.startsWith(prefix) ? entryId.slice(prefix.length) : entryId;
}

export function buildSchemaContribution(params: {
  slug: string;
  displayName?: string;
  version?: string;
  isCommunityPlugin?: boolean;
  targetGroup: UnifiedSettingsGroupId;
  mountMode?: PluginSettingsMountMode;
  order?: number;
  sectionTitle?: string;
  iconKey?: string;
  schema: Record<string, string>;
  options?: Record<string, unknown>;
  secrets?: Record<string, unknown>;
}): PluginSettingsContribution {
  const raw: PluginSettingsContribution = {
    slug: params.slug,
    displayName: params.displayName,
    version: params.version,
    isCommunityPlugin: params.isCommunityPlugin,
    placement: {
      targetGroup: params.targetGroup,
      mountMode: params.mountMode,
      order: params.order,
      sectionTitle: params.sectionTitle,
      iconKey: params.iconKey,
    },
    entries: schemaOptionsToPluginSettingsEntries(params.schema, params.options, params.secrets),
  };
  return enforcePluginMountPolicy(raw).contribution;
}

function PluginEntryControl({
  slug,
  entry,
  value,
  onChange,
  onActionResult,
}: {
  slug: string;
  entry: PluginSettingsEntry;
  value: unknown;
  onChange: (next: unknown) => void;
  onActionResult?: (msg: string) => void;
}) {
  const [revealed, setRevealed] = useState(false);
  const [chipDraft, setChipDraft] = useState("");
  const [busy, setBusy] = useState(false);

  if (entry.kind === "toggle") {
    const on = Boolean(value ?? entry.defaultValue ?? false);
    return (
      <button
        type="button"
        role="switch"
        aria-checked={on}
        aria-label={entry.label}
        onClick={() => onChange(!on)}
        className={`rounded-lg px-3 py-1 text-xs font-semibold transition ${
          on ? "bg-ok-soft text-ok ring-1 ring-ok/30" : "bg-surface-2 text-text-muted hover:text-text"
        }`}
      >
        {on ? "Enabled" : "Disabled"}
      </button>
    );
  }

  if (entry.kind === "single_choice") {
    const current = String(value ?? entry.defaultValue ?? "");
    return (
      <select
        aria-label={entry.label}
        value={current}
        onChange={(e) => onChange(e.target.value)}
        className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text"
      >
        {(entry.options ?? []).map((opt) => (
          <option key={opt.value} value={opt.value}>
            {opt.label}
          </option>
        ))}
      </select>
    );
  }

  if (entry.kind === "slider") {
    const num = Number(value ?? entry.defaultValue ?? entry.min ?? 0);
    return (
      <div className="flex items-center gap-2">
        <input
          type="range"
          aria-label={entry.label}
          min={entry.min ?? 0}
          max={entry.max ?? 100}
          step={entry.step ?? 1}
          value={Number.isFinite(num) ? num : 0}
          onChange={(e) => onChange(Number(e.target.value))}
          className="w-32 accent-[var(--faserf-accent)]"
        />
        <span className="min-w-[2.5rem] text-right font-mono text-xs text-text-muted">{num}</span>
      </div>
    );
  }

  if (entry.kind === "secret_input") {
    return (
      <div className="flex items-center gap-1.5">
        <input
          type={revealed ? "text" : "password"}
          aria-label={entry.label}
          value={String(value ?? "")}
          onChange={(e) => onChange(e.target.value)}
          className="w-44 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text"
        />
        <button
          type="button"
          aria-label={revealed ? `Hide ${entry.label}` : `Reveal ${entry.label}`}
          onClick={() => setRevealed((v) => !v)}
          className="rounded-lg border border-border bg-surface-2 p-1.5 text-text-muted hover:text-text"
        >
          {revealed ? <EyeOff className="h-3.5 w-3.5" aria-hidden="true" /> : <Eye className="h-3.5 w-3.5" aria-hidden="true" />}
        </button>
      </div>
    );
  }

  if (entry.kind === "list_input") {
    const items = Array.isArray(value) ? value.map(String) : [];
    const addChip = () => {
      const next = chipDraft.trim();
      if (!next || items.includes(next)) return;
      onChange([...items, next]);
      setChipDraft("");
    };
    return (
      <div className="flex flex-col items-end gap-1.5">
        <div className="flex flex-wrap justify-end gap-1">
          {items.map((item) => (
            <span key={item} className="inline-flex items-center gap-1 rounded-full bg-surface-2 px-2 py-0.5 text-[11px] text-text">
              {item}
              <button
                type="button"
                aria-label={`Remove ${item}`}
                onClick={() => onChange(items.filter((x) => x !== item))}
                className="text-text-muted hover:text-text"
              >
                <X className="h-3 w-3" aria-hidden="true" />
              </button>
            </span>
          ))}
        </div>
        <div className="flex items-center gap-1">
          <input
            type="text"
            aria-label={`Add ${entry.label}`}
            value={chipDraft}
            onChange={(e) => setChipDraft(e.target.value)}
            onKeyDown={(e) => { if (e.key === "Enter") { e.preventDefault(); addChip(); } }}
            className="w-32 rounded-lg border border-border bg-bg/70 px-2 py-1 text-xs text-text"
          />
          <button
            type="button"
            aria-label={`Add item to ${entry.label}`}
            onClick={addChip}
            className="rounded-lg bg-surface-2 p-1 text-text hover:bg-surface-3"
          >
            <Plus className="h-3.5 w-3.5" aria-hidden="true" />
          </button>
        </div>
      </div>
    );
  }

  if (entry.kind === "action") {
    return (
      <button
        type="button"
        disabled={busy}
        onClick={() => {
          setBusy(true);
          void runPluginAction(slug, entry.actionId ?? stripNamespace(slug, entry.id))
            .then(() => onActionResult?.(`${entry.label} completed`))
            .catch(() => onActionResult?.(`${entry.label} failed`))
            .finally(() => setBusy(false));
        }}
        className="rounded-xl border border-border bg-accent-soft px-3 py-1.5 text-xs font-semibold text-accent-text hover:bg-accent/20 disabled:opacity-50"
      >
        {busy ? "Running…" : entry.label}
      </button>
    );
  }

  if (entry.kind === "status_pill") {
    const toneClass =
      entry.statusTone === "ok"
        ? "bg-ok-soft text-ok"
        : entry.statusTone === "warn"
          ? "bg-warn-soft text-warn"
          : entry.statusTone === "err"
            ? "bg-err-soft text-err"
            : "bg-surface-2 text-text-muted";
    return <span className={`rounded-full px-2.5 py-0.5 text-[11px] font-semibold ${toneClass}`}>{String(value ?? entry.label)}</span>;
  }

  return (
    <input
      type="text"
      aria-label={entry.label}
      value={String(value ?? "")}
      onChange={(e) => onChange(e.target.value)}
      className="w-48 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text"
    />
  );
}

export interface PluginSettingsRendererProps {
  contribution: PluginSettingsContribution;
  onSaved?: (slug: string, options: Record<string, unknown>) => void;
}

export function PluginSettingsRenderer({ contribution, onSaved }: PluginSettingsRendererProps) {
  const policy = enforcePluginMountPolicy(contribution);
  const safe = policy.contribution;
  const [draft, setDraft] = useState<Record<string, unknown>>(() => {
    const init: Record<string, unknown> = {};
    for (const e of safe.entries) init[e.id] = e.value ?? e.defaultValue;
    return init;
  });
  const [saving, setSaving] = useState(false);
  const [feedback, setFeedback] = useState<string | null>(null);

  const persist = async (nextDraft: Record<string, unknown>, changedEntry?: PluginSettingsEntry) => {
    const options: Record<string, unknown> = {};
    const secrets: Record<string, unknown> = {};
    for (const e of safe.entries) {
      if (e.kind === "action" || e.kind === "status_pill") continue;
      const key = stripNamespace(safe.slug, e.id);
      if (e.kind === "secret_input" || e.secret) secrets[key] = nextDraft[e.id] ?? "";
      else options[key] = nextDraft[e.id];
    }
    setSaving(true);
    try {
      await saveExtensionOptions(safe.slug, options, Object.keys(secrets).length > 0 ? secrets : undefined);
      setFeedback(changedEntry ? `Saved ${changedEntry.label}` : "Saved");
      onSaved?.(safe.slug, options);
    } catch {
      setFeedback("Save failed");
    } finally {
      setSaving(false);
    }
  };

  return (
    <section
      id={`plugin-settings-${safe.slug}`}
      tabIndex={-1}
      data-plugin-settings-slug={safe.slug}
      data-community-plugin={policy.isCommunityPlugin ? "true" : "false"}
      className="space-y-3 rounded-[24px] bg-[var(--faserf-surface-2)] p-5 scroll-mt-4 outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="flex items-center gap-2 text-sm font-semibold text-text">
          <Puzzle className="h-4 w-4 text-accent-text" aria-hidden="true" />
          <span>{safe.placement.sectionTitle || safe.displayName || safe.slug}</span>
          {policy.isCommunityPlugin && (
            <span className="rounded-full bg-surface-3 px-2 py-0.5 text-[10px] font-medium text-text-muted">
              Plugin
            </span>
          )}
        </h3>
        <div className="flex items-center gap-2">
          {feedback && <span className="text-[11px] text-accent-text">{feedback}</span>}
          <button
            type="button"
            disabled={saving}
            onClick={() => void persist(draft)}
            className="rounded-xl bg-accent px-3 py-1 text-[11px] font-semibold text-on-accent hover:bg-accent-hover disabled:opacity-50"
          >
            {saving ? "Saving…" : "Save"}
          </button>
        </div>
      </div>

      <div className="flex flex-col gap-[2px] overflow-hidden rounded-[20px]">
        {safe.entries.map((entry) => (
          <div
            key={entry.id}
            className="flex flex-wrap items-center justify-between gap-3 rounded-[4px] bg-[var(--faserf-surface-3)] px-4 py-3 text-xs first:rounded-t-[20px] last:rounded-b-[20px]"
          >
            <div className="min-w-0 flex-1">
              <div className="font-medium text-text">{entry.label}</div>
              {entry.description && <div className="text-[11px] text-text-muted">{entry.description}</div>}
            </div>
            <PluginEntryControl
              slug={safe.slug}
              entry={entry}
              value={draft[entry.id]}
              onChange={(nextVal) => {
                const updated = { ...draft, [entry.id]: nextVal };
                setDraft(updated);
                if (entry.kind === "toggle") void persist(updated, entry);
              }}
              onActionResult={(msg) => setFeedback(msg)}
            />
          </div>
        ))}
      </div>
    </section>
  );
}

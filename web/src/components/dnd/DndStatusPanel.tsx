// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { BedDouble, Briefcase, Clapperboard, Clock, Inbox, Moon, Pause, Sparkles } from "lucide-react";
import {
  applyDndOverride,
  flushDndDigest,
  formatDndReason,
  saveDndConfig,
  type DndOverrideAction,
  type DndStatus,
  type FocusMode,
} from "../../lib/dndApi";

const FOCUS_MODES: ReadonlyArray<{ id: FocusMode; label: string; icon: typeof Moon }> = [
  { id: "dnd", label: "DND", icon: Moon },
  { id: "sleep", label: "Sleep", icon: BedDouble },
  { id: "cinema", label: "Cinema", icon: Clapperboard },
  { id: "work", label: "Work", icon: Briefcase },
];

function formatTransitionTime(iso?: string): string {
  if (!iso) return "";
  const dt = new Date(iso);
  return Number.isNaN(dt.getTime()) ? iso : dt.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
}

export interface DndStatusPanelProps {
  status: DndStatus;
  onRefresh?: () => void;
}

const ovBtnCls =
  "rounded-lg border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-2 py-1 text-[11px] font-medium hover:bg-[var(--faserf-surface-3)] disabled:opacity-50";

export function DndStatusPanel({ status, onRefresh }: DndStatusPanelProps) {
  const [busy, setBusy] = useState(false);
  const [digestNote, setDigestNote] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const currentMode: FocusMode = status.focus_mode ?? status.config.focus_mode ?? "dnd";
  const pendingDigest = status.pending_digest_count ?? 0;

  async function runAction(errMsg: string, fn: () => Promise<void>) {
    setBusy(true);
    setError(null);
    try {
      await fn();
      onRefresh?.();
    } catch {
      setError(errMsg);
    } finally {
      setBusy(false);
    }
  }

  const runOverride = (action: DndOverrideAction) =>
    runAction("Failed to update Focus override.", async () => {
      await applyDndOverride(action);
    });

  const switchMode = (mode: FocusMode) =>
    runAction("Failed to switch Focus mode.", async () => {
      await saveDndConfig({ focus_mode: mode });
    });

  const handleFlushDigest = () =>
    runAction("Failed to flush summary digest.", async () => {
      setDigestNote(null);
      const res = await flushDndDigest();
      setDigestNote(res.summary?.headline || `Flushed ${res.summary?.total_count ?? res.items.length} item(s).`);
    });

  return (
    <div className="space-y-2.5 text-xs text-[var(--faserf-text)]">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span
          className={`inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-[11px] font-semibold ${
            status.active
              ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]"
              : status.in_wind_down
                ? "bg-amber-500/20 text-amber-300"
                : "bg-[var(--faserf-surface-3)] text-[var(--faserf-text-muted)]"
          }`}
        >
          <Moon className="h-3 w-3" aria-hidden="true" />
          {status.active ? "Focus Active" : status.in_wind_down ? "Wind-Down" : "Standby"}
        </span>
        {status.next_transition_at && (
          <span className="inline-flex items-center gap-1 text-[11px] text-[var(--faserf-text-muted)] tabular-nums">
            <Clock className="h-3 w-3" aria-hidden="true" />
            Next {formatTransitionTime(status.next_transition_at)}
          </span>
        )}
      </div>

      <div className="space-y-1 text-[11px] text-[var(--faserf-text-muted)]">
        <div>{formatDndReason(status.reason)}</div>
        {status.holiday_tomorrow && status.holiday_name_tomorrow && (
          <div className="text-[var(--faserf-text)]">Holiday eve: {status.holiday_name_tomorrow}</div>
        )}
        {!status.holiday_tomorrow && status.holiday_today && status.holiday_name_today && (
          <div className="text-[var(--faserf-text)]">Holiday: {status.holiday_name_today}</div>
        )}
        {status.in_wind_down && typeof status.minutes_until_start === "number" && (
          <div className="text-amber-300 tabular-nums">Starts in {status.minutes_until_start} min</div>
        )}
        {status.comms_auto_hint && (
          <div className="flex items-center gap-1 rounded-lg bg-[var(--faserf-surface-3)] px-2 py-1 text-[var(--faserf-text)]">
            <Sparkles className="h-3 w-3 shrink-0 text-[var(--faserf-accent)]" aria-hidden="true" />
            <span>{status.comms_auto_hint}</span>
          </div>
        )}
      </div>

      <div role="group" aria-label="Focus mode" className="grid grid-cols-4 gap-1">
        {FOCUS_MODES.map(({ id, label, icon: Icon }) => {
          const selected = currentMode === id;
          return (
            <button
              key={id}
              type="button"
              disabled={busy}
              aria-pressed={selected}
              onClick={() => void switchMode(id)}
              className={`inline-flex items-center justify-center gap-1 rounded-lg border px-1.5 py-1.5 text-[11px] font-medium transition disabled:opacity-50 ${
                selected
                  ? "border-[var(--faserf-accent)] bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]"
                  : "border-[var(--faserf-border)] bg-[var(--faserf-surface)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
              }`}
            >
              <Icon className="h-3 w-3 shrink-0" aria-hidden="true" />
              <span>{label}</span>
            </button>
          );
        })}
      </div>

      {(pendingDigest > 0 || digestNote) && (
        <div className="flex items-center justify-between gap-2 rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-2.5 py-1.5">
          <div className="min-w-0 flex items-center gap-1.5 text-[11px]">
            <Inbox className="h-3.5 w-3.5 shrink-0 text-[var(--faserf-accent)]" aria-hidden="true" />
            <span className="truncate">
              {digestNote ?? `${pendingDigest} item${pendingDigest === 1 ? "" : "s"} in Summary`}
            </span>
          </div>
          {pendingDigest > 0 && (
            <button
              type="button"
              disabled={busy}
              onClick={() => void handleFlushDigest()}
              className="shrink-0 rounded-lg bg-[var(--faserf-accent)] px-2 py-1 text-[11px] font-semibold text-[var(--faserf-on-accent)] disabled:opacity-50"
            >
              Flush Digest
            </button>
          )}
        </div>
      )}

      <div role="group" aria-label="Focus quick overrides" className="flex flex-wrap gap-1.5">
        <button type="button" disabled={busy} onClick={() => void runOverride(status.active ? "off" : "on")} className={`${ovBtnCls} px-2.5 font-semibold`}>
          Toggle
        </button>
        <button type="button" disabled={busy} onClick={() => void runOverride("on_1h")} className={ovBtnCls}>1h</button>
        <button type="button" disabled={busy} onClick={() => void runOverride("on_2h")} className={ovBtnCls}>2h</button>
        <button type="button" disabled={busy} onClick={() => void runOverride("pause_30m")} className={`inline-flex items-center gap-1 ${ovBtnCls}`}>
          <Pause className="h-3 w-3" aria-hidden="true" />
          Pause 30m
        </button>
        <button type="button" disabled={busy} onClick={() => void runOverride("clear")} className={`${ovBtnCls} text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]`}>
          Clear
        </button>
      </div>

      {error && <p className="text-[11px] text-rose-400">{error}</p>}
    </div>
  );
}

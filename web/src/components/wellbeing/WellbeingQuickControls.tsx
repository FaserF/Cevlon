// SPDX-License-Identifier: GPL-3.0-only
import { Eye, EyeOff, Film, Check, Clock } from "lucide-react";
import { useWellbeing } from "./WellbeingContext";
import type { WellbeingKind } from "@faserf/notifications";

/** Compact header Quick Controls pill for Eye Care status, filter toggle, 2h Cinema Pause, and active break actions. */
export function WellbeingQuickControls() {
  const { snapshot, filter, patchConfig, toggleCinemaPause, ack, snooze } = useWellbeing();
  if (!snapshot) return null;

  const paused = snapshot.cinema_paused;
  const enabled = snapshot.config.enabled;
  const circOn = snapshot.config.circadian.enabled;
  const dueEntry = Object.entries(snapshot.reminders).find(([, r]) => r.due && !r.snoozed);

  return (
    <div className="inline-flex items-center gap-1.5" data-testid="wellbeing-quick-controls">
      <button
        type="button"
        onClick={() => void patchConfig({ enabled: !circOn || enabled, circadian: { enabled: !circOn } })}
        title="Toggle circadian blue-light filter"
        className={`inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-[11px] font-medium transition ${
          circOn && !paused
            ? "bg-amber-500/20 text-amber-200 ring-1 ring-amber-400/40"
            : "bg-[var(--faserf-surface-2)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
        }`}
      >
        {circOn && !paused ? <Eye className="h-3.5 w-3.5" aria-hidden="true" /> : <EyeOff className="h-3.5 w-3.5" aria-hidden="true" />}
        <span>{paused ? "Cinema" : filter.active ? `${filter.kelvin}K` : circOn ? "Eye Care" : "Filter Off"}</span>
      </button>

      <button
        type="button"
        onClick={() => void toggleCinemaPause(!paused, 120)}
        title="2h Cinema Pause (synced across devices)"
        className={`inline-flex items-center gap-1 rounded-full px-2 py-1 text-[11px] font-medium transition ${
          paused
            ? "bg-amber-500/25 text-amber-200 ring-1 ring-amber-400/50"
            : "bg-[var(--faserf-surface-2)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
        }`}
      >
        <Film className="h-3.5 w-3.5" aria-hidden="true" />
        <span className="hidden sm:inline">{paused ? "Resume" : "2h"}</span>
      </button>

      {dueEntry && (
        <div className="inline-flex items-center gap-1 rounded-full bg-ok-soft px-2 py-0.5 text-[11px] text-ok ring-1 ring-ok/30">
          <span className="max-w-[96px] truncate capitalize">{dueEntry[0].replace(/_/g, " ")}</span>
          <button
            type="button"
            aria-label="Mark break done"
            onClick={() => void ack(dueEntry[0] as WellbeingKind)}
            className="rounded-full p-0.5 hover:bg-ok/20"
          >
            <Check className="h-3 w-3" aria-hidden="true" />
          </button>
          <button
            type="button"
            aria-label="Snooze break"
            onClick={() => void snooze(dueEntry[0] as WellbeingKind, dueEntry[1].snooze_min)}
            className="rounded-full p-0.5 hover:bg-ok/20"
          >
            <Clock className="h-3 w-3" aria-hidden="true" />
          </button>
        </div>
      )}
    </div>
  );
}

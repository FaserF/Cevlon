// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { Eye, Film, Sparkles } from "lucide-react";
import { useWellbeing } from "./WellbeingContext";
import { WellbeingAnalyticsCard } from "./WellbeingAnalyticsCard";
import { WELLBEING_KINDS, type WellbeingPlatform, type WellbeingPreset } from "../../lib/wellbeingApi";

const PRESETS: ReadonlyArray<{ id: WellbeingPreset; label: string }> = [
  { id: "off", label: "Off" },
  { id: "relaxed", label: "Relaxed" },
  { id: "balanced", label: "Balanced" },
  { id: "strict", label: "Strict" },
  { id: "custom", label: "Custom" },
];

const SCOPES: ReadonlyArray<{ id: "shared" | WellbeingPlatform; label: string }> = [
  { id: "shared", label: "All Devices" },
  { id: "phone", label: "Phone" },
  { id: "tv", label: "TV" },
  { id: "desktop", label: "Desktop" },
  { id: "web", label: "Web" },
];

const REMINDER_LABELS: Record<string, string> = {
  eye_care_20_20_20: "20-20-20 Eye Care",
  stand_up: "Stand Up & Posture",
  hydration_stretch: "Hydration & Stretch",
  shorts_limit: "Shorts Limit",
};

/** Centralized Cross-System Eye Care & Wellbeing Settings Hub (ADR-006 aligned). */
export function WellbeingSettingsSection() {
  const { snapshot, filter, applyPreset, patchConfig, toggleCinemaPause } = useWellbeing();
  const [scope, setScope] = useState<"shared" | WellbeingPlatform>("shared");

  if (!snapshot) {
    return (
      <section id="settings-wellbeing" className="rounded-[24px] bg-[var(--faserf-surface-2)] p-5 scroll-mt-4">
        <div className="flex items-center gap-2 text-base font-semibold text-[var(--faserf-text)]">
          <Eye className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
          Eye Care & Wellbeing
        </div>
        <p className="mt-1 text-xs text-[var(--faserf-text-muted)]">Connect to the Hub to sync cross-device Eye Care, circadian warmth, breaks, and 30-day screen time.</p>
      </section>
    );
  }

  const cfg = snapshot.config;
  const circ = cfg.circadian;
  const ov = scope === "shared" ? undefined : (cfg.device_overrides?.[scope] as Record<string, Record<string, unknown>> | undefined);

  const updateCircadian = (patch: Record<string, unknown>) => {
    if (scope === "shared") void patchConfig({ circadian: patch, preset: "custom" });
    else void patchConfig({ device_overrides: { [scope]: { circadian: patch } } });
  };

  const updateReminder = (kind: string, patch: Record<string, unknown>) => {
    if (scope === "shared") void patchConfig({ reminders: { [kind]: patch }, preset: "custom" });
    else void patchConfig({ device_overrides: { [scope]: { reminders: { [kind]: patch } } } });
  };

  return (
    <section id="settings-wellbeing" className="space-y-4 rounded-[24px] bg-[var(--faserf-surface-2)] p-5 scroll-mt-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="flex items-center gap-2 text-base font-semibold text-[var(--faserf-text)]">
            <Eye className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
            Eye Care & Wellbeing
          </h2>
          <p className="text-xs text-[var(--faserf-text-muted)]">
            {snapshot.cinema_paused ? "2h Cinema Pause active" : filter.active ? `Active · ${filter.kelvin}K · ${Math.round(filter.dimOpacity * 100)}% dim` : cfg.enabled ? "Enabled (daytime neutral)" : "Opt-in: off by default"}
          </p>
        </div>
        <div className="flex flex-wrap gap-2">
          <button
            type="button"
            onClick={() => void toggleCinemaPause(!snapshot.cinema_paused, 120)}
            className={`inline-flex items-center gap-1.5 rounded-xl px-3 py-1.5 text-xs font-semibold ${
              snapshot.cinema_paused ? "bg-amber-500/25 text-amber-200 ring-1 ring-amber-400/40" : "border border-[var(--faserf-border)] bg-[var(--faserf-surface)] text-[var(--faserf-text)]"
            }`}
          >
            <Film className="h-3.5 w-3.5" aria-hidden="true" />
            {snapshot.cinema_paused ? "End Cinema Pause" : "2h Cinema Pause"}
          </button>
          <a href="#settings-focus-dnd" className="rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-3 py-1.5 text-xs font-medium text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]">
            Focus & DND
          </a>
        </div>
      </div>

      {!cfg.enabled && (
        <div className="flex flex-wrap items-center justify-between gap-3 rounded-2xl bg-ok-soft/40 p-4 ring-1 ring-ok/30">
          <div>
            <div className="flex items-center gap-1.5 text-sm font-semibold text-[var(--faserf-text)]">
              <Sparkles className="h-4 w-4 text-ok" aria-hidden="true" /> Enable Calm Defaults
            </div>
            <p className="text-xs text-[var(--faserf-text-muted)]">Gentle 3800K→3000K evening warmth, calm native break reminders, daily caps, zero blocking overlays.</p>
          </div>
          <button type="button" onClick={() => void applyPreset("calm_defaults")} className="rounded-xl bg-[var(--faserf-accent)] px-4 py-2 text-xs font-semibold text-[var(--faserf-on-accent)]">
            Enable Calm Defaults
          </button>
        </div>
      )}

      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap gap-1.5">
          {PRESETS.map((p) => (
            <button key={p.id} type="button" aria-pressed={cfg.preset === p.id} onClick={() => void (p.id === "custom" ? patchConfig({ preset: "custom", enabled: true }) : applyPreset(p.id))} className={`rounded-full px-3 py-1 text-xs font-semibold transition ${cfg.preset === p.id ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]" : "border border-[var(--faserf-border)] bg-[var(--faserf-surface)] text-[var(--faserf-text-muted)]"}`}>
              {p.label}
            </button>
          ))}
        </div>
        <div className="flex flex-wrap gap-1">
          {SCOPES.map((sc) => (
            <button key={sc.id} type="button" aria-pressed={scope === sc.id} onClick={() => setScope(sc.id)} className={`rounded-lg px-2.5 py-1 text-[11px] font-medium ${scope === sc.id ? "bg-[var(--faserf-surface-3)] text-[var(--faserf-text)] ring-1 ring-[var(--faserf-accent)]/50" : "text-[var(--faserf-text-muted)]"}`}>
              {sc.label}
            </button>
          ))}
        </div>
      </div>

      <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
        <div className="space-y-3 rounded-2xl bg-[var(--faserf-surface-3)] p-4 text-xs">
          <div className="flex items-center justify-between">
            <span className="font-semibold text-[var(--faserf-text)]">Circadian Blue-Light Filter</span>
            <button type="button" role="switch" aria-checked={Boolean(ov?.circadian?.enabled ?? circ.enabled)} onClick={() => updateCircadian({ enabled: !(ov?.circadian?.enabled ?? circ.enabled) })} className={`rounded-lg px-2.5 py-1 text-[11px] font-semibold ${(ov?.circadian?.enabled ?? circ.enabled) ? "bg-ok-soft text-ok" : "bg-[var(--faserf-surface)] text-[var(--faserf-text-muted)]"}`}>
              {(ov?.circadian?.enabled ?? circ.enabled) ? "On" : "Off"}
            </button>
          </div>
          <label className="block space-y-1">
            <span className="flex justify-between text-[var(--faserf-text-muted)]"><span>Evening Kelvin</span><span className="tabular-nums">{String(ov?.circadian?.evening_kelvin ?? circ.evening_kelvin)}K</span></span>
            <input type="range" min={1800} max={6500} step={100} value={Number(ov?.circadian?.evening_kelvin ?? circ.evening_kelvin)} onChange={(e) => updateCircadian({ evening_kelvin: Number(e.target.value) })} className="w-full" />
          </label>
          <label className="block space-y-1">
            <span className="flex justify-between text-[var(--faserf-text-muted)]"><span>Night Kelvin</span><span className="tabular-nums">{String(ov?.circadian?.night_kelvin ?? circ.night_kelvin)}K</span></span>
            <input type="range" min={1800} max={6500} step={100} value={Number(ov?.circadian?.night_kelvin ?? circ.night_kelvin)} onChange={(e) => updateCircadian({ night_kelvin: Number(e.target.value) })} className="w-full" />
          </label>
          <label className="block space-y-1">
            <span className="flex justify-between text-[var(--faserf-text-muted)]"><span>Night Extra Dim</span><span className="tabular-nums">{String(ov?.circadian?.night_dim_pct ?? circ.night_dim_pct)}%</span></span>
            <input type="range" min={0} max={55} step={1} value={Number(ov?.circadian?.night_dim_pct ?? circ.night_dim_pct)} onChange={(e) => updateCircadian({ night_dim_pct: Number(e.target.value) })} className="w-full" />
          </label>
          <div className="flex flex-wrap gap-2">
            {(["ha_sun", "manual"] as const).map((mode) => (
              <button key={mode} type="button" onClick={() => updateCircadian({ schedule_mode: mode })} className={`rounded-lg px-2.5 py-1 text-[11px] font-medium ${circ.schedule_mode === mode ? "bg-[var(--faserf-accent)]/20 text-[var(--faserf-text)] ring-1 ring-[var(--faserf-accent)]/40" : "bg-[var(--faserf-surface)] text-[var(--faserf-text-muted)]"}`}>
                {mode === "ha_sun" ? "HA Sun" : "Manual Times"}
              </button>
            ))}
            <button type="button" onClick={() => updateCircadian({ wind_down_grayscale: !circ.wind_down_grayscale })} className={`rounded-lg px-2.5 py-1 text-[11px] font-medium ${circ.wind_down_grayscale ? "bg-ok-soft text-ok" : "bg-[var(--faserf-surface)] text-[var(--faserf-text-muted)]"}`}>
              Wind-Down Grayscale
            </button>
          </div>
        </div>

        <div className="space-y-2 rounded-2xl bg-[var(--faserf-surface-3)] p-4 text-xs">
          <div className="font-semibold text-[var(--faserf-text)]">Reminders & Anti-Annoyance</div>
          {WELLBEING_KINDS.map((kind) => {
            const r = cfg.reminders[kind];
            return (
              <div key={kind} className="flex flex-wrap items-center justify-between gap-2 rounded-xl bg-[var(--faserf-surface)] px-3 py-2">
                <span className="font-medium text-[var(--faserf-text)]">{REMINDER_LABELS[kind]}</span>
                <div className="flex items-center gap-2">
                  <input type="number" min={1} max={480} value={r.interval_min} onChange={(e) => updateReminder(kind, { interval_min: Number(e.target.value) })} className="w-14 rounded-lg border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-1.5 py-0.5 text-center tabular-nums" aria-label={`${REMINDER_LABELS[kind]} interval minutes`} />
                  <span className="text-[10px] text-[var(--faserf-text-muted)]">m</span>
                  <select value={r.snooze_min} onChange={(e) => updateReminder(kind, { snooze_min: Number(e.target.value) })} className="rounded-lg border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-1.5 py-0.5 text-[10px]" aria-label={`${REMINDER_LABELS[kind]} snooze`}>
                    {[5, 10, 15, 30].map((m) => <option key={m} value={m}>{m}m</option>)}
                  </select>
                  <button type="button" role="switch" aria-checked={r.enabled} onClick={() => updateReminder(kind, { enabled: !r.enabled })} className={`rounded-lg px-2 py-0.5 text-[10px] font-semibold ${r.enabled ? "bg-ok-soft text-ok" : "bg-[var(--faserf-surface-2)] text-[var(--faserf-text-muted)]"}`}>
                    {r.enabled ? "On" : "Off"}
                  </button>
                </div>
              </div>
            );
          })}
          {scope === "tv" || scope === "shared" ? (
            <div className="flex items-center justify-between pt-1">
              <span className="text-[var(--faserf-text-muted)]">20-20-20 corner dot (TV only)</span>
              <button type="button" role="switch" aria-checked={cfg.tv_edge_dot_enabled} onClick={() => void patchConfig({ tv_edge_dot_enabled: !cfg.tv_edge_dot_enabled })} className={`rounded-lg px-2.5 py-0.5 text-[10px] font-semibold ${cfg.tv_edge_dot_enabled ? "bg-ok-soft text-ok" : "bg-[var(--faserf-surface)] text-[var(--faserf-text-muted)]"}`}>
                {cfg.tv_edge_dot_enabled ? "On" : "Off"}
              </button>
            </div>
          ) : null}
        </div>
      </div>

      <WellbeingAnalyticsCard />
    </section>
  );
}

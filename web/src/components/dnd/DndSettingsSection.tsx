// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { Moon, Save } from "lucide-react";
import {
  DEFAULT_DND_CONFIG,
  DEFAULT_GERMAN_REGIONS,
  fetchDndConfig,
  saveDndConfig,
  type AndroidFilterMode,
  type DndConfig,
  type FocusMode,
  type GermanRegionOption,
} from "../../lib/dndApi";
import { hasSessionAuth } from "../../lib/sessionAuth";

const BYPASS_CATEGORIES = ["security", "critical", "alarm", "call", "wellbeing"] as const;
const FOCUS_MODES: ReadonlyArray<{ value: FocusMode; label: string }> = [
  { value: "dnd", label: "Do Not Disturb" },
  { value: "sleep", label: "Sleep" },
  { value: "cinema", label: "Cinema" },
  { value: "work", label: "Work" },
];
const inputCls =
  "rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-2.5 py-1.5 text-xs text-[var(--faserf-text)] tabular-nums";

function SwitchRow({ label, checked, onToggle, hint }: { label: string; checked: boolean; onToggle: () => void; hint?: string }) {
  return (
    <div className="flex items-center justify-between gap-3 rounded-[4px] bg-[var(--faserf-surface-3)] px-3.5 py-2.5 text-xs first:rounded-t-2xl last:rounded-b-2xl">
      <div className="min-w-0">
        <div className="font-medium text-[var(--faserf-text)]">{label}</div>
        {hint && <div className="text-[11px] text-[var(--faserf-text-muted)]">{hint}</div>}
      </div>
      <button
        type="button"
        role="switch"
        aria-checked={checked}
        aria-label={label}
        onClick={onToggle}
        className={`shrink-0 rounded-lg px-2.5 py-1 text-[11px] font-semibold transition ${
          checked ? "bg-ok-soft text-ok ring-1 ring-ok/30" : "bg-[var(--faserf-surface-2)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
        }`}
      >
        {checked ? "On" : "Off"}
      </button>
    </div>
  );
}

export function DndSettingsSection() {
  const [cfg, setCfg] = useState<DndConfig>(DEFAULT_DND_CONFIG);
  const [regions, setRegions] = useState<GermanRegionOption[]>(DEFAULT_GERMAN_REGIONS);
  const [saving, setSaving] = useState(false);
  const [statusMsg, setStatusMsg] = useState<string | null>(null);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    void hasSessionAuth()
      .then((authed) => {
        if (!active || !authed) return;
        return fetchDndConfig().then((res) => { if (active) { setCfg(res.config); setRegions(res.regions); } });
      })
      .catch(() => { /* Keep defaults when offline or unauthenticated */ });
    return () => { active = false; };
  }, []);

  function patch<K extends keyof DndConfig>(key: K, value: DndConfig[K]) {
    setCfg((prev) => ({ ...prev, [key]: value }));
    setStatusMsg(null);
  }

  function toggleCategory(cat: string) {
    const next = new Set(cfg.bypass_categories);
    if (next.has(cat)) next.delete(cat);
    else next.add(cat);
    patch("bypass_categories", [...next]);
  }

  async function handleSave() {
    setSaving(true);
    setStatusMsg(null);
    setErrorMsg(null);
    try {
      setCfg(await saveDndConfig(cfg));
      setStatusMsg("Focus & DND settings saved.");
    } catch {
      setErrorMsg("Failed to save Focus & DND settings.");
    } finally {
      setSaving(false);
    }
  }

  return (
    <section id="settings-focus-dnd" className="space-y-4 rounded-[24px] bg-[var(--faserf-surface-2)] p-5 scroll-mt-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h2 className="flex items-center gap-2 text-base font-semibold text-[var(--faserf-text)]">
            <Moon className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
            Focus & Do Not Disturb
          </h2>
          <p className="text-xs text-[var(--faserf-text-muted)]">
            Opt-in cross-platform quiet hours, holiday awareness, 20:00 Smart Summary, and calm UI tint.
          </p>
        </div>
        <button
          type="button"
          disabled={saving}
          onClick={() => void handleSave()}
          className="inline-flex items-center gap-1.5 rounded-xl bg-[var(--faserf-accent)] px-3.5 py-2 text-xs font-semibold text-[var(--faserf-on-accent)] disabled:opacity-50"
        >
          <Save className="h-3.5 w-3.5" aria-hidden="true" />
          {saving ? "Saving..." : "Save Focus Settings"}
        </button>
      </div>

      {statusMsg && <p className="text-xs font-medium text-ok">{statusMsg}</p>}
      {errorMsg && <p className="text-xs font-medium text-rose-400">{errorMsg}</p>}

      <div className="flex flex-col gap-[2px] overflow-hidden rounded-2xl">
        <SwitchRow
          label="Enable Focus / DND Schedule"
          hint="Opt-in quiet hours synced across Hub, Web, Android, and Desktop."
          checked={cfg.enabled}
          onToggle={() => patch("enabled", !cfg.enabled)}
        />
      </div>

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3">
        <label className="flex flex-col gap-1 text-xs">
          <span className="font-medium text-[var(--faserf-text-muted)]">Focus Mode</span>
          <select aria-label="Focus Mode" value={cfg.focus_mode ?? "dnd"} onChange={(e) => patch("focus_mode", e.target.value as FocusMode)} className={inputCls}>
            {FOCUS_MODES.map((opt) => <option key={opt.value} value={opt.value}>{opt.label}</option>)}
          </select>
        </label>
        <label className="flex flex-col gap-1 text-xs">
          <span className="font-medium text-[var(--faserf-text-muted)]">Holiday Region (Bundesland)</span>
          <select aria-label="Holiday Region" value={cfg.holiday_region} onChange={(e) => patch("holiday_region", e.target.value)} className={inputCls}>
            {regions.map((r) => <option key={r.code} value={r.code}>{r.label} ({r.code})</option>)}
          </select>
        </label>
        <label className="flex flex-col gap-1 text-xs">
          <span className="font-medium text-[var(--faserf-text-muted)]">Android Filter Mode</span>
          <select aria-label="Android Filter Mode" value={cfg.android_filter_mode} onChange={(e) => patch("android_filter_mode", e.target.value as AndroidFilterMode)} className={inputCls}>
            <option value="priority">Priority only</option>
            <option value="alarms">Alarms only</option>
            <option value="none">Total silence (none)</option>
          </select>
        </label>
        <label className="flex flex-col gap-1 text-xs">
          <span className="font-medium text-[var(--faserf-text-muted)]">Weekday Start</span>
          <input type="time" value={cfg.weekday_start} onChange={(e) => patch("weekday_start", e.target.value)} className={inputCls} />
        </label>
        <label className="flex flex-col gap-1 text-xs">
          <span className="font-medium text-[var(--faserf-text-muted)]">Weekday End</span>
          <input type="time" value={cfg.weekday_end} onChange={(e) => patch("weekday_end", e.target.value)} className={inputCls} />
        </label>
        <label className="flex flex-col gap-1 text-xs">
          <span className="font-medium text-[var(--faserf-text-muted)]">Summary Time</span>
          <input type="time" aria-label="Scheduled Summary Time" value={cfg.scheduled_summary_time ?? "20:00"} onChange={(e) => patch("scheduled_summary_time", e.target.value)} className={inputCls} />
        </label>
        <label className="flex flex-col gap-1 text-xs">
          <span className="font-medium text-[var(--faserf-text-muted)]">Weekend / Holiday Eve Start</span>
          <input type="time" value={cfg.weekend_start} onChange={(e) => patch("weekend_start", e.target.value)} className={inputCls} />
        </label>
        <label className="flex flex-col gap-1 text-xs">
          <span className="font-medium text-[var(--faserf-text-muted)]">Weekend / Holiday Eve End</span>
          <input type="time" value={cfg.weekend_end} onChange={(e) => patch("weekend_end", e.target.value)} className={inputCls} />
        </label>
        <label className="flex flex-col gap-1 text-xs">
          <span className="font-medium text-[var(--faserf-text-muted)]">Min Bypass Priority</span>
          <select aria-label="Min Bypass Priority" value={cfg.bypass_min_priority} onChange={(e) => patch("bypass_min_priority", Number(e.target.value))} className={inputCls}>
            {[1, 2, 3, 4, 5, 6].map((p) => <option key={p} value={p}>Priority {p}+</option>)}
          </select>
        </label>
        <label className="flex flex-col gap-1 text-xs">
          <span className="font-medium text-[var(--faserf-text-muted)]">Mindful Pause (s)</span>
          <input type="number" min={0} max={60} value={cfg.mindful_pause_seconds ?? 0} onChange={(e) => patch("mindful_pause_seconds", Number(e.target.value))} className={inputCls} />
        </label>
        <label className="flex flex-col gap-1 text-xs">
          <span className="font-medium text-[var(--faserf-text-muted)]">Mindful Cooldown (min)</span>
          <input type="number" min={1} max={240} value={cfg.mindful_pause_cooldown_minutes ?? 15} onChange={(e) => patch("mindful_pause_cooldown_minutes", Number(e.target.value))} className={inputCls} />
        </label>
        <label className="flex flex-col gap-1 text-xs">
          <span className="font-medium text-[var(--faserf-text-muted)]">Handoff Night Volume Cap (%)</span>
          <input type="number" min={5} max={100} value={cfg.handoff_night_volume_cap_pct ?? 40} onChange={(e) => patch("handoff_night_volume_cap_pct", Number(e.target.value))} className={inputCls} />
        </label>
      </div>

      <div className="flex flex-col gap-[2px] overflow-hidden rounded-2xl">
        <SwitchRow label="Use Home Assistant Holidays" checked={cfg.use_ha_holidays} onToggle={() => patch("use_ha_holidays", !cfg.use_ha_holidays)} />
        <SwitchRow label="Scheduled Summary (20:00)" hint="Batch non-urgent notifications into an evening digest." checked={Boolean(cfg.scheduled_summary_enabled ?? true)} onToggle={() => patch("scheduled_summary_enabled", !(cfg.scheduled_summary_enabled ?? true))} />
        <SwitchRow label="30m Wind-Down Preview" checked={Boolean(cfg.wind_down_enabled ?? true)} onToggle={() => patch("wind_down_enabled", !(cfg.wind_down_enabled ?? true))} />
        <SwitchRow label="Suppress Wellbeing Nudges During Focus" checked={Boolean(cfg.suppress_wellbeing_during_focus ?? true)} onToggle={() => patch("suppress_wellbeing_during_focus", !(cfg.suppress_wellbeing_during_focus ?? true))} />
        <SwitchRow label="Pause Shorts During Focus" checked={Boolean(cfg.pause_shorts_during_focus)} onToggle={() => patch("pause_shorts_during_focus", !cfg.pause_shorts_during_focus)} />
        <SwitchRow label="Calm Home Layout" checked={Boolean(cfg.calm_home_enabled ?? true)} onToggle={() => patch("calm_home_enabled", !(cfg.calm_home_enabled ?? true))} />
        <SwitchRow label="Visual Calm Tint" checked={Boolean(cfg.visual_calm_tint ?? true)} onToggle={() => patch("visual_calm_tint", !(cfg.visual_calm_tint ?? true))} />
        <SwitchRow label="Standby Charging Night Mode" checked={Boolean(cfg.standby_charging_night_mode)} onToggle={() => patch("standby_charging_night_mode", !cfg.standby_charging_night_mode)} />
        <SwitchRow label="Repeat-Urgency 3m Breakthrough" checked={Boolean(cfg.repeat_urgency_breakthrough ?? true)} onToggle={() => patch("repeat_urgency_breakthrough", !(cfg.repeat_urgency_breakthrough ?? true))} />
        <SwitchRow label="Share Focus Status in Comms" checked={Boolean(cfg.share_focus_status_in_comms ?? true)} onToggle={() => patch("share_focus_status_in_comms", !(cfg.share_focus_status_in_comms ?? true))} />
        <SwitchRow label="Bidirectional OS Sync" checked={cfg.bidirectional_os_sync} onToggle={() => patch("bidirectional_os_sync", !cfg.bidirectional_os_sync)} />
      </div>

      <div className="space-y-1.5">
        <div className="text-xs font-medium text-[var(--faserf-text-muted)]">Bypass Categories</div>
        <div className="flex flex-wrap gap-1.5" role="group" aria-label="Bypass categories">
          {BYPASS_CATEGORIES.map((cat) => {
            const active = cfg.bypass_categories.includes(cat);
            return (
              <button
                key={cat}
                type="button"
                aria-pressed={active}
                onClick={() => toggleCategory(cat)}
                className={`rounded-full border px-2.5 py-1 text-[11px] font-semibold capitalize transition ${
                  active ? "border-[var(--faserf-accent)] bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]" : "border-[var(--faserf-border)] bg-[var(--faserf-surface)] text-[var(--faserf-text-muted)]"
                }`}
              >
                {cat}
              </button>
            );
          })}
        </div>
      </div>
    </section>
  );
}

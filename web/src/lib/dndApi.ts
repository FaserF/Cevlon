// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";
import { apiFetch, apiJson } from "./api";
import { hasSessionAuth } from "./sessionAuth";

export type FocusMode = "dnd" | "sleep" | "cinema" | "work";
export type AndroidFilterMode = "priority" | "alarms" | "none";
export type DndOverrideAction = "on" | "off" | "on_1h" | "on_2h" | "pause_30m" | "until_next" | "clear";

export interface GermanRegionOption {
  code: string;
  label: string;
}

export interface DndConfig {
  enabled: boolean;
  focus_mode?: FocusMode;
  weekday_start: string;
  weekday_end: string;
  weekend_start: string;
  weekend_end: string;
  holiday_region: string;
  use_ha_holidays: boolean;
  timezone: string;
  scheduled_summary_enabled?: boolean;
  scheduled_summary_time?: string;
  wind_down_enabled?: boolean;
  wind_down_minutes?: number;
  suppress_wellbeing_during_focus?: boolean;
  pause_shorts_during_focus?: boolean;
  calm_home_enabled?: boolean;
  mindful_pause_seconds?: number;
  mindful_pause_cooldown_minutes?: number;
  visual_calm_tint?: boolean;
  standby_charging_night_mode?: boolean;
  repeat_urgency_breakthrough?: boolean;
  repeat_urgency_window_minutes?: number;
  share_focus_status_in_comms?: boolean;
  handoff_night_volume_cap_pct?: number;
  android_filter_mode: AndroidFilterMode;
  sync_os_dnd: boolean;
  bidirectional_os_sync: boolean;
  bypass_categories: string[];
  bypass_min_priority: number;
  opted_out_devices: string[];
}

export interface DndOverrideState {
  mode: "force_on" | "force_off";
  expires_at: number | null;
  until_next_transition: boolean;
  reason: string;
  origin_device_id?: string;
  created_at?: number;
}

export interface DndStatus {
  ok?: boolean;
  enabled: boolean;
  active: boolean;
  schedule_active: boolean;
  focus_mode?: FocusMode;
  in_wind_down?: boolean;
  minutes_until_start?: number | null;
  reason: string;
  device_opted_out: boolean;
  override: DndOverrideState | null;
  next_transition_at: string;
  next_transition_ts?: number;
  holiday_today: boolean;
  holiday_name_today: string | null;
  holiday_tomorrow: boolean;
  holiday_name_tomorrow: string | null;
  calm_home_active?: boolean;
  visual_calm_active?: boolean;
  comms_auto_hint?: string | null;
  pending_digest_count?: number;
  seq?: number;
  config: DndConfig;
}

export interface DndDigestItem { id: string; title?: string; message?: string; category?: string; source?: string; created_at?: string | number; }
export interface DndDigestSummary { headline: string; total_count: number; groups: Record<string, number>; highlights: string[]; slot?: string; }
export interface DndDigestResponse { ok: boolean; items: DndDigestItem[]; summary: DndDigestSummary; }
export interface ContinuityState { ok: boolean; dnd?: DndStatus; [key: string]: unknown; }

export const DND_UPDATED_EVENT = "cevlon:dnd-updated";

export const DEFAULT_GERMAN_REGIONS: GermanRegionOption[] = [
  { code: "DE-ALL", label: "Germany (Nationwide)" }, { code: "DE-BW", label: "Baden-Württemberg" },
  { code: "DE-BY", label: "Bayern" }, { code: "DE-BE", label: "Berlin" },
  { code: "DE-BB", label: "Brandenburg" }, { code: "DE-HB", label: "Bremen" },
  { code: "DE-HH", label: "Hamburg" }, { code: "DE-HE", label: "Hessen" },
  { code: "DE-MV", label: "Mecklenburg-Vorpommern" }, { code: "DE-NI", label: "Niedersachsen" },
  { code: "DE-NW", label: "Nordrhein-Westfalen" }, { code: "DE-RP", label: "Rheinland-Pfalz" },
  { code: "DE-SL", label: "Saarland" }, { code: "DE-SN", label: "Sachsen" },
  { code: "DE-ST", label: "Sachsen-Anhalt" }, { code: "DE-SH", label: "Schleswig-Holstein" },
  { code: "DE-TH", label: "Thüringen" },
];

export const DEFAULT_DND_CONFIG: DndConfig = {
  enabled: false, focus_mode: "dnd", weekday_start: "22:30", weekday_end: "07:00",
  weekend_start: "23:59", weekend_end: "09:00", holiday_region: "DE-ALL", use_ha_holidays: true,
  timezone: "Europe/Berlin", scheduled_summary_enabled: true, scheduled_summary_time: "20:00",
  wind_down_enabled: true, wind_down_minutes: 30, suppress_wellbeing_during_focus: true,
  pause_shorts_during_focus: false, calm_home_enabled: true, mindful_pause_seconds: 0,
  mindful_pause_cooldown_minutes: 15, visual_calm_tint: true, standby_charging_night_mode: false,
  repeat_urgency_breakthrough: true, repeat_urgency_window_minutes: 3, share_focus_status_in_comms: true,
  handoff_night_volume_cap_pct: 40, android_filter_mode: "priority", sync_os_dnd: true,
  bidirectional_os_sync: true, bypass_categories: ["security", "critical", "alarm", "call"],
  bypass_min_priority: 5, opted_out_devices: [],
};

const REASON_LABELS: Record<string, string> = {
  schedule_weekday: "Weekday schedule", schedule_weekend: "Weekend schedule",
  schedule_holiday_eve: "Holiday eve schedule", outside_schedule: "Outside schedule",
  manual_on: "Manual Focus on", manual_off: "Manual Focus off", manual_on_1h: "Manual Focus (1h)",
  manual_on_2h: "Manual Focus (2h)", manual_pause_30m: "Paused for 30m",
  manual_until_next: "Override until next shift", os_sync_toggle: "Synced from OS",
  device_opt_out: "Opted out on this device", disabled: "Focus disabled",
};

export function dispatchDndUpdated(): void {
  if (typeof window !== "undefined") window.dispatchEvent(new CustomEvent(DND_UPDATED_EVENT));
}

export function formatDndReason(reason: string): string {
  return REASON_LABELS[reason] ?? reason.replace(/_/g, " ");
}

export async function fetchDndStatus(deviceId?: string): Promise<DndStatus | null> {
  const qs = deviceId ? `?device_id=${encodeURIComponent(deviceId)}` : "";
  const resp = await apiFetch(`/api/dnd/status${qs}`);
  if (!resp.ok) return null;
  const data = (await resp.json()) as Partial<DndStatus>;
  return typeof data.enabled === "boolean" && typeof data.active === "boolean" ? (data as DndStatus) : null;
}

export async function fetchDndConfig(): Promise<{ config: DndConfig; regions: GermanRegionOption[] }> {
  const data = await apiJson<{ ok: boolean; config: DndConfig; regions?: GermanRegionOption[] }>("/api/dnd/config");
  return { config: { ...DEFAULT_DND_CONFIG, ...data.config }, regions: data.regions?.length ? data.regions : DEFAULT_GERMAN_REGIONS };
}

export async function saveDndConfig(patch: Partial<DndConfig>, originDeviceId = "web"): Promise<DndConfig> {
  const data = await apiJson<{ ok: boolean; config: DndConfig }>("/api/dnd/config", {
    method: "PUT", body: JSON.stringify({ ...patch, origin_device_id: originDeviceId }),
  });
  dispatchDndUpdated();
  return { ...DEFAULT_DND_CONFIG, ...data.config };
}

export async function applyDndOverride(action: DndOverrideAction, originDeviceId = "web"): Promise<DndStatus> {
  const data = await apiJson<DndStatus>("/api/dnd/override", {
    method: "POST", body: JSON.stringify({ action, origin_device_id: originDeviceId }),
  });
  dispatchDndUpdated();
  return data;
}

export async function setDndDeviceOptOut(deviceId: string, optedOut: boolean): Promise<DndConfig> {
  const data = await apiJson<{ ok: boolean; config: DndConfig }>("/api/dnd/device-opt-out", {
    method: "POST", body: JSON.stringify({ device_id: deviceId, opted_out: optedOut }),
  });
  dispatchDndUpdated();
  return { ...DEFAULT_DND_CONFIG, ...data.config };
}

export const fetchDndDigest = () => apiJson<DndDigestResponse>("/api/dnd/digest");
export const fetchContinuityState = () => apiJson<ContinuityState>("/api/continuity/state");

export async function flushDndDigest(): Promise<DndDigestResponse> {
  const data = await apiJson<DndDigestResponse>("/api/dnd/digest/flush", { method: "POST" });
  dispatchDndUpdated();
  return data;
}

export function useCevlonDnd(pollMs = 30000) {
  const [status, setStatus] = useState<DndStatus | null>(null);
  const [loading, setLoading] = useState(false);

  const refresh = useCallback(async () => {
    try {
      if (!(await hasSessionAuth())) return;
      setLoading(true);
      const next = await fetchDndStatus();
      if (next) setStatus(next);
    } catch { /* Offline or hub DND unavailable */ } finally { setLoading(false); }
  }, []);

  useEffect(() => {
    void refresh();
    const timer = window.setInterval(() => void refresh(), pollMs);
    const onRefresh = () => void refresh();
    window.addEventListener("focus", onRefresh);
    window.addEventListener(DND_UPDATED_EVENT, onRefresh);
    return () => {
      window.clearInterval(timer);
      window.removeEventListener("focus", onRefresh);
      window.removeEventListener(DND_UPDATED_EVENT, onRefresh);
    };
  }, [pollMs, refresh]);

  return { status, loading, refresh };
}

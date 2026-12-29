// SPDX-License-Identifier: GPL-3.0-only
import { apiJson } from "./api";
import type {
  EscalationTier,
  WellbeingKind,
  WellbeingState,
} from "@faserf/notifications";

export type WellbeingPreset = "off" | "relaxed" | "balanced" | "strict" | "custom";
export type WellbeingPlatform = "phone" | "tv" | "desktop" | "web";
export type CircadianProfile = "circadian_3stage" | "fixed_evening" | "all_day_mild" | "custom";
export type CircadianScheduleMode = "ha_sun" | "manual";

export interface CircadianConfig {
  enabled: boolean;
  profile: CircadianProfile;
  schedule_mode: CircadianScheduleMode;
  day_start_min: number;
  evening_start_min: number;
  night_start_min: number;
  wind_down_start_min: number;
  morning_end_min: number;
  evening_kelvin: number;
  night_kelvin: number;
  wind_down_kelvin: number;
  night_dim_pct: number;
  wind_down_dim_pct: number;
  transition_minutes: number;
  wind_down_grayscale: boolean;
  reading_comfort: boolean;
  pause_during_hdr: boolean;
  cinema_pause_until_ms: number;
}

export interface ReminderPolicy {
  enabled: boolean;
  interval_min: number;
  snooze_min: 5 | 10 | 15 | 30;
  daily_cap: number;
  max_tier: EscalationTier;
  escalate_opt_in: boolean;
}

export interface ShortsPolicySync {
  daily_limit_enabled: boolean;
  daily_max_minutes: number;
  daily_max_items: number;
  session_limit_enabled: boolean;
  session_max_minutes: number;
  quiet_windows_enabled: boolean;
  dopamine_dimming_enabled: boolean;
}

export interface WellbeingSuppressionConfig {
  cinema: boolean;
  meeting: boolean;
  away: boolean;
  dnd: boolean;
  fullscreen_game: boolean;
}

export interface WellbeingHaEntities {
  sun: string;
  presence: string;
  cinema: string;
  meeting: string;
  co2: string;
  humidity: string;
  bias_light: string;
  room_lights: string;
}

export interface WellbeingHaHooks {
  enabled: boolean;
  light_entity: string;
  desk_entity: string;
  tts_entity: string;
  bias_light_enabled: boolean;
  bias_brightness_pct: number;
  bias_kelvin: number;
}

export interface WellbeingConfigV2 {
  schema_version: 2;
  preset: WellbeingPreset;
  enabled: boolean;
  tv_edge_dot_enabled: boolean;
  circadian: CircadianConfig;
  reminders: Record<WellbeingKind, ReminderPolicy>;
  suppression: WellbeingSuppressionConfig;
  device_overrides: Partial<Record<WellbeingPlatform, Record<string, unknown>>>;
  shorts_policy: ShortsPolicySync;
  ha_entities: WellbeingHaEntities;
  ha_hooks: WellbeingHaHooks;
}

export interface WellbeingHaContext {
  is_dark_outside: boolean;
  sunset_min: number | null;
  sunrise_min: number | null;
  presence_home: boolean;
  cinema_mode: boolean;
  in_meeting: boolean;
  suggest_ventilation: boolean;
  ha_connected: boolean;
}

export interface WellbeingReminderSnapshot {
  kind: WellbeingKind;
  enabled: boolean;
  active_minutes: number;
  threshold_minutes: number;
  snooze_min: number;
  daily_cap: number;
  prompts_today: number;
  tier: EscalationTier | null;
  due: boolean;
  snoozed: boolean;
  snoozed_until: number;
  last_ack_at: number;
}

export interface WellbeingDailySummary {
  date: string;
  total_minutes: number;
  shorts_minutes: number;
  by_platform: Record<WellbeingPlatform, number>;
  breaks_acked: number;
  breaks_snoozed: number;
  hourly_minutes: number[];
}

export interface WellbeingAnalyticsSummary {
  ok: boolean;
  days: WellbeingDailySummary[];
  today: WellbeingDailySummary;
  total_7d_minutes: number;
  total_30d_minutes: number;
  avg_daily_minutes: number;
  peak_hour: number;
  break_compliance_pct: number;
}

export interface WellbeingSnapshotV2 {
  ok: boolean;
  user_id: string;
  platform?: WellbeingPlatform | null;
  total_screen_minutes: number;
  shorts_minutes: number;
  by_platform: Record<WellbeingPlatform, number>;
  suppressed: boolean;
  suppression_reasons: string[];
  cinema_paused: boolean;
  cinema_pause_until_ms: number;
  in_wind_down: boolean;
  late_night_dnd_minutes: number;
  ha_context: WellbeingHaContext;
  config: WellbeingConfigV2;
  effective_config: WellbeingConfigV2;
  reminders: Record<WellbeingKind, WellbeingReminderSnapshot>;
  states?: WellbeingState[];
  today_summary?: WellbeingDailySummary;
  updated_at: number;
}

export const WELLBEING_KINDS: readonly WellbeingKind[] = [
  "eye_care_20_20_20",
  "stand_up",
  "hydration_stretch",
  "shorts_limit",
];

export async function fetchWellbeingState(platform: WellbeingPlatform = "web"): Promise<WellbeingSnapshotV2> {
  return apiJson<WellbeingSnapshotV2>(`/api/v1/wellbeing/state?platform=${encodeURIComponent(platform)}`);
}

export async function patchWellbeingConfig(patch: Record<string, unknown>): Promise<WellbeingSnapshotV2> {
  return apiJson<WellbeingSnapshotV2>("/api/v1/wellbeing/config", {
    method: "PATCH",
    body: JSON.stringify(patch),
  });
}

export async function applyWellbeingPreset(preset: WellbeingPreset | "calm_defaults"): Promise<WellbeingSnapshotV2> {
  return apiJson<WellbeingSnapshotV2>("/api/v1/wellbeing/preset", {
    method: "POST",
    body: JSON.stringify({ preset }),
  });
}

export async function toggleWellbeingCinemaPause(active?: boolean, minutes = 120): Promise<WellbeingSnapshotV2> {
  return apiJson<WellbeingSnapshotV2>("/api/v1/wellbeing/cinema-pause", {
    method: "POST",
    body: JSON.stringify({ ...(active === undefined ? {} : { active }), minutes }),
  });
}

export async function sendWellbeingHeartbeat(
  deviceId: string,
  activeMinutesDelta: number,
  shortsMinutesDelta = 0,
  platform: WellbeingPlatform = "web",
): Promise<WellbeingSnapshotV2> {
  return apiJson<WellbeingSnapshotV2>("/api/v1/wellbeing/heartbeat", {
    method: "POST",
    body: JSON.stringify({
      device_id: deviceId,
      platform,
      active_minutes_delta: activeMinutesDelta,
      shorts_minutes_delta: shortsMinutesDelta,
    }),
  });
}

export async function ackWellbeing(reminderType: WellbeingKind | "all"): Promise<WellbeingSnapshotV2> {
  return apiJson<WellbeingSnapshotV2>("/api/v1/wellbeing/ack", {
    method: "POST",
    body: JSON.stringify({ reminder_type: reminderType, kind: reminderType }),
  });
}

export async function snoozeWellbeing(reminderType: WellbeingKind | "all", minutes = 15): Promise<WellbeingSnapshotV2> {
  return apiJson<WellbeingSnapshotV2>("/api/v1/wellbeing/snooze", {
    method: "POST",
    body: JSON.stringify({ reminder_type: reminderType, kind: reminderType, minutes, snooze_minutes: minutes }),
  });
}

export async function fetchWellbeingAnalytics(): Promise<WellbeingAnalyticsSummary> {
  return apiJson<WellbeingAnalyticsSummary>("/api/v1/wellbeing/analytics");
}

export async function resetWellbeingAnalytics(): Promise<WellbeingAnalyticsSummary> {
  return apiJson<WellbeingAnalyticsSummary>("/api/v1/wellbeing/analytics/reset", { method: "POST" });
}

export function subscribeWellbeingStream(onSnapshot: (event: string, snap: WellbeingSnapshotV2) => void): () => void {
  if (typeof window === "undefined" || typeof EventSource === "undefined") return () => {};
  const es = new EventSource("./api/v1/wellbeing/stream", { withCredentials: true });
  const events = ["wellbeing.snapshot", "wellbeing.heartbeat", "wellbeing.ack", "wellbeing.snooze", "wellbeing.config_updated", "wellbeing.cinema_pause"];
  for (const name of events) {
    es.addEventListener(name, (ev) => {
      try {
        const parsed = JSON.parse((ev as MessageEvent).data) as WellbeingSnapshotV2;
        if (parsed && parsed.ok) onSnapshot(name, parsed);
      } catch {
        // Ignore malformed SSE payload
      }
    });
  }
  return () => es.close();
}

export function computeCircadianWebFilter(
  cfg: CircadianConfig | undefined,
  haSunsetMin: number | null,
  isDarkOutside: boolean | null,
  now = new Date(),
): { active: boolean; kelvin: number; dimOpacity: number; warmOpacity: number; grayscale: number } {
  if (!cfg || !cfg.enabled) {
    return { active: false, kelvin: 6500, dimOpacity: 0, warmOpacity: 0, grayscale: 0 };
  }
  if (cfg.cinema_pause_until_ms > now.getTime()) {
    return { active: false, kelvin: 6500, dimOpacity: 0, warmOpacity: 0, grayscale: 0 };
  }
  const m = now.getHours() * 60 + now.getMinutes();
  const evStart = cfg.schedule_mode === "ha_sun" && haSunsetMin !== null ? haSunsetMin : cfg.evening_start_min;
  const nightStart = cfg.night_start_min;
  const wdStart = cfg.wind_down_start_min;
  const morningEnd = cfg.morning_end_min;
  let kelvin = 6500;
  let dimPct = 0;
  let grayscale = 0;
  if (m >= wdStart || m < morningEnd) {
    kelvin = cfg.wind_down_kelvin;
    dimPct = cfg.wind_down_grayscale ? cfg.wind_down_dim_pct : cfg.night_dim_pct;
    grayscale = cfg.wind_down_grayscale ? 0.35 : 0;
  } else if (m >= nightStart) {
    kelvin = cfg.night_kelvin;
    dimPct = cfg.night_dim_pct;
  } else if (m >= evStart || (cfg.schedule_mode === "ha_sun" && isDarkOutside === true && m >= 900)) {
    kelvin = cfg.evening_kelvin;
    dimPct = 0;
  } else if (cfg.profile === "all_day_mild") {
    kelvin = 5000;
    dimPct = 2;
  }
  const warmth = Math.max(0, Math.min(1, (6500 - kelvin) / (6500 - 1800)));
  return {
    active: kelvin < 6400 || dimPct > 0 || grayscale > 0,
    kelvin,
    dimOpacity: Math.max(0, Math.min(0.55, dimPct / 100)),
    warmOpacity: warmth * 0.24,
    grayscale,
  };
}

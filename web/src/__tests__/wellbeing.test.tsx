// SPDX-License-Identifier: GPL-3.0-only
import { describe, expect, it } from "vitest";
import { computeCircadianWebFilter, type CircadianConfig } from "../lib/wellbeingApi";

const BASE_CIRCADIAN: CircadianConfig = {
  enabled: true,
  profile: "circadian_3stage",
  schedule_mode: "ha_sun",
  day_start_min: 420,
  evening_start_min: 1110,
  night_start_min: 1290,
  wind_down_start_min: 1410,
  morning_end_min: 390,
  evening_kelvin: 3800,
  night_kelvin: 3000,
  wind_down_kelvin: 2400,
  night_dim_pct: 12,
  wind_down_dim_pct: 25,
  transition_minutes: 20,
  wind_down_grayscale: true,
  reading_comfort: false,
  pause_during_hdr: true,
  cinema_pause_until_ms: 0,
};

describe("computeCircadianWebFilter", () => {
  it("stays neutral during daytime and disables cleanly during cinema pause", () => {
    const noon = new Date("2026-12-29T12:00:00");
    expect(computeCircadianWebFilter(BASE_CIRCADIAN, 1020, false, noon).active).toBe(false);

    const night = new Date("2026-12-29T22:00:00");
    const activeNight = computeCircadianWebFilter(BASE_CIRCADIAN, 1020, true, night);
    expect(activeNight.active).toBe(true);
    expect(activeNight.kelvin).toBe(3000);
    expect(activeNight.dimOpacity).toBeCloseTo(0.12, 2);

    const paused = { ...BASE_CIRCADIAN, cinema_pause_until_ms: night.getTime() + 60_000 };
    expect(computeCircadianWebFilter(paused, 1020, true, night).active).toBe(false);
  });

  it("activates wind-down grayscale late at night and honors HA sunset", () => {
    const late = new Date("2026-12-29T23:45:00");
    const wd = computeCircadianWebFilter(BASE_CIRCADIAN, 990, true, late);
    expect(wd.kelvin).toBe(2400);
    expect(wd.grayscale).toBeGreaterThan(0);

    const earlyWinter = new Date("2026-12-29T16:45:00"); // 1005m >= 990m sunset
    const ev = computeCircadianWebFilter(BASE_CIRCADIAN, 990, true, earlyWinter);
    expect(ev.active).toBe(true);
    expect(ev.kelvin).toBe(3800);
  });
});

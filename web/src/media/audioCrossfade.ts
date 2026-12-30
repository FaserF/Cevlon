// SPDX-License-Identifier: GPL-3.0-only
export type CrossfadeCurve = "linear" | "equal_power" | "s_curve" | "exponential_dip";

/** Returns [outgoingGain, incomingGain] for normalized progress t in [0, 1]. */
export function computeCrossfadeGains(curve: CrossfadeCurve, progress01: number): [number, number] {
  const t = Math.max(0, Math.min(1, Number.isFinite(progress01) ? progress01 : 0));
  switch (curve) {
    case "linear":
      return [1 - t, t];
    case "equal_power":
      return [Math.cos(t * Math.PI * 0.5), Math.sin(t * Math.PI * 0.5)];
    case "s_curve": {
      const s = t * t * (3 - 2 * t);
      return [1 - s, s];
    }
    case "exponential_dip":
      return [(1 - t) * (1 - t), t * t];
  }
}

/** Pure podcast dead-air detector triggering only after sustained low RMS >= minSilenceMs. */
export class PodcastSilenceDetector {
  private accumMs = 0;

  constructor(
    private readonly thresholdDbfs = -42,
    private readonly minSilenceMs = 600,
  ) {}

  reset(): void {
    this.accumMs = 0;
  }

  feedFrame(rmsDbfs: number, frameDurationMs: number): boolean {
    if (rmsDbfs < this.thresholdDbfs) {
      this.accumMs += Math.max(0, frameDurationMs);
      return this.accumMs >= this.minSilenceMs;
    }
    this.accumMs = 0;
    return false;
  }
}

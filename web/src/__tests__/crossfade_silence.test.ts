// SPDX-License-Identifier: GPL-3.0-only
import { createElement } from "react";
import { describe, expect, it, vi } from "vitest";
import { fireEvent, render, screen } from "@testing-library/react";
import { computeCrossfadeGains, PodcastSilenceDetector } from "../media/audioCrossfade";
import { buildDefaultAudioLabConfig } from "../media/audioLabEngine";
import { AudioLabPanel } from "../components/media/AudioLabPanel";
import { WebAudioDspGraph } from "../media/webAudioGraph";

describe("Crossfade curves and podcast silence detector", () => {
  it("preserves equal-power unity sum at midpoint", () => {
    const [outG, inG] = computeCrossfadeGains("equal_power", 0.5);
    expect(outG * outG + inG * inG).toBeCloseTo(1, 5);
    expect(computeCrossfadeGains("s_curve", 0.5)).toEqual([0.5, 0.5]);
    expect(computeCrossfadeGains("linear", 0)).toEqual([1, 0]);
    expect(computeCrossfadeGains("exponential_dip", 1)).toEqual([0, 1]);
  });

  it("triggers silence skip only after minSilenceMs", () => {
    const det = new PodcastSilenceDetector(-42, 600);
    expect(det.feedFrame(-50, 300)).toBe(false);
    expect(det.feedFrame(-48, 350)).toBe(true);
    expect(det.feedFrame(-20, 100)).toBe(false);
    expect(det.feedFrame(-55, 300)).toBe(false);
  });

  it("defaults AudioLabConfig crossfadeCurve to equal_power and updates via AudioLabPanel", () => {
    const cfg = buildDefaultAudioLabConfig();
    expect(cfg.crossfadeCurve).toBe("equal_power");
    const onChange = vi.fn();
    render(
      createElement(AudioLabPanel, {
        config: cfg,
        signalPath: {
          codec: "FLAC",
          sampleRateHz: 44100,
          bitDepth: 16,
          bitrateKbps: 1411,
          spectralCutoffHz: 22050,
          verdict: "lossless_verified",
          label: "Lossless",
        },
        positionSec: 12,
        sleepRemainingSec: null,
        onChange,
      }),
    );
    expect(screen.getByRole("button", { name: "Linear" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Equal Power" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "S-Curve" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Exp Dip" })).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "S-Curve" }));
    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({ crossfadeCurve: "s_curve" }));
  });

  it("shows Still watching warning banner when sleepRemainingSec <= 30 and extends +15m", () => {
    const cfg = buildDefaultAudioLabConfig();
    const onChange = vi.fn();
    render(
      createElement(AudioLabPanel, {
        config: cfg,
        signalPath: {
          codec: "FLAC",
          sampleRateHz: 44100,
          bitDepth: 16,
          bitrateKbps: 1411,
          spectralCutoffHz: 22050,
          verdict: "lossless_verified",
          label: "Lossless",
        },
        positionSec: 12,
        sleepRemainingSec: 20,
        onChange,
      }),
    );
    expect(screen.getByText(/Still watching\? \(20s\)/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "+15m" }));
    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({ sleepTimerMinutes: 15 }));
    fireEvent.click(screen.getByRole("button", { name: "Cancel" }));
    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({ sleepTimerMinutes: null }));
  });

  it("handles silence skip and crossfadeCurve safely on unattached WebAudioDspGraph", () => {
    const graph = new WebAudioDspGraph();
    expect(graph.readRmsDbfs()).toBeNull();
    expect(graph.evaluateSilenceSkip(false, 150)).toBe(false);
    expect(graph.evaluateSilenceSkip(true, 150)).toBe(false);
    expect(() => graph.crossfadeBeatAware("B", 2, true, "s_curve")).not.toThrow();
    vi.spyOn(graph, "readRmsDbfs").mockReturnValue(-120);
    expect(graph.evaluateSilenceSkip(true, 1000)).toBe(false);
    graph.dispose();
  });

  it("treats undefined sleepRemainingSec as inactive and supports onExtendSleepTimer", () => {
    const cfg = buildDefaultAudioLabConfig();
    const onExtendSleepTimer = vi.fn();
    const { rerender } = render(
      createElement(AudioLabPanel, {
        config: cfg,
        signalPath: { codec: "FLAC", sampleRateHz: 44100, bitDepth: 16, bitrateKbps: 1411, spectralCutoffHz: 22050, verdict: "lossless_verified", label: "Lossless" },
        positionSec: 12,
        sleepRemainingSec: undefined,
        onChange: vi.fn(),
        onExtendSleepTimer,
      }),
    );
    expect(screen.queryByText(/Still watching\?/)).toBeNull();
    rerender(
      createElement(AudioLabPanel, {
        config: cfg,
        signalPath: { codec: "FLAC", sampleRateHz: 44100, bitDepth: 16, bitrateKbps: 1411, spectralCutoffHz: 22050, verdict: "lossless_verified", label: "Lossless" },
        positionSec: 12,
        sleepRemainingSec: 15,
        onChange: vi.fn(),
        onExtendSleepTimer,
      }),
    );
    fireEvent.click(screen.getByRole("button", { name: "+15m" }));
    expect(onExtendSleepTimer).toHaveBeenCalledWith(15);
  });
});

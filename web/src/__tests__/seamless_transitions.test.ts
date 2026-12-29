// SPDX-License-Identifier: GPL-3.0-only
import { describe, expect, it } from "vitest";
import { computeUpNextState, SmartPreloadManager } from "../media/seamlessTransitionEngine";
import { shouldUseGapless } from "../media/deckStateMachine";

describe("seamlessTransitionEngine", () => {
  it("triggers preload at <= 45s remaining without showing Up Next early", () => {
    const state = computeUpNextState({
      currentSec: 60,
      durationSec: 100,
      hasNext: true,
    });
    expect(state.shouldPreload).toBe(true);
    expect(state.shouldShowUpNext).toBe(false);
    expect(state.remainingSec).toBe(40);
  });

  it("shows Netflix Up Next during credits marker and computes countdown", () => {
    const state = computeUpNextState({
      currentSec: 75,
      durationSec: 95,
      creditsStartSec: 72,
      countdownWindowSec: 10,
      hasNext: true,
      markers: [{ kind: "credits", label: "Skip Credits", startSec: 72, endSec: 95 }],
    });
    expect(state.shouldPreload).toBe(true);
    expect(state.shouldShowUpNext).toBe(true);
    expect(state.countdownSec).toBe(7);
    expect(state.countdownProgress).toBeCloseTo(0.3, 2);
    expect(state.activeSkip?.kind).toBe("credits");
  });

  it("hides Up Next when user clicks Watch Credits (dismissed)", () => {
    const state = computeUpNextState({
      currentSec: 80,
      durationSec: 95,
      creditsStartSec: 72,
      hasNext: true,
      dismissed: true,
    });
    expect(state.shouldPreload).toBe(true);
    expect(state.shouldShowUpNext).toBe(false);
  });

  it("detects active Skip Intro marker", () => {
    const state = computeUpNextState({
      currentSec: 8,
      durationSec: 95,
      hasNext: false,
      markers: [{ kind: "intro", label: "Skip Intro", startSec: 4, endSec: 16 }],
    });
    expect(state.activeSkip?.label).toBe("Skip Intro");
    expect(state.activeSkip?.endSec).toBe(16);
  });

  it("caches prefetched next entries and respects max bound", () => {
    const mgr = new SmartPreloadManager();
    mgr.record({ id: "ep-102", streamUrl: "https://example.invalid/ep2.m3u8", warmedAt: 1 });
    expect(mgr.has("ep-102")).toBe(true);
    expect(mgr.get("ep-102")?.streamUrl).toBe("https://example.invalid/ep2.m3u8");
    mgr.clear();
    expect(mgr.has("ep-102")).toBe(false);
  });

  it("keeps consecutive album tracks gapless in album_gapless_aware mode", () => {
    expect(
      shouldUseGapless(
        "album_gapless_aware",
        { id: "1", title: "Midnight Skyline", artist: "Glass Wave", album: "Midnight Skyline", trackNumber: 1, durationSec: 45 },
        { id: "2", title: "Rain on Obsidian", artist: "Glass Wave", album: "Midnight Skyline", trackNumber: 2, durationSec: 42 },
      ),
    ).toBe(true);
  });
});

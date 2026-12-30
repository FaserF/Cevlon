// SPDX-License-Identifier: GPL-3.0-only
import { describe, expect, it } from "vitest";
import {
  detectBestPartSec,
  nextVideoZoom,
  shouldHoldOutgoingMetadata,
  transformUpcomingQueue,
} from "../components/media/mediaParityHelpers";
import {
  evaluateWatchTogetherSync,
  extendSleepTimer,
  getSleepTimerPhase,
  moveFavoriteStation,
  pickNextWatchPartyHost,
  selectLyricQuoteRange,
  tickSleepTimer,
} from "../media/sleepAndWatchParty";
import { analyzeSpectralShelf, buildSignalPathReport } from "../media/spectralCheck";

describe("Media parity helper edge cases", () => {
  it("handles metadata hold and video zoom cycle", () => {
    expect(shouldHoldOutgoingMetadata(true, 0.25)).toBe(true);
    expect(shouldHoldOutgoingMetadata(true, 0.5)).toBe(false);
    expect(shouldHoldOutgoingMetadata(false, 0.1)).toBe(false);
    expect(nextVideoZoom(1)).toBe(1.25);
    expect(nextVideoZoom(1.25)).toBe(1.5);
    expect(nextVideoZoom(1.5)).toBe(2);
    expect(nextVideoZoom(2)).toBe(1);
  });

  it("detects repeated chorus only when >= 4 lines and >= 12 chars", () => {
    expect(detectBestPartSec([])).toBeNull();
    const shortLines = [
      { start_ms: 0, end_ms: 900, original: "yeah yeah" },
      { start_ms: 1000, end_ms: 1900, original: "yeah yeah" },
      { start_ms: 2000, end_ms: 2900, original: "yeah yeah" },
      { start_ms: 3000, end_ms: 3900, original: "yeah yeah" },
    ];
    expect(detectBestPartSec(shortLines)).toBeNull();
    const chorus = [
      { start_ms: 1000, end_ms: 4000, original: "Intro verse goes right here" },
      { start_ms: 15000, end_ms: 18000, original: "Hold on to the midnight light!" },
      { start_ms: 30000, end_ms: 33000, original: "Another bridge line singing" },
      { start_ms: 45000, end_ms: 48000, original: "hold on to the midnight light" },
    ];
    expect(detectBestPartSec(chorus)).toBe(15);
  });

  it("transforms upcoming queue without losing active item", () => {
    const q = [
      { id: "a", title: "Alpha" },
      { id: "b", title: "Bravo" },
      { id: "b", title: "Bravo Dup" },
      { id: "c", title: "Charlie" },
      { id: "d", title: "Delta" },
      { id: "a", title: "Alpha Dup" },
    ];
    const deduped = transformUpcomingQueue(q, 1, "dedupe");
    expect(deduped.map((t) => t.id)).toEqual(["a", "b", "c", "d"]);
    expect(transformUpcomingQueue(deduped, 1, "reverse").map((t) => t.id)).toEqual(["a", "b", "d", "c"]);
    expect(transformUpcomingQueue(deduped, 1, "sort").map((t) => t.id)).toEqual(["a", "b", "c", "d"]);
    const shuffled = transformUpcomingQueue(deduped, 1, "shuffle");
    expect(shuffled.slice(0, 2).map((t) => t.id)).toEqual(["a", "b"]);
    expect(shuffled.slice(2).map((t) => t.id).sort()).toEqual(["c", "d"]);
  });

  it("covers sleep timer, watch party, lyric quote cap & immutable radio reorder", () => {
    let st = { remainingSec: 40, warningThresholdSec: 30, extendBySec: 900, active: true };
    expect(getSleepTimerPhase(st)).toBe("armed");
    st = tickSleepTimer(st, -5);
    expect(st.remainingSec).toBe(40);
    st = tickSleepTimer(st, 15);
    expect(getSleepTimerPhase(st)).toBe("warn_still_watching");
    st = extendSleepTimer(st);
    expect(st.remainingSec).toBe(925);
    st = tickSleepTimer(st, 2000);
    expect(getSleepTimerPhase(st)).toBe("expired");
    expect(getSleepTimerPhase({ ...st, active: false })).toBe("idle");

    expect(evaluateWatchTogetherSync(1000, 1300, false).kind).toBe("none");
    expect(evaluateWatchTogetherSync(1000, 1800, false).tempoRatio).toBe(1.05);
    expect(evaluateWatchTogetherSync(1800, 1000, false).tempoRatio).toBe(0.95);
    expect(evaluateWatchTogetherSync(1000, 5000, false).kind).toBe("hard_seek");
    expect(evaluateWatchTogetherSync(1000, 5000, true).kind).toBe("wait_for_peers");
    expect(pickNextWatchPartyHost("h", ["", " ", "h", "z", "a"])).toBe("a");
    expect(pickNextWatchPartyHost("h", ["h"])).toBeNull();

    expect(selectLyricQuoteRange([], 0, 2)).toEqual([]);
    expect(selectLyricQuoteRange(["1", "2", "3", "4", "5", "6"], 1, 5)).toEqual(["2", "3", "4", "5"]);

    const favs = ["r1", "r2", "r3"];
    expect(moveFavoriteStation(favs, 0, 2)).toEqual(["r2", "r3", "r1"]);
    expect(favs).toEqual(["r1", "r2", "r3"]);
    expect(moveFavoriteStation(favs, -1, 1)).toEqual(favs);
    expect(moveFavoriteStation(favs, 1, 1)).toEqual(favs);
  });

  it("classifies spectral shelf boundaries accurately", () => {
    expect(analyzeSpectralShelf([], 44_100).verdict).toBe("unknown");
    const silent = new Array(256).fill(-100);
    expect(analyzeSpectralShelf(silent, 44_100).verdict).toBe("checking");

    const lossy44 = new Array(256).fill(-110);
    for (let i = 0; i < 180; i += 1) lossy44[i] = -20;
    expect(analyzeSpectralShelf(lossy44, 44_100).verdict).toBe("lossy_source");

    const full44 = new Array(256).fill(-20);
    expect(buildSignalPathReport({ codec: "FLAC", sampleRateHz: 44_100, fftMagnitudesDb: full44 }).verdict).toBe("lossless_verified");
    expect(buildSignalPathReport({ codec: "FLAC", sampleRateHz: 96_000, bitDepth: 24, lowByteActive: false, fftMagnitudesDb: full44 }).verdict).toBe("bit_depth_16_only");
    const up96 = new Array(256).fill(-110);
    for (let i = 0; i < 100; i += 1) up96[i] = -20;
    expect(analyzeSpectralShelf(up96, 96_000).verdict).toBe("upsampled");
  });
});

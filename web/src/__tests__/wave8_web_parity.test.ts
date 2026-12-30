// SPDX-License-Identifier: GPL-3.0-only
import { describe, expect, it } from "vitest";
import {
  evaluateWatchTogetherSync,
  extendSleepTimer,
  getSleepTimerPhase,
  moveFavoriteStation,
  pickNextWatchPartyHost,
  selectLyricQuoteRange,
  tickSleepTimer,
} from "../media/sleepAndWatchParty";

describe("Wave 8 Web SleepTimer, Watch Together v2, Quotes & Radio Order", () => {
  it("handles 30s still-watching warning and +15m extend", () => {
    let st = { remainingSec: 35, warningThresholdSec: 30, extendBySec: 900, active: true };
    expect(getSleepTimerPhase(st)).toBe("armed");
    st = tickSleepTimer(st, 10);
    expect(getSleepTimerPhase(st)).toBe("warn_still_watching");
    st = extendSleepTimer(st);
    expect(st.remainingSec).toBe(925);
    expect(getSleepTimerPhase(st)).toBe("armed");
    st = tickSleepTimer(st, 1000);
    expect(getSleepTimerPhase(st)).toBe("expired");
  });

  it("evaluates Watch Together drift thresholds, buffering barrier, and host handoff", () => {
    expect(evaluateWatchTogetherSync(1000, 1200, false).kind).toBe("none");
    expect(evaluateWatchTogetherSync(1000, 2000, false)).toEqual({ kind: "tempo_catchup", targetPositionMs: 2000, tempoRatio: 1.05 });
    expect(evaluateWatchTogetherSync(2000, 1000, false)).toEqual({ kind: "tempo_catchup", targetPositionMs: 1000, tempoRatio: 0.95 });
    expect(evaluateWatchTogetherSync(1000, 5000, false).kind).toBe("hard_seek");
    expect(evaluateWatchTogetherSync(1000, 5000, true).kind).toBe("wait_for_peers");
    expect(pickNextWatchPartyHost("host", ["host", "peer-b", "peer-a"])).toBe("peer-a");
  });

  it("caps lyric quotes at 4 lines and reorders radio favorites safely", () => {
    expect(selectLyricQuoteRange(["L1", "L2", "L3", "L4", "L5", "L6"], 1, 5)).toEqual(["L2", "L3", "L4", "L5"]);
    expect(moveFavoriteStation(["a", "b", "c"], 0, 2)).toEqual(["b", "c", "a"]);
    expect(moveFavoriteStation(["a", "b", "c"], -1, 2)).toEqual(["a", "b", "c"]);
  });
});

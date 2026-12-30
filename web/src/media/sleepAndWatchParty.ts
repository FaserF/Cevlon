// SPDX-License-Identifier: GPL-3.0-only
/** Pure 30-second "Still watching?" sleep-timer warning state machine. */
export type SleepTimerPhase = "idle" | "armed" | "warn_still_watching" | "expired";

export interface SleepTimerPromptState {
  remainingSec: number;
  warningThresholdSec: number;
  extendBySec: number;
  active: boolean;
}

export function getSleepTimerPhase(state: SleepTimerPromptState): SleepTimerPhase {
  if (!state.active) return "idle";
  if (state.remainingSec <= 0) return "expired";
  if (state.remainingSec <= state.warningThresholdSec) return "warn_still_watching";
  return "armed";
}

export function tickSleepTimer(state: SleepTimerPromptState, elapsedSec = 1): SleepTimerPromptState {
  if (!state.active) return state;
  return { ...state, remainingSec: Math.max(0, state.remainingSec - Math.max(0, elapsedSec)) };
}

export function extendSleepTimer(state: SleepTimerPromptState): SleepTimerPromptState {
  return { ...state, remainingSec: Math.max(0, state.remainingSec) + state.extendBySec, active: true };
}

/** Pure Watch Together v2 client sync policy. */
export type SyncCorrectionKind = "none" | "tempo_catchup" | "hard_seek" | "wait_for_peers";

export function evaluateWatchTogetherSync(
  localPositionMs: number,
  hostPositionMs: number,
  anyPeerBuffering: boolean,
): { kind: SyncCorrectionKind; targetPositionMs: number; tempoRatio: number } {
  if (anyPeerBuffering) return { kind: "wait_for_peers", targetPositionMs: hostPositionMs, tempoRatio: 0 };
  const drift = hostPositionMs - localPositionMs;
  if (Math.abs(drift) <= 400) return { kind: "none", targetPositionMs: localPositionMs, tempoRatio: 1.0 };
  if (Math.abs(drift) > 2500) return { kind: "hard_seek", targetPositionMs: hostPositionMs, tempoRatio: 1.0 };
  return { kind: "tempo_catchup", targetPositionMs: hostPositionMs, tempoRatio: drift > 0 ? 1.05 : 0.95 };
}

export function pickNextWatchPartyHost(currentHostId: string, peers: ReadonlyArray<string>): string | null {
  const candidates = peers.filter((id) => id.trim() !== "" && id !== currentHostId).sort();
  return candidates[0] ?? null;
}

/** Multi-line lyric quote picker capped at 4 lines. */
export function selectLyricQuoteRange(lines: ReadonlyArray<string>, startIdx: number, endIdx: number): string[] {
  if (lines.length === 0) return [];
  const s = Math.max(0, Math.min(lines.length - 1, startIdx));
  const e = Math.max(s, Math.min(lines.length - 1, s + 3, endIdx));
  return lines.slice(s, e + 1).map((l) => l.trim()).filter(Boolean);
}

/** Reorders a favorite radio station safely without mutating the source array. */
export function moveFavoriteStation<T>(favorites: ReadonlyArray<T>, fromIdx: number, toIdx: number): T[] {
  if (fromIdx < 0 || toIdx < 0 || fromIdx >= favorites.length || toIdx >= favorites.length || fromIdx === toIdx) {
    return [...favorites];
  }
  const next = [...favorites];
  const [item] = next.splice(fromIdx, 1);
  next.splice(toIdx, 0, item);
  return next;
}

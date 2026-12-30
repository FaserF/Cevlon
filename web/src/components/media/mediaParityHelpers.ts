// SPDX-License-Identifier: GPL-3.0-only
import type { KaraokeLine } from "./KaraokeLyricsView";

/** Smooth crossfade metadata hold: keeps outgoing track metadata/lyrics until 50% crossfade. */
export function shouldHoldOutgoingMetadata(crossfadeActive: boolean, progress01: number): boolean {
  return crossfadeActive && progress01 < 0.5;
}

/** Detects a track's "best part" (chorus) timestamp from repeated synced lyrics lines. */
export function detectBestPartSec(lines: ReadonlyArray<KaraokeLine>): number | null {
  if (lines.length < 4) return null;
  const counts = new Map<string, number[]>();
  for (const line of lines) {
    const norm = line.original.trim().toLowerCase().replace(/[^a-z0-9 ]/g, "");
    if (norm.length < 12) continue;
    const arr = counts.get(norm) ?? [];
    arr.push(line.start_ms);
    counts.set(norm, arr);
  }
  let best: number[] | null = null;
  for (const arr of counts.values()) {
    if (arr.length >= 2 && (!best || arr.length > best.length)) best = arr;
  }
  return best ? best[0] / 1000 : null;
}

/** Cycles desktop/web video zoom levels cleanly. */
export function nextVideoZoom(current: number): number {
  if (current < 1.24) return 1.25;
  if (current < 1.49) return 1.5;
  if (current < 1.99) return 2;
  return 1;
}

/** Pure queue transformations anchored at activeIndex (history + current stay intact). */
export function transformUpcomingQueue<T extends { id: string; title: string }>(
  queue: ReadonlyArray<T>,
  activeIndex: number,
  op: "dedupe" | "sort" | "reverse" | "shuffle",
): T[] {
  if (op === "dedupe") {
    const activeId = queue[activeIndex]?.id;
    const seen = new Set<string>();
    return queue.filter((t, i) => {
      if (i === activeIndex) {
        seen.add(t.id);
        return true;
      }
      if (activeId && t.id === activeId) return false;
      if (seen.has(t.id)) return false;
      seen.add(t.id);
      return true;
    });
  }
  const split = Math.max(0, Math.min(queue.length, activeIndex + 1));
  const head = queue.slice(0, split);
  const rest = [...queue.slice(split)];
  if (op === "sort") rest.sort((a, b) => a.title.localeCompare(b.title));
  else if (op === "reverse") rest.reverse();
  else {
    for (let i = rest.length - 1; i > 0; i -= 1) {
      const j = Math.floor(Math.random() * (i + 1));
      [rest[i], rest[j]] = [rest[j], rest[i]];
    }
  }
  return [...head, ...rest];
}

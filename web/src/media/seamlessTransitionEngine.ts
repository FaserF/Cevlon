// SPDX-License-Identifier: GPL-3.0-only
/**
 * Shared Netflix-grade smart preloading & seamless Up-Next transition engine
 * for Cinema (Movies/Series), YouTube/Video, and Music playback on Web.
 */

export interface SkipMarker {
  kind: "recap" | "intro" | "credits" | "outro";
  label: string;
  startSec: number;
  endSec: number;
}

export interface UpNextComputedState {
  shouldPreload: boolean;
  shouldShowUpNext: boolean;
  remainingSec: number;
  countdownSec: number;
  countdownProgress: number; // 0 -> 1
  activeSkip: SkipMarker | null;
}

export interface UpNextOptions {
  currentSec: number;
  durationSec: number;
  creditsStartSec?: number | null;
  preloadThresholdSec?: number;
  countdownWindowSec?: number;
  hasNext: boolean;
  dismissed?: boolean;
  markers?: SkipMarker[];
}

export function computeUpNextState(opts: UpNextOptions): UpNextComputedState {
  const {
    currentSec,
    durationSec,
    creditsStartSec = null,
    preloadThresholdSec = 45,
    countdownWindowSec = 10,
    hasNext,
    dismissed = false,
    markers = [],
  } = opts;

  const safeDuration = Number.isFinite(durationSec) && durationSec > 0 ? durationSec : 0;
  const safeCurrent = Math.max(0, Number.isFinite(currentSec) ? currentSec : 0);
  const remainingSec = safeDuration > 0 ? Math.max(0, safeDuration - safeCurrent) : 0;

  let activeSkip: SkipMarker | null = null;
  for (const m of markers) {
    if (safeCurrent >= m.startSec && safeCurrent < m.endSec - 0.5) {
      activeSkip = m;
      break;
    }
  }

  const inCredits =
    typeof creditsStartSec === "number" && creditsStartSec > 0 && safeCurrent >= creditsStartSec;
  const shouldPreload =
    hasNext && safeDuration > 0 && (inCredits || remainingSec <= preloadThresholdSec);
  const shouldShowUpNext =
    hasNext && !dismissed && safeDuration > 0 && (inCredits || remainingSec <= countdownWindowSec + 2);

  let countdownSec = countdownWindowSec;
  let countdownProgress = 0;
  if (shouldShowUpNext) {
    const startEdge = inCredits && typeof creditsStartSec === "number"
      ? creditsStartSec
      : Math.max(0, safeDuration - countdownWindowSec - 2);
    const elapsed = Math.max(0, safeCurrent - startEdge);
    countdownSec = Math.max(0, Math.ceil(countdownWindowSec - elapsed));
    countdownProgress = Math.max(0, Math.min(1, elapsed / Math.max(1, countdownWindowSec)));
  }

  return {
    shouldPreload,
    shouldShowUpNext,
    remainingSec,
    countdownSec,
    countdownProgress,
    activeSkip,
  };
}

export interface PrefetchedEntry {
  id: string;
  streamUrl?: string;
  artworkUrl?: string;
  metadata?: unknown;
  warmedAt: number;
}

/** Lightweight lookahead cache for next episode, video, or music track assets. */
export class SmartPreloadManager {
  private entries = new Map<string, PrefetchedEntry>();
  private images = new Set<string>();
  private maxEntries = 12;

  has(id: string): boolean {
    return this.entries.has(id);
  }

  get(id: string): PrefetchedEntry | undefined {
    return this.entries.get(id);
  }

  prefetchImage(url?: string | null): void {
    if (!url || typeof Image === "undefined" || this.images.has(url)) return;
    if (url.startsWith("demo://")) return;
    this.images.add(url);
    const img = new Image();
    img.decoding = "async";
    img.src = url;
  }

  record(entry: PrefetchedEntry): void {
    if (this.entries.size >= this.maxEntries && !this.entries.has(entry.id)) {
      const oldestKey = this.entries.keys().next().value;
      if (oldestKey) this.entries.delete(oldestKey);
    }
    this.entries.set(entry.id, entry);
    this.prefetchImage(entry.artworkUrl);
  }

  warmStandbyVideo(el: HTMLVideoElement | null, url?: string | null): void {
    if (!el || !url || url.startsWith("demo://")) return;
    if (el.getAttribute("data-preloaded-src") === url) return;
    el.setAttribute("data-preloaded-src", url);
    el.preload = "auto";
    el.muted = true;
    el.src = url;
    try {
      el.load();
    } catch {
      // ignore autoplay/media load restrictions
    }
  }

  warmStandbyAudio(el: HTMLAudioElement | null, url?: string | null): void {
    if (!el || !url || url.startsWith("demo://")) return;
    if (el.getAttribute("data-preloaded-src") === url) return;
    el.setAttribute("data-preloaded-src", url);
    el.preload = "auto";
    el.src = url;
    try {
      el.load();
    } catch {
      // ignore autoplay/media load restrictions
    }
  }

  clear(): void {
    this.entries.clear();
    this.images.clear();
  }
}

export const sharedPreloadManager = new SmartPreloadManager();

// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useRef } from "react";
import { isSyntheticDemoStream } from "../lib/demoRuntimeHandler";
import { proxiedStreamUrl, resolveAudioStream } from "./mediaHubApi";
import type { MediaTrack } from "./mediaTypes";
import { sharedPreloadManager } from "./seamlessTransitionEngine";

export interface UseMediaLookaheadOptions {
  currentTrack: MediaTrack | null;
  queue: MediaTrack[];
  queueIndex: number;
  isPlaying: boolean;
  positionSec: number;
  durationSec: number;
  getStandbyAudio: () => HTMLAudioElement | null;
  onDemoTick: (nextSec: number) => void;
  onDemoEnded: () => void;
}

/**
 * Lookahead preloader for Music Hub: warms next track stream, artwork, and
 * standby <audio> deck for zero-gap transitions, plus synthetic demo:// ticker.
 */
export function useMediaLookahead({
  currentTrack,
  queue,
  queueIndex,
  isPlaying,
  positionSec,
  durationSec,
  getStandbyAudio,
  onDemoTick,
  onDemoEnded,
}: UseMediaLookaheadOptions): void {
  const warmedIdRef = useRef<string | null>(null);
  const nextTrack = queueIndex + 1 < queue.length ? queue[queueIndex + 1] : null;
  const remainingSec = durationSec > 0 ? Math.max(0, durationSec - positionSec) : 0;
  const shouldWarm = Boolean(nextTrack) && (remainingSec <= 25 || positionSec < 2);

  useEffect(() => {
    if (!shouldWarm || !nextTrack) return;
    if (warmedIdRef.current === nextTrack.id) return;
    warmedIdRef.current = nextTrack.id;
    let cancelled = false;

    sharedPreloadManager.prefetchImage(nextTrack.artwork);
    const warm = async () => {
      try {
        let url = nextTrack.stream_url ? proxiedStreamUrl(nextTrack.stream_url) : "";
        if (!url && nextTrack.type !== "radio") {
          const res = await resolveAudioStream(nextTrack);
          url = res.source?.result?.url ? proxiedStreamUrl(res.source.result.url) : "";
        }
        if (cancelled) return;
        sharedPreloadManager.record({
          id: nextTrack.id,
          streamUrl: url || undefined,
          artworkUrl: nextTrack.artwork,
          warmedAt: Date.now(),
        });
        if (url) sharedPreloadManager.warmStandbyAudio(getStandbyAudio(), url);
      } catch {
        // non-fatal prefetch miss
      }
    };
    void warm();
    return () => {
      cancelled = true;
    };
  }, [shouldWarm, nextTrack, getStandbyAudio]);

  // Synthetic playback ticker for static demo:// music tracks
  useEffect(() => {
    if (!currentTrack || !isSyntheticDemoStream(currentTrack.stream_url) || !isPlaying) return;
    const dur = durationSec > 0 ? durationSec : (currentTrack.duration_s ?? 45);
    const id = window.setInterval(() => {
      const next = positionSec + 0.5;
      if (next >= dur) onDemoEnded();
      else onDemoTick(next);
    }, 500);
    return () => window.clearInterval(id);
  }, [currentTrack, isPlaying, positionSec, durationSec, onDemoTick, onDemoEnded]);
}

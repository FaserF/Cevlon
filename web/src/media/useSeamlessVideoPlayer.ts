// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useMemo, useRef, useState } from "react";
import { isSyntheticDemoStream } from "../lib/demoRuntimeHandler";
import {
  computeUpNextState,
  sharedPreloadManager,
  type SkipMarker,
  type UpNextComputedState,
} from "./seamlessTransitionEngine";

export interface UseSeamlessVideoPlayerOptions {
  itemId: string;
  currentSec: number;
  durationSec: number;
  streamUrl: string;
  creditsStartSec?: number | null;
  markers?: SkipMarker[];
  nextItemId?: string | null;
  nextStreamUrl?: string | null;
  nextBackdropUrl?: string | null;
  preloadThresholdSec?: number;
  countdownWindowSec?: number;
  onSeek: (sec: number) => void;
  onSetCurrentSec: (sec: number) => void;
  onAutoAdvance?: () => void;
}

export interface SeamlessVideoPlayerHandle {
  standbyVideoRef: React.RefObject<HTMLVideoElement | null>;
  upNext: UpNextComputedState;
  showTitleCard: boolean;
  isDemoStream: boolean;
  demoPlaying: boolean;
  setDemoPlaying: React.Dispatch<React.SetStateAction<boolean>>;
  dismissUpNext: () => void;
  handleSkip: () => void;
  videoShrinkStyle: React.CSSProperties;
}

export function useSeamlessVideoPlayer(opts: UseSeamlessVideoPlayerOptions): SeamlessVideoPlayerHandle {
  const {
    itemId,
    currentSec,
    durationSec,
    streamUrl,
    creditsStartSec = null,
    markers = [],
    nextItemId = null,
    nextStreamUrl = null,
    nextBackdropUrl = null,
    preloadThresholdSec = 45,
    countdownWindowSec = 10,
    onSeek,
    onSetCurrentSec,
    onAutoAdvance,
  } = opts;

  const standbyVideoRef = useRef<HTMLVideoElement | null>(null);
  const autoAdvancedForRef = useRef<string | null>(null);
  const [dismissedForId, setDismissedForId] = useState<string | null>(null);
  const [showTitleCard, setShowTitleCard] = useState(true);
  const isDemoStream = isSyntheticDemoStream(streamUrl);
  const [demoPlaying, setDemoPlaying] = useState(isDemoStream);

  useEffect(() => {
    setDismissedForId(null);
    setShowTitleCard(true);
    setDemoPlaying(isDemoStream);
    autoAdvancedForRef.current = null;
    const t = window.setTimeout(() => setShowTitleCard(false), 3500);
    return () => window.clearTimeout(t);
  }, [itemId, isDemoStream]);

  // Synthetic playback ticker for static demo:// URIs so Up-Next & Skip Intro work live in GitHub Pages
  useEffect(() => {
    if (!isDemoStream || !demoPlaying || durationSec <= 0) return;
    const id = window.setInterval(() => {
      onSetCurrentSec(Math.min(durationSec, currentSec + 0.25));
    }, 250);
    return () => window.clearInterval(id);
  }, [isDemoStream, demoPlaying, durationSec, currentSec, onSetCurrentSec]);

  const upNext = useMemo(
    () =>
      computeUpNextState({
        currentSec,
        durationSec,
        creditsStartSec,
        preloadThresholdSec,
        countdownWindowSec,
        hasNext: Boolean(nextItemId),
        dismissed: dismissedForId === itemId,
        markers,
      }),
    [currentSec, durationSec, creditsStartSec, preloadThresholdSec, countdownWindowSec, nextItemId, dismissedForId, itemId, markers],
  );

  // Smart lookahead pre-buffering of next episode / video
  useEffect(() => {
    if (!upNext.shouldPreload || !nextItemId) return;
    sharedPreloadManager.record({
      id: nextItemId,
      streamUrl: nextStreamUrl ?? undefined,
      artworkUrl: nextBackdropUrl ?? undefined,
      warmedAt: Date.now(),
    });
    if (nextStreamUrl) {
      sharedPreloadManager.warmStandbyVideo(standbyVideoRef.current, nextStreamUrl);
    }
  }, [upNext.shouldPreload, nextItemId, nextStreamUrl, nextBackdropUrl]);

  // Trigger seamless auto-advance at countdown 0
  useEffect(() => {
    if (!upNext.shouldShowUpNext || upNext.countdownSec > 0 || !onAutoAdvance) return;
    if (autoAdvancedForRef.current === itemId) return;
    autoAdvancedForRef.current = itemId;
    onAutoAdvance();
  }, [upNext.shouldShowUpNext, upNext.countdownSec, onAutoAdvance, itemId]);

  const videoShrinkStyle: React.CSSProperties = upNext.shouldShowUpNext
    ? {
        position: "absolute",
        top: "1rem",
        left: "1rem",
        width: "min(34%, 260px)",
        zIndex: 30,
        borderRadius: "0.75rem",
        overflow: "hidden",
        boxShadow: "0 16px 40px rgba(0,0,0,0.65)",
        border: "1px solid rgba(255,255,255,0.22)",
        transition: "all 480ms cubic-bezier(0.22, 1, 0.36, 1)",
      }
    : {
        transition: "all 420ms cubic-bezier(0.22, 1, 0.36, 1)",
      };

  return {
    standbyVideoRef,
    upNext,
    showTitleCard,
    isDemoStream,
    demoPlaying,
    setDemoPlaying,
    dismissUpNext: () => setDismissedForId(itemId),
    handleSkip: () => {
      if (upNext.activeSkip) onSeek(upNext.activeSkip.endSec);
    },
    videoShrinkStyle,
  };
}

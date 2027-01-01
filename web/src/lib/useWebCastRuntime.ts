// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useMemo } from "react";
import { useCastOnlyAmbientReturn, useCastOnlyPrefs, useWebIdleAutoCast } from "./castOnlyPrefs";
import type { ResolvedSurfaceMode } from "./uiMode";
import { usePresentationReceiver, useWebMediaSessionSync } from "./webCastApis";
import type { AppRouteId, MediaSuiteTab } from "./routeResolver";

interface UseWebCastRuntimeOptions {
  uiModeResolved: ResolvedSurfaceMode;
  setUiMode: (m: "cast-only" | "tv" | "desktop") => void;
  setRoute: (r: AppRouteId) => void;
  setMediaTab: (t: MediaSuiteTab) => void;
  currentTrack: { title: string; artist?: string; artwork?: string | null } | null;
  isPlaying: boolean;
  hasActiveHandoff: boolean;
  togglePlay: () => void;
  prevTrack: () => void;
  nextTrack: () => void;
}

/**
 * Coordinates Web Cast-Only Ambient takeover, idle auto-cast, W3C Presentation API
 * receiver routing into native Web Virtual Apps, and Media Session sync.
 */
export function useWebCastRuntime(opts: UseWebCastRuntimeOptions) {
  const {
    uiModeResolved,
    setUiMode,
    setRoute,
    setMediaTab,
    currentTrack,
    isPlaying,
    hasActiveHandoff,
    togglePlay,
    prevTrack,
    nextTrack,
  } = opts;
  const { prefs } = useCastOnlyPrefs();
  const enterCastOnly = useCallback(() => setUiMode("cast-only"), [setUiMode]);

  useWebIdleAutoCast({
    idleMinutes: prefs.idleAutoCastMinutes,
    active: uiModeResolved === "desktop",
    isMediaPlaying: isPlaying,
    onEnterCastOnly: enterCastOnly,
  });

  const showAmbientInCastOnly = useCastOnlyAmbientReturn({
    inCastOnly: uiModeResolved === "cast-only",
    hasActiveSession: Boolean(hasActiveHandoff || currentTrack),
    isPlaying,
    isPaused: Boolean(currentTrack && !isPlaying),
    returnOnStopSec: prefs.returnOnStopSec,
    returnOnPauseSec: prefs.returnOnPauseSec,
  });

  const sessionTrack = useMemo(
    () =>
      currentTrack
        ? {
            title: currentTrack.title,
            artist: currentTrack.artist,
            artworkUrl: currentTrack.artwork ?? null,
            isPlaying,
          }
        : null,
    [currentTrack, isPlaying],
  );

  const handlers = useMemo(
    () => ({
      onPlay: () => { if (!isPlaying) togglePlay(); },
      onPause: () => { if (isPlaying) togglePlay(); },
      onPrevious: prevTrack,
      onNext: nextTrack,
    }),
    [isPlaying, togglePlay, prevTrack, nextTrack],
  );

  useWebMediaSessionSync(prefs.enableWebMediaSession, sessionTrack, handlers);

  const handlePresentation = useCallback((payload: { videoId?: string; url?: string; route?: string }) => {
    if (payload.videoId) {
      try {
        const nextUrl = new URL(window.location.href);
        nextUrl.searchParams.set("route", "media");
        nextUrl.searchParams.set("tab", "video");
        nextUrl.searchParams.set("videoId", payload.videoId);
        window.history.replaceState(window.history.state, "", nextUrl.toString());
      } catch {
        // Ignore history errors in restricted contexts.
      }
      setMediaTab("video");
      setRoute("media");
    } else if (payload.url && /^https?:\/\//i.test(payload.url)) {
      window.open(payload.url, "_blank", "noopener,noreferrer");
    } else if (payload.route) {
      setRoute(payload.route as AppRouteId);
    }
  }, [setMediaTab, setRoute]);

  usePresentationReceiver(prefs.enablePresentationReceiver, handlePresentation);

  return { prefs, showAmbientInCastOnly };
}

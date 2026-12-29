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
  const { prefs } = useCastOnlyPrefs();
  const enterCastOnly = useCallback(() => opts.setUiMode("cast-only"), [opts]);

  useWebIdleAutoCast({
    idleMinutes: prefs.idleAutoCastMinutes,
    active: opts.uiModeResolved === "desktop",
    isMediaPlaying: opts.isPlaying,
    onEnterCastOnly: enterCastOnly,
  });

  const showAmbientInCastOnly = useCastOnlyAmbientReturn({
    inCastOnly: opts.uiModeResolved === "cast-only",
    hasActiveSession: Boolean(opts.hasActiveHandoff || opts.currentTrack),
    isPlaying: opts.isPlaying,
    isPaused: Boolean(opts.currentTrack && !opts.isPlaying),
    returnOnStopSec: prefs.returnOnStopSec,
    returnOnPauseSec: prefs.returnOnPauseSec,
  });

  const sessionTrack = useMemo(
    () =>
      opts.currentTrack
        ? {
            title: opts.currentTrack.title,
            artist: opts.currentTrack.artist,
            artworkUrl: opts.currentTrack.artwork ?? null,
            isPlaying: opts.isPlaying,
          }
        : null,
    [opts.currentTrack, opts.isPlaying],
  );

  const handlers = useMemo(
    () => ({
      onPlay: () => { if (!opts.isPlaying) opts.togglePlay(); },
      onPause: () => { if (opts.isPlaying) opts.togglePlay(); },
      onPrevious: opts.prevTrack,
      onNext: opts.nextTrack,
    }),
    [opts],
  );

  useWebMediaSessionSync(prefs.enableWebMediaSession, sessionTrack, handlers);

  usePresentationReceiver(
    prefs.enablePresentationReceiver,
    useCallback((payload) => {
      if (payload.videoId) {
        opts.setMediaTab("video");
        opts.setRoute("media");
      } else if (payload.route) {
        opts.setRoute(payload.route as AppRouteId);
      }
    }, [opts]),
  );

  return { prefs, showAmbientInCastOnly };
}

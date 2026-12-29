// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useRef, useState } from "react";
import { VolumeX } from "lucide-react";
import { apiFetch } from "../../lib/api";
import {
  buildFullscreenContinueUrl,
  getSharedTvInlinePreviewCoordinator,
  type TvPreviewDwellMode,
  type TvPreviewSurface,
} from "../../lib/uiCoreContracts";
import { useAdaptiveMediaAttach } from "./useVideoPlayerMedia";

export interface TvInlinePreviewResolved {
  preview_stream_url?: string;
  stream_url?: string;
  hls_url?: string;
  preview_kind?: string;
  storyboard_frames?: string[];
  storyboard?: { frames?: string[] } | null;
  is_trailer?: boolean;
  start_position_ms?: number;
  fullscreen_deep_link?: string;
  duration_ms?: number;
}

export interface TvInlinePreviewCardProps {
  id: string;
  sourcePlugin: string;
  deepLink: string;
  isTv?: boolean;
  enabled?: boolean;
  dwellMode?: TvPreviewDwellMode;
  surface?: TvPreviewSurface;
  maxHeight?: number;
  mediaKind?: string;
  trailerUrl?: string;
  resumePositionMs?: number;
  posterUrl?: string;
  onActivate: (continueUrl: string, capturedPositionMs: number, isTrailer: boolean) => void;
  children: React.ReactNode;
}

/**
 * TV-only muted inline preview wrapper. Strictly NO-OP when `!isTv`
 * (zero network requests, zero timers, zero `<video>` nodes).
 */
export function TvInlinePreviewCard({
  id,
  sourcePlugin,
  deepLink,
  isTv = false,
  enabled = true,
  dwellMode = "normal",
  surface = "cover",
  maxHeight = 720,
  mediaKind = "video",
  trailerUrl = "",
  resumePositionMs = 0,
  posterUrl,
  onActivate,
  children,
}: TvInlinePreviewCardProps) {
  const [active, setActive] = useState(false);
  const [resolved, setResolved] = useState<TvInlinePreviewResolved | null>(null);
  const [progressPct, setProgressPct] = useState(0);
  const [frameIdx, setFrameIdx] = useState(0);
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const posRef = useRef(0);
  const abortRef = useRef<AbortController | null>(null);
  const resolveTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

  useEffect(() => {
    if (!isTv || !enabled) {
      setActive(false);
      setResolved(null);
      return;
    }
    const coord = getSharedTvInlinePreviewCoordinator();
    coord.configure({ isTv: true, enabled, dwellMode });
    coord.attachAutoReleaseListeners();
    return () => {
      if (resolveTimerRef.current !== null) {
        clearTimeout(resolveTimerRef.current);
        resolveTimerRef.current = null;
      }
      abortRef.current?.abort();
      coord.cancelFocus(id);
    };
  }, [isTv, enabled, dwellMode, id]);

  const streamUrl = resolved?.preview_stream_url || resolved?.stream_url || resolved?.hls_url || "";
  const isHlsStream = streamUrl.includes(".m3u8") || streamUrl.includes("/api/v1/media/preview/stream/");
  const isTrailer =
    typeof resolved?.is_trailer === "boolean"
      ? resolved.is_trailer
      : resolved?.preview_kind === "trailer"
        ? true
        : Boolean(trailerUrl);
  const storyboard = Array.isArray(resolved?.storyboard_frames)
    ? resolved.storyboard_frames
    : Array.isArray(resolved?.storyboard?.frames)
      ? resolved.storyboard.frames
      : [];
  const startPositionMs = Number(resolved?.start_position_ms ?? 0);
  const fullscreenDeepLink = resolved?.fullscreen_deep_link || deepLink;

  useAdaptiveMediaAttach(videoRef, {
    url: isTv && active ? streamUrl : "",
    kind: !isTv || !active || !streamUrl ? "none" : isHlsStream ? "hls" : "progressive",
  });

  useEffect(() => {
    if (!active || !storyboard.length || streamUrl) return;
    const timer = window.setInterval(() => {
      setFrameIdx((prev) => (prev + 1) % storyboard.length);
    }, 1200);
    return () => window.clearInterval(timer);
  }, [active, storyboard.length, streamUrl]);

  if (!isTv) {
    return <>{children}</>;
  }

  const startResolve = async () => {
    abortRef.current?.abort();
    const ctrl = new AbortController();
    abortRef.current = ctrl;
    try {
      const qs = new URLSearchParams({
        item_id: id,
        source_plugin: sourcePlugin,
        media_kind: mediaKind,
        max_height: String(maxHeight),
        resume_position_ms: String(Math.max(0, Math.floor(resumePositionMs))),
        ...(trailerUrl ? { trailer_url: trailerUrl } : {}),
      });
      const resp = await apiFetch(`/api/v1/media/preview/resolve?${qs.toString()}`, { signal: ctrl.signal });
      if (!resp.ok) return;
      const data = (await resp.json()) as TvInlinePreviewResolved;
      const resolvedStartMs = Number(data.start_position_ms ?? 0);
      const resolvedTrailer =
        typeof data.is_trailer === "boolean"
          ? data.is_trailer
          : data.preview_kind === "trailer"
            ? true
            : Boolean(trailerUrl);
      if (!resolvedTrailer && Number.isFinite(resolvedStartMs) && resolvedStartMs > 0) {
        posRef.current = Math.max(posRef.current, Math.floor(resolvedStartMs));
        getSharedTvInlinePreviewCoordinator().reportPositionMs(posRef.current);
      }
      setResolved(data);
      setActive(true);
    } catch {
      // Aborted or offline
    }
  };

  const handleFocusOrEnter = () => {
    if (!enabled) return;
    const coord = getSharedTvInlinePreviewCoordinator();
    coord.configure({
      isTv: true,
      enabled,
      dwellMode,
    });
    const scheduled = coord.requestPreview({
      id,
      surface,
      deepLink,
      isTrailer: Boolean(trailerUrl),
      startPositionMs: resumePositionMs,
    });
    if (scheduled) {
      if (resolveTimerRef.current !== null) clearTimeout(resolveTimerRef.current);
      const pollDelay = surface === "hero"
        ? (dwellMode === "fast" ? 450 : dwellMode === "relaxed" ? 1000 : 650)
        : (dwellMode === "fast" ? 650 : dwellMode === "relaxed" ? 1300 : 900);
      resolveTimerRef.current = setTimeout(() => {
        resolveTimerRef.current = null;
        if (coord.getState().activeId === id) {
          void startResolve();
        }
      }, pollDelay + 10);
    }
  };

  const handleBlurOrLeave = () => {
    if (resolveTimerRef.current !== null) {
      clearTimeout(resolveTimerRef.current);
      resolveTimerRef.current = null;
    }
    abortRef.current?.abort();
    getSharedTvInlinePreviewCoordinator().cancelFocus(id);
    setActive(false);
    setProgressPct(0);
    posRef.current = 0;
  };

  const handleActivate = () => {
    const coord = getSharedTvInlinePreviewCoordinator();
    const elPosMs = videoRef.current ? Math.floor(videoRef.current.currentTime * 1000) : posRef.current;
    const baseMs = Number.isFinite(startPositionMs) && startPositionMs > 0 ? Math.floor(startPositionMs) : 0;
    const capturedMs = isTrailer ? 0 : Math.max(elPosMs, coord.captureHandoffPositionMs(), baseMs);
    coord.stop();
    setActive(false);
    const continueUrl = buildFullscreenContinueUrl(fullscreenDeepLink, capturedMs, isTrailer);
    onActivate(continueUrl, capturedMs, isTrailer);
  };

  const currentFrame = storyboard[frameIdx] || posterUrl;

  return (
    <div
      data-tv-preview-id={id}
      data-tv-preview-active={active ? "true" : "false"}
      tabIndex={0}
      onFocus={handleFocusOrEnter}
      onMouseEnter={handleFocusOrEnter}
      onBlur={handleBlurOrLeave}
      onMouseLeave={handleBlurOrLeave}
      onClick={handleActivate}
      onKeyDown={(e) => {
        if (e.key === "Enter" || e.key === " ") {
          e.preventDefault();
          handleActivate();
        }
      }}
      className={`relative outline-none transition-transform duration-300 ease-out focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] ${
        active ? "z-20 scale-105" : "scale-100"
      }`}
    >
      {children}
      {active && (
        <div className="pointer-events-none absolute inset-0 overflow-hidden rounded-xl bg-black">
          {streamUrl ? (
            <video
              ref={videoRef}
              poster={posterUrl}
              muted
              autoPlay
              loop
              playsInline
              onTimeUpdate={(e) => {
                const el = e.currentTarget;
                const ms = Math.floor(el.currentTime * 1000);
                posRef.current = ms;
                getSharedTvInlinePreviewCoordinator().reportPositionMs(ms);
                if (Number.isFinite(el.duration) && el.duration > 0) {
                  setProgressPct(Math.min(100, (el.currentTime / el.duration) * 100));
                }
              }}
              className="h-full w-full object-cover"
            />
          ) : currentFrame ? (
            <img src={currentFrame} alt="" className="h-full w-full object-cover" />
          ) : null}
          <span
            aria-label="Muted preview"
            className="absolute right-2 top-2 inline-flex items-center gap-1 rounded-full bg-black/70 px-1.5 py-0.5 text-[10px] font-medium text-white"
          >
            <VolumeX className="h-3 w-3" aria-hidden="true" />
          </span>
          <div className="absolute inset-x-0 bottom-0 h-0.5 bg-white/25">
            <div className="h-full bg-[var(--faserf-accent)] transition-[width] duration-150" style={{ width: `${progressPct}%` }} />
          </div>
        </div>
      )}
    </div>
  );
}

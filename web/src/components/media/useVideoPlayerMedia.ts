// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useRef, type RefObject } from "react";

export interface RuntimeHls {
  loadSource(url: string): void;
  attachMedia(el: HTMLMediaElement): void;
  destroy(): void;
}

export interface RuntimeHlsCtor {
  isSupported(): boolean;
  new (): RuntimeHls;
}

export interface RuntimeDash {
  initialize(el: HTMLMediaElement, url: string, autoPlay: boolean): void;
  reset(): void;
}

export type AdaptiveSourceKind = "dash" | "hls" | "progressive" | "none";

export interface AdaptiveMediaSource {
  url: string;
  kind: AdaptiveSourceKind;
}

export function useAdaptiveMediaAttach(
  videoRef: RefObject<HTMLVideoElement | null>,
  source: AdaptiveMediaSource,
): void {
  useEffect(() => {
    const el = videoRef.current;
    if (!el || !source.url) return;
    const win = window as unknown as {
      Hls?: RuntimeHlsCtor;
      dashjs?: { MediaPlayer(): { create(): RuntimeDash } };
    };
    if (source.kind === "dash" && win.dashjs?.MediaPlayer) {
      const dash = win.dashjs.MediaPlayer().create();
      dash.initialize(el, source.url, false);
      return () => dash.reset();
    }
    if (
      source.kind === "hls" &&
      !el.canPlayType("application/vnd.apple.mpegurl") &&
      win.Hls?.isSupported()
    ) {
      const hls = new win.Hls();
      hls.loadSource(source.url);
      hls.attachMedia(el);
      return () => hls.destroy();
    }
    el.src = source.url;
    return undefined;
  }, [videoRef, source.kind, source.url]);
}

export function useVideoPlayerShortcuts(
  videoRef: RefObject<HTMLVideoElement | null>,
  opts: { onSeek: (sec: number) => void; onCycleCaptions?: () => void },
): void {
  const onSeekRef = useRef(opts.onSeek);
  const onCycleCaptionsRef = useRef(opts.onCycleCaptions);
  onSeekRef.current = opts.onSeek;
  onCycleCaptionsRef.current = opts.onCycleCaptions;

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const tag = (e.target as HTMLElement | null)?.tagName?.toLowerCase();
      if (tag === "input" || tag === "textarea" || tag === "select") return;
      const el = videoRef.current;
      if (!el) return;
      if (e.key === " ") {
        e.preventDefault();
        if (el.paused) void el.play().catch(() => undefined);
        else el.pause();
      } else if (e.key === "f" || e.key === "F") {
        void el.requestFullscreen?.().catch(() => undefined);
      } else if (e.key === "m" || e.key === "M") {
        el.muted = !el.muted;
      } else if (e.key === "ArrowLeft") {
        e.preventDefault();
        onSeekRef.current(el.currentTime - 10);
      } else if (e.key === "ArrowRight") {
        e.preventDefault();
        onSeekRef.current(el.currentTime + 10);
      } else if ((e.key === "c" || e.key === "C") && onCycleCaptionsRef.current) {
        onCycleCaptionsRef.current();
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [videoRef]);
}

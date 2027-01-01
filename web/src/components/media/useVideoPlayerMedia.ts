// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useRef, type RefObject } from "react";

export interface AdaptiveTrackInfo {
  id: string;
  label: string;
  lang?: string;
}

export interface AdaptiveQualityInfo {
  index: number;
  label: string;
  height?: number;
}

export interface RuntimeHls {
  loadSource(url: string): void;
  attachMedia(el: HTMLMediaElement): void;
  destroy(): void;
  on?(event: string, cb: () => void): void;
  audioTracks?: Array<{ id?: number; name?: string; lang?: string }>;
  audioTrack?: number;
  levels?: Array<{ height?: number; bitrate?: number }>;
  currentLevel?: number;
}

export interface RuntimeDash {
  initialize(el: HTMLMediaElement, url: string, autoPlay: boolean): void;
  reset(): void;
  on?(event: string, cb: () => void): void;
  off?(event: string, cb: () => void): void;
  getTracksFor?(type: string): Array<{ index?: number; lang?: string; labels?: Array<{ text?: string }> }>;
  setCurrentTrack?(track: unknown): void;
  getBitrateInfoListFor?(type: string): Array<{ qualityIndex?: number; height?: number; bitrate?: number }>;
  setQualityFor?(type: string, index: number): void;
  updateSettings?(settings: unknown): void;
}

export type AdaptiveSourceKind = "dash" | "hls" | "progressive" | "none";

export interface AdaptiveMediaSource {
  url: string;
  kind: AdaptiveSourceKind;
}

export interface AdaptiveMediaController {
  setAudioTrack: (trackId: string) => void;
  setQualityLevel: (levelIndex: number) => void;
  audioTracks: AdaptiveTrackInfo[];
  qualityLevels: AdaptiveQualityInfo[];
}

export function useAdaptiveMediaAttach(
  videoRef: RefObject<HTMLVideoElement | null>,
  source: AdaptiveMediaSource,
  selectedAudioId?: string,
  selectedQualityIndex?: number,
): void {
  const hlsRef = useRef<RuntimeHls | null>(null);
  const dashRef = useRef<RuntimeDash | null>(null);
  const audioIdRef = useRef<string | undefined>(selectedAudioId);
  const qualityIdxRef = useRef<number | undefined>(selectedQualityIndex);
  audioIdRef.current = selectedAudioId;
  qualityIdxRef.current = selectedQualityIndex;

  const applySelections = () => {
    const audioId = audioIdRef.current;
    const hls = hlsRef.current;
    const dash = dashRef.current;
    if (audioId) {
      if (hls?.audioTracks?.length) {
        const idx = hls.audioTracks.findIndex(
          (t, i) => String(t.id ?? i) === audioId || t.lang === audioId,
        );
        if (idx >= 0) hls.audioTrack = idx;
      }
      if (dash?.getTracksFor && dash.setCurrentTrack) {
        const tracks = dash.getTracksFor("audio") ?? [];
        const found = tracks.find(
          (t, i) => String(t.index ?? i) === audioId || t.lang === audioId,
        );
        if (found) dash.setCurrentTrack(found);
      }
    }
    const qIdx = qualityIdxRef.current;
    if (qIdx != null) {
      if (hls) hls.currentLevel = qIdx;
      if (dash) {
        if (qIdx < 0) {
          dash.updateSettings?.({ streaming: { abr: { autoSwitchBitrate: { video: true } } } });
        } else if (dash.setQualityFor) {
          dash.updateSettings?.({ streaming: { abr: { autoSwitchBitrate: { video: false } } } });
          dash.setQualityFor("video", qIdx);
        }
      }
    }
  };

  useEffect(() => {
    const el = videoRef.current;
    if (!el || !source.url) return;
    let cancelled = false;
    let cleanup: (() => void) | undefined;

    const attach = async () => {
      if (source.kind === "dash") {
        const win = window as unknown as { dashjs?: { MediaPlayer(): { create(): RuntimeDash } } };
        const mod = win.dashjs ? null : await import("dashjs").catch((err) => { console.warn("dashjs load failed:", err); return null; });
        if (cancelled) return;
        const factory = win.dashjs ?? (mod as unknown as { MediaPlayer?: () => { create(): RuntimeDash } } | null);
        if (factory?.MediaPlayer) {
          const dash = factory.MediaPlayer().create();
          const onDashInit = () => {
            if (!cancelled) applySelections();
          };
          dash.on?.("streamInitialized", onDashInit);
          dash.initialize(el, source.url, false);
          dashRef.current = dash;
          applySelections();
          cleanup = () => {
            dash.off?.("streamInitialized", onDashInit);
            dashRef.current = null;
            dash.reset();
          };
          return;
        }
      }
      if (source.kind === "hls" && !el.canPlayType("application/vnd.apple.mpegurl")) {
        const win = window as unknown as { Hls?: { isSupported(): boolean; new (): RuntimeHls } };
        const mod = win.Hls ? null : await import("hls.js").catch((err) => { console.warn("hls.js load failed:", err); return null; });
        if (cancelled) return;
        const HlsCtor = win.Hls ?? (mod?.default as unknown as { isSupported(): boolean; new (): RuntimeHls } | undefined);
        if (HlsCtor?.isSupported()) {
          const hls = new HlsCtor();
          hls.on?.("hlsManifestParsed", () => {
            if (!cancelled) applySelections();
          });
          hls.loadSource(source.url);
          hls.attachMedia(el);
          hlsRef.current = hls;
          applySelections();
          cleanup = () => {
            hlsRef.current = null;
            hls.destroy();
          };
          return;
        }
      }
      el.src = source.url;
      cleanup = () => {
        el.pause();
        el.removeAttribute("src");
        el.load();
      };
    };

    void attach();
    return () => {
      cancelled = true;
      cleanup?.();
    };
  }, [videoRef, source.kind, source.url]);

  useEffect(() => {
    applySelections();
  }, [selectedAudioId, selectedQualityIndex]);
}

export function useVideoPlayerShortcuts(
  videoRef: RefObject<HTMLVideoElement | null>,
  opts: {
    onSeek: (sec: number) => void;
    onCycleCaptions?: () => void;
    onSpeedStep?: (delta: number) => void;
    onToggleFullscreen?: () => void;
  },
): void {
  const optsRef = useRef(opts);
  optsRef.current = opts;

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const tag = (e.target as HTMLElement | null)?.tagName?.toLowerCase();
      if (tag === "input" || tag === "textarea" || tag === "select") return;
      const el = videoRef.current;
      if (!el) return;
      const key = e.key;
      if (key === " " || key === "k" || key === "K") {
        e.preventDefault();
        if (el.paused) void el.play().catch(() => undefined);
        else el.pause();
      } else if (key === "j" || key === "J") {
        e.preventDefault();
        optsRef.current.onSeek(Math.max(0, el.currentTime - 10));
      } else if (key === "l" || key === "L") {
        e.preventDefault();
        optsRef.current.onSeek(el.currentTime + 10);
      } else if (key === "f" || key === "F") {
        if (optsRef.current.onToggleFullscreen) optsRef.current.onToggleFullscreen();
        else void el.requestFullscreen?.().catch(() => undefined);
      } else if (key === "m" || key === "M") {
        el.muted = !el.muted;
      } else if (key === "ArrowLeft") {
        e.preventDefault();
        optsRef.current.onSeek(Math.max(0, el.currentTime - (e.shiftKey ? 30 : 5)));
      } else if (key === "ArrowRight") {
        e.preventDefault();
        optsRef.current.onSeek(el.currentTime + (e.shiftKey ? 30 : 5));
      } else if (key === "ArrowUp") {
        e.preventDefault();
        el.volume = Math.min(1, el.volume + 0.05);
      } else if (key === "ArrowDown") {
        e.preventDefault();
        el.volume = Math.max(0, el.volume - 0.05);
      } else if (key === "<" || key === "[") {
        optsRef.current.onSpeedStep?.(-0.25);
      } else if (key === ">" || key === "]") {
        optsRef.current.onSpeedStep?.(0.25);
      } else if (key === "," && el.paused) {
        optsRef.current.onSeek(Math.max(0, el.currentTime - 1 / 30));
      } else if (key === "." && el.paused) {
        optsRef.current.onSeek(el.currentTime + 1 / 30);
      } else if (/^[0-9]$/.test(key) && Number.isFinite(el.duration) && el.duration > 0) {
        e.preventDefault();
        optsRef.current.onSeek((Number(key) / 10) * el.duration);
      } else if ((key === "c" || key === "C") && optsRef.current.onCycleCaptions) {
        optsRef.current.onCycleCaptions();
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [videoRef]);
}

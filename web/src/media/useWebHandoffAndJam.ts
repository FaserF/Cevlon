// SPDX-License-Identifier: GPL-3.0-only
import { useCallback } from "react";
import type { MediaTrack } from "./mediaTypes";
import { getOrCreateWebDeviceId, type UniversalHandoffPayload } from "../lib/handoffTypes";

export interface WebMediaHandoffTarget {
  currentTrack: MediaTrack | null;
  queue: MediaTrack[];
  queueIndex: number;
  isPlaying: boolean;
  positionSec: number;
  durationSec: number;
  playTrack: (track: MediaTrack, queue?: MediaTrack[], startSec?: number) => Promise<void> | void;
  togglePlayPause: () => void;
  seekTo: (sec: number) => void;
}

export function buildMusicHandoffPayload(
  route: string,
  appDisplayName: string,
  mp: WebMediaHandoffTarget,
): UniversalHandoffPayload {
  if (!mp.currentTrack) {
    return {
      kind: route === "media" ? "music_audio" : "virtual_app",
      title: `${appDisplayName} · ${route}`,
      virtual_app_id: route,
      virtual_app_route: route,
    };
  }
  const t = mp.currentTrack;
  const q = mp.queue.length > 0 ? mp.queue : [t];
  return {
    kind: "music_audio",
    title: t.title,
    subtitle: t.artist,
    item_id: t.id,
    artwork_url: t.artwork,
    stream_url: t.stream_url,
    position_ms: Math.round(Math.max(0, mp.positionSec) * 1000),
    duration_ms: Math.round(Math.max(0, mp.durationSec || t.duration_s || 0) * 1000),
    is_playing: mp.isPlaying,
    start_index: Math.max(0, mp.queueIndex),
    provider: t.provider || "media_hub",
    tracks_meta_json: JSON.stringify(q),
  } as UniversalHandoffPayload;
}

export function parseMusicTracksFromPayload(payload: UniversalHandoffPayload): {
  tracks: MediaTrack[];
  startIndex: number;
  startSec: number;
  shouldPlay: boolean;
} {
  const raw = payload as UniversalHandoffPayload & {
    tracks_meta_json?: string;
    start_index?: number;
    artwork_url?: string;
    stream_url?: string;
    item_id?: string;
    subtitle?: string;
    duration_ms?: number;
    provider?: string;
    is_playing?: boolean;
  };
  let tracks: MediaTrack[] = [];
  if (raw.tracks_meta_json) {
    try {
      const parsed = JSON.parse(raw.tracks_meta_json) as Array<Record<string, unknown>>;
      if (Array.isArray(parsed)) {
        tracks = parsed
          .filter((o) => o && (o.id || o.uri || o.title))
          .map((o, idx) => ({
            id: String(o.id ?? o.uri ?? `handoff-${idx}`),
            title: String(o.title ?? "Track"),
            artist: String(o.artist ?? ""),
            album: String(o.album ?? ""),
            artwork: String(o.artwork ?? o.artwork_url ?? o.artworkUrl ?? ""),
            stream_url: String(o.stream_url ?? o.streamUrl ?? o.uri ?? ""),
            duration_s: Math.round(Number(o.duration_s ?? Number(o.durationMs ?? o.duration_ms ?? 0) / 1000)),
            provider: String(o.source ?? o.provider ?? raw.provider ?? "media_hub"),
          }));
      }
    } catch {
      tracks = [];
    }
  }
  if (tracks.length === 0 && (raw.item_id || raw.stream_url || raw.title)) {
    tracks = [
      {
        id: String(raw.item_id || raw.stream_url || raw.title),
        title: String(raw.title || "Music"),
        artist: String(raw.subtitle || ""),
        artwork: String(raw.artwork_url || ""),
        stream_url: String(raw.stream_url || raw.item_id || ""),
        duration_s: Math.round(Number(raw.duration_ms ?? 0) / 1000),
        provider: String(raw.provider || "media_hub"),
      },
    ];
  }
  const idx = Math.max(0, Math.min(tracks.length - 1, Number(raw.start_index ?? 0) || 0));
  const startSec = Math.max(0, Number(payload.position_ms ?? 0) / 1000);
  const shouldPlay = raw.is_playing !== false;
  return { tracks, startIndex: idx, startSec, shouldPlay };
}

export function useWebHandoffAckPause(mp: Pick<WebMediaHandoffTarget, "isPlaying" | "togglePlayPause">) {
  return useCallback(
    (ack: { source_device?: string; ok: boolean }) => {
      const localId = getOrCreateWebDeviceId();
      if (ack.ok && ack.source_device === localId && mp.isPlaying) {
        mp.togglePlayPause();
      }
    },
    [mp],
  );
}

export function useWebHandoffHandlers(
  route: string,
  appDisplayName: string,
  mp: WebMediaHandoffTarget,
  setRoute: (r: never) => void,
  resolveRoute: (p: UniversalHandoffPayload) => string,
) {
  const exportLocalState = useCallback(
    (): UniversalHandoffPayload => buildMusicHandoffPayload(route, appDisplayName, mp),
    [appDisplayName, mp, route],
  );
  const handleIncomingHandoff = useCallback(
    (payload: UniversalHandoffPayload) => {
      setRoute(resolveRoute(payload) as never);
      if (payload.kind !== "music_audio") return;
      const { tracks, startIndex, startSec, shouldPlay } = parseMusicTracksFromPayload(payload);
      const target = tracks[startIndex];
      if (!target) return;
      void Promise.resolve(mp.playTrack(target, tracks)).then(() => {
        if (startSec > 0.5) mp.seekTo(startSec);
        if (!shouldPlay && mp.isPlaying) mp.togglePlayPause();
      });
    },
    [mp, resolveRoute, setRoute],
  );
  const handleHandoffAck = useWebHandoffAckPause(mp);
  return { exportLocalState, handleIncomingHandoff, handleHandoffAck };
}

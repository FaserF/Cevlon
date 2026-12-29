// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useRef } from "react";
import { APP_IDENTITY } from "../config/appIdentity";
import type { UniversalHandoffPayload } from "../lib/handoffTypes";
import { resolveRouteFromPayload } from "../lib/appShellHelpers";
import type { AppRouteId } from "../lib/routeResolver";
import type { MediaPlayerContextValue } from "./mediaPlayerTypes";
import type { MediaTrack } from "./mediaTypes";

export interface HandoffAckEvent {
  handoff_id?: string;
  source_device?: string;
  target_device?: string;
  ok: boolean;
  message?: string;
}

export interface RemoteJamSyncPayload {
  trackId?: string;
  title?: string;
  artist?: string;
  artworkUrl?: string;
  streamUrl?: string;
  positionSec: number;
  isPlaying: boolean;
  queue?: Array<Record<string, unknown>>;
}

interface RawMetaTrack {
  id?: string;
  title?: string;
  artist?: string;
  album?: string;
  artworkUrl?: string;
  artwork_url?: string;
  streamUrl?: string;
  stream_url?: string;
  durationMs?: number;
  duration_ms?: number;
  source?: string;
}

export function buildWebMusicHandoffPayload(
  mp: Pick<
    MediaPlayerContextValue,
    "currentTrack" | "queue" | "queueIndex" | "isPlaying" | "shuffle" | "repeat" | "positionSec" | "durationSec"
  >,
  route: string,
  posOverrideSec?: number,
): UniversalHandoffPayload {
  const track = mp.currentTrack;
  if (!track) {
    return {
      kind: route === "media" ? "music_audio" : "virtual_app",
      title: `${APP_IDENTITY.displayName} · ${route}`,
      virtual_app_id: route,
      virtual_app_route: route,
    };
  }
  const queue = mp.queue.length > 0 ? mp.queue : [track];
  const startIndex = Math.max(0, queue.findIndex((t) => t.id === track.id));
  const posSec = Math.max(0, posOverrideSec ?? mp.positionSec ?? 0);
  const durSec = Math.max(0, mp.durationSec || track.duration_s || 0);
  const meta = queue.map((t) => ({
    id: t.id,
    title: t.title,
    artist: t.artist,
    album: t.album ?? "",
    artworkUrl: t.artwork ?? "",
    streamUrl: t.stream_url ?? "",
    durationMs: Math.round((t.duration_s ?? 0) * 1000),
    source: t.provider ?? "hub",
  }));
  return {
    kind: "music_audio",
    title: track.title,
    subtitle: track.artist,
    artist: track.artist,
    item_id: track.id,
    stream_url: track.stream_url ?? "",
    artwork_url: track.artwork ?? "",
    position_ms: Math.round(posSec * 1000),
    duration_ms: Math.round(durSec * 1000),
    is_playing: mp.isPlaying,
    track_ids: queue.map((t) => t.id),
    start_index: startIndex,
    shuffle: mp.shuffle,
    repeat_mode: mp.repeat,
    provider: track.provider ?? "hub",
    tracks_meta_json: JSON.stringify(meta),
    virtual_app_id: "music_hub",
    pause_source_on_success: true,
  };
}

export function parseTracksFromHandoff(payload: UniversalHandoffPayload): MediaTrack[] {
  if (payload.tracks_meta_json) {
    try {
      const parsed = JSON.parse(payload.tracks_meta_json) as RawMetaTrack[];
      if (Array.isArray(parsed) && parsed.length > 0) {
        const list = parsed
          .filter((item) => item && typeof item.id === "string" && item.id.trim().length > 0)
          .map(
            (item): MediaTrack => ({
              id: String(item.id),
              title: String(item.title || "Track"),
              artist: String(item.artist || ""),
              album: String(item.album || ""),
              artwork: item.artworkUrl || item.artwork_url || "",
              stream_url: item.streamUrl || item.stream_url || undefined,
              duration_s: Math.round((item.durationMs ?? item.duration_ms ?? 0) / 1000),
              provider: String(item.source || payload.provider || "hub"),
            }),
          );
        if (list.length > 0) return list;
      }
    } catch {
      // Fall back to single track metadata below
    }
  }
  const fallbackId = payload.item_id || payload.stream_url || "";
  if (!fallbackId && !payload.title) return [];
  return [
    {
      id: fallbackId || `handoff-${Date.now()}`,
      title: payload.title || "Music",
      artist: payload.subtitle || payload.artist || "",
      artwork: payload.artwork_url || "",
      stream_url: payload.stream_url || undefined,
      duration_s: Math.round((payload.duration_ms ?? 0) / 1000),
      provider: payload.provider || "hub",
    },
  ];
}

export function resumeWebMusicFromHandoff(
  mp: Pick<MediaPlayerContextValue, "playTrack" | "togglePlayPause" | "isPlaying" | "setImmersiveOpen">,
  payload: UniversalHandoffPayload,
): boolean {
  const queue = parseTracksFromHandoff(payload);
  if (queue.length === 0) return false;
  const idx = Math.max(0, Math.min(queue.length - 1, payload.start_index ?? 0));
  const active = queue[idx];
  const startSec = Math.max(0, (payload.position_ms ?? 0) / 1000);
  void mp.playTrack(active, queue, startSec).then(() => {
    if (payload.is_playing === false && mp.isPlaying) mp.togglePlayPause();
  });
  return true;
}

export function useWebHandoffHandlers(params: {
  mp: MediaPlayerContextValue;
  route: AppRouteId;
  setRoute: (r: AppRouteId) => void;
  goMedia: (tab: "discover" | "cinema" | "video" | "streaming" | "live_offline") => void;
  livePosRef: React.MutableRefObject<number>;
}) {
  const { mp, route, setRoute, goMedia, livePosRef } = params;
  const awaitingAckRef = useRef(false);

  const exportLocalState = useCallback(
    () => buildWebMusicHandoffPayload(mp, route, livePosRef.current),
    [mp, route, livePosRef],
  );

  const handleIncomingHandoff = useCallback(
    (payload: UniversalHandoffPayload) => {
      const nextRoute = resolveRouteFromPayload(payload);
      if (payload.kind === "music_audio") {
        goMedia("discover");
        resumeWebMusicFromHandoff(mp, payload);
      } else {
        setRoute(nextRoute);
      }
    },
    [goMedia, mp, setRoute],
  );

  const handleHandoffAck = useCallback(
    (ack: HandoffAckEvent) => {
      if (!ack.ok) return;
      if (awaitingAckRef.current || Boolean(ack.handoff_id)) {
        awaitingAckRef.current = false;
        if (mp.isPlaying) mp.togglePlayPause();
      }
    },
    [mp],
  );

  const markTransferPending = useCallback(() => {
    awaitingAckRef.current = true;
  }, []);

  return { exportLocalState, handleIncomingHandoff, handleHandoffAck, markTransferPending };
}

// SPDX-License-Identifier: GPL-3.0-only
import { useEffect } from "react";

export interface WebMediaSessionTrack {
  title: string;
  artist?: string;
  album?: string;
  artworkUrl?: string | null;
  isPlaying: boolean;
}

export interface WebMediaSessionHandlers {
  onPlay?: () => void;
  onPause?: () => void;
  onPrevious?: () => void;
  onNext?: () => void;
  onSeekTo?: (timeSeconds: number) => void;
  onStop?: () => void;
}

/**
 * Syncs browser/OS `navigator.mediaSession` metadata and transport controls cleanly
 * with the active native Web Virtual App (Spotify/SmartTube Connect style).
 */
export function useWebMediaSessionSync(
  enabled: boolean,
  track: WebMediaSessionTrack | null,
  handlers: WebMediaSessionHandlers,
) {
  useEffect(() => {
    if (!enabled || typeof navigator === "undefined" || !("mediaSession" in navigator)) return;
    const ms = navigator.mediaSession;
    if (!track) {
      ms.playbackState = "none";
      return;
    }
    try {
      if (typeof MediaMetadata !== "undefined") {
        ms.metadata = new MediaMetadata({
          title: track.title,
          artist: track.artist || "",
          album: track.album || "",
          artwork: track.artworkUrl ? [{ src: track.artworkUrl }] : [],
        });
      }
      ms.playbackState = track.isPlaying ? "playing" : "paused";
      ms.setActionHandler("play", handlers.onPlay ?? null);
      ms.setActionHandler("pause", handlers.onPause ?? null);
      ms.setActionHandler("previoustrack", handlers.onPrevious ?? null);
      ms.setActionHandler("nexttrack", handlers.onNext ?? null);
      ms.setActionHandler("stop", handlers.onStop ?? null);
      ms.setActionHandler(
        "seekto",
        handlers.onSeekTo ? (details) => {
          if (typeof details.seekTime === "number") handlers.onSeekTo?.(details.seekTime);
        } : null,
      );
    } catch {
      // Unsupported browser action handler — ignore gracefully.
    }
    return () => {
      try {
        ms.setActionHandler("play", null);
        ms.setActionHandler("pause", null);
        ms.setActionHandler("previoustrack", null);
        ms.setActionHandler("nexttrack", null);
        ms.setActionHandler("stop", null);
        ms.setActionHandler("seekto", null);
      } catch {
        // Ignore cleanup errors on unsupported browsers.
      }
    };
  }, [enabled, track, handlers]);
}

/**
 * Pure helper checking W3C Remote Playback API availability on a media element.
 */
export function isW3cRemotePlaybackSupported(el?: HTMLMediaElement | null): boolean {
  if (typeof window === "undefined") return false;
  if (el && "remote" in el && el.remote) return true;
  return typeof HTMLMediaElement !== "undefined" && "remote" in HTMLMediaElement.prototype;
}

/**
 * Prompts the browser's W3C Remote Playback picker on the active media element when supported.
 */
export async function promptW3cRemotePlayback(el: HTMLMediaElement | null): Promise<boolean> {
  if (!el || !("remote" in el) || !el.remote) return false;
  try {
    await el.remote.prompt();
    return true;
  } catch {
    return false;
  }
}

export interface PresentationCastPayload {
  route?: string;
  url?: string;
  videoId?: string;
  title?: string;
}

/**
 * Listens for incoming W3C Presentation API receiver messages so Chrome/Edge cast
 * sessions launch directly into Cevlon's native Web Virtual Apps (zero custom cast UI).
 */
export function usePresentationReceiver(
  enabled: boolean,
  onMessage: (payload: PresentationCastPayload) => void,
) {
  useEffect(() => {
    if (!enabled || typeof navigator === "undefined") return;
    const nav = navigator as Navigator & {
      presentation?: {
        receiver?: {
          connectionList: Promise<{
            connections: Array<{
              addEventListener: (type: "message", fn: (ev: MessageEvent) => void) => void;
              removeEventListener?: (type: "message", fn: (ev: MessageEvent) => void) => void;
            }>;
            addEventListener?: (type: "connectionavailable", fn: (ev: Event & { connection?: {
              addEventListener: (type: "message", fn: (ev: MessageEvent) => void) => void;
              removeEventListener?: (type: "message", fn: (ev: MessageEvent) => void) => void;
            } }) => void) => void;
            removeEventListener?: (type: "connectionavailable", fn: (ev: Event) => void) => void;
          }>;
        };
      };
    };
    const receiver = nav.presentation?.receiver;
    if (!receiver) return;
    let cancelled = false;
    const attached: Array<{
      conn: { removeEventListener?: (type: "message", fn: (ev: MessageEvent) => void) => void };
      handler: (ev: MessageEvent) => void;
    }> = [];
    const attachConn = (conn: {
      addEventListener: (type: "message", fn: (ev: MessageEvent) => void) => void;
      removeEventListener?: (type: "message", fn: (ev: MessageEvent) => void) => void;
    }) => {
      const handler = (ev: MessageEvent) => {
        try {
          const parsed = JSON.parse(String(ev.data)) as PresentationCastPayload;
          onMessage(parsed);
        } catch {
          // Ignore non-JSON presentation frames.
        }
      };
      conn.addEventListener("message", handler);
      attached.push({ conn, handler });
    };
    let listRef: { removeEventListener?: (type: "connectionavailable", fn: (ev: Event) => void) => void } | null = null;
    let onConnAvail: ((ev: Event & { connection?: {
      addEventListener: (type: "message", fn: (ev: MessageEvent) => void) => void;
      removeEventListener?: (type: "message", fn: (ev: MessageEvent) => void) => void;
    } }) => void) | null = null;
    void receiver.connectionList
      .then((list) => {
        if (cancelled) return;
        listRef = list;
        for (const conn of list.connections) attachConn(conn);
        onConnAvail = (ev) => { if (ev.connection) attachConn(ev.connection); };
        list.addEventListener?.("connectionavailable", onConnAvail);
      })
      .catch(() => {});
    return () => {
      cancelled = true;
      if (listRef && onConnAvail) listRef.removeEventListener?.("connectionavailable", onConnAvail);
      for (const { conn, handler } of attached) {
        conn.removeEventListener?.("message", handler);
      }
    };
  }, [enabled, onMessage]);
}

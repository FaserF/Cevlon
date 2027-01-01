import { apiUrl } from "./api";
import type { RemoteControlCommand, UniversalHandoffPayload } from "./handoffTypes";

export interface UseHandoffBusOptions {
  activeApp: string;
  room?: string;
  deviceName?: string;
  onIncomingHandoff?: (payload: UniversalHandoffPayload, meta?: { handoff_id?: string; source_device?: string }) => void;
  onHandoffAck?: (ack: { handoff_id?: string; source_device?: string; target_device?: string; ok: boolean }) => void;
  onRemoteControl?: (cmd: RemoteControlCommand) => void;
  exportLocalState?: () => UniversalHandoffPayload;
}

export function buildWsUrl(path: string): string | null {
  if (typeof window === "undefined" || typeof WebSocket === "undefined") return null;
  const proto = window.location.protocol === "https:" ? "wss:" : "ws:";
  const pathname = window.location.pathname || "/";
  const baseDir = pathname.endsWith("/") ? pathname : `${pathname.slice(0, pathname.lastIndexOf("/") + 1)}`;
  const rel = apiUrl(path);
  try {
    return new URL(rel, `${proto}//${window.location.host}${baseDir}`).toString();
  } catch {
    return `${proto}//${window.location.host}${baseDir}${path.replace(/^\/+/, "")}`;
  }
}

export function buildPlaybackWsUrl(): string | null {
  return buildWsUrl("/api/ws/playback");
}

export function attachRemotePlayback(
  mediaEl: HTMLMediaElement | null,
  onPromptFallback?: () => void,
): (() => void) | undefined {
  if (!mediaEl) return undefined;
  const remote = (mediaEl as HTMLMediaElement & {
    remote?: {
      prompt?: () => Promise<void>;
      watchAvailability?: (cb: (available: boolean) => void) => Promise<number>;
      cancelWatchAvailability?: (id?: number) => Promise<void>;
    };
  }).remote;
  if (!remote?.watchAvailability) return undefined;
  let watchId: number | undefined;
  let cancelled = false;
  remote
    .watchAvailability(() => {
      // Availability observed for Remote Playback capable outputs
    })
    .then((id) => {
      if (cancelled) {
        remote.cancelWatchAvailability?.(id).catch(() => {});
      } else {
        watchId = id;
      }
    })
    .catch(() => {
      if (!cancelled) onPromptFallback?.();
    });
  return () => {
    cancelled = true;
    if (watchId !== undefined) remote.cancelWatchAvailability?.(watchId).catch(() => {});
  };
}

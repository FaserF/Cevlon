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

function resolveWsBasePath(): string {
  const pathname = window.location.pathname || "/";
  const ingressMatch = pathname.match(/^(\/api\/hassio_ingress\/[^/]+)(?:\/|$)/);
  if (ingressMatch) {
    return `${ingressMatch[1]}/`;
  }
  if (typeof document !== "undefined") {
    const baseEl = document.querySelector("base[href]");
    const rawHref = baseEl?.getAttribute("href");
    if (rawHref) {
      try {
        const resolved = new URL(rawHref, window.location.href);
        if (resolved.origin === window.location.origin) {
          const baseIngress = resolved.pathname.match(/^(\/api\/hassio_ingress\/[^/]+)(?:\/|$)/);
          if (baseIngress) return `${baseIngress[1]}/`;
          const p = resolved.pathname;
          if (p.endsWith("/")) return p;
          if (/\.(?:html?|php)$/i.test(p)) return p.slice(0, p.lastIndexOf("/") + 1) || "/";
          return `${p}/`;
        }
      } catch {
        // Fall through to root SPA base path
      }
    }
  }
  return "/";
}

export function buildWsUrl(path: string): string | null {
  if (typeof window === "undefined" || typeof WebSocket === "undefined") return null;
  if (!path || path.includes("\\") || /^[a-z][a-z0-9+.-]*:/i.test(path.trim())) return null;
  const proto = window.location.protocol === "https:" ? "wss:" : "ws:";
  const expectedOrigin = `${proto}//${window.location.host}`;
  const basePath = resolveWsBasePath();
  const cleanPath = path.replace(/^(?:\.\/)+/, "").replace(/^\/+/, "");
  if (!cleanPath) return null;
  try {
    const resolved = new URL(cleanPath, `${expectedOrigin}${basePath}`);
    if (resolved.origin !== expectedOrigin || !resolved.pathname.startsWith(basePath)) {
      return null;
    }
    return resolved.toString();
  } catch {
    return null;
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

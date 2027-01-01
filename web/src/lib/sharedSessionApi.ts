// SPDX-License-Identifier: GPL-3.0-only
import { apiJson, buildApiHeaders } from "./api";
import type {
  CreateSessionRequest,
  GuestCatalogSearchItem,
  GuestPlaybackAction,
  JoinSessionResponse,
  SessionJoinPreview,
  SharedSessionConfig,
  SharedSessionPermissions,
  SharedSessionState,
} from "./sharedSessionTypes";

const HOST_SESSIONS_BASE = "/api/v1/sessions";
const JOIN_SESSIONS_BASE = "/api/v1/sessions/join";
const LIVE_SESSIONS_BASE = "/api/v1/sessions/live";

const PERMISSION_KEY_TO_SNAKE: Record<keyof SharedSessionPermissions, string> = {
  queueView: "queue_view",
  queueAdd: "queue_add",
  queueRemoveOwn: "queue_remove_own",
  queueRemoveAny: "queue_remove_any",
  queueReorder: "queue_reorder",
  playbackPlayPause: "playback_play_pause",
  playbackSkip: "playback_skip",
  playbackSeek: "playback_seek",
  volumeControl: "volume_control",
};

function toSnakePermissions(perms: Partial<SharedSessionPermissions>): Record<string, boolean> {
  const out: Record<string, boolean> = {};
  for (const [k, v] of Object.entries(perms)) {
    const mapped = PERMISSION_KEY_TO_SNAKE[k as keyof SharedSessionPermissions];
    if (mapped && v !== undefined) out[mapped] = Boolean(v);
  }
  return out;
}

function toSessionConfigPayload(patch: Partial<SharedSessionConfig>): Record<string, unknown> {
  const config: Record<string, unknown> = {};
  if (patch.appKind !== undefined) config.app_kind = patch.appKind;
  if (patch.playbackMode !== undefined) config.playback_mode = patch.playbackMode;
  if (patch.queueMode !== undefined) config.queue_mode = patch.queueMode;
  if (patch.maxParticipants !== undefined) config.max_participants = patch.maxParticipants;
  if (patch.knockToJoin !== undefined) config.knock_to_join = patch.knockToJoin;
  if (patch.voteToSkipPercent !== undefined) config.vote_to_skip_threshold = patch.voteToSkipPercent / 100;
  if (patch.rateLimitPerMinute !== undefined) config.guest_rate_limit_per_min = patch.rateLimitPerMinute;
  if (patch.defaultPermissions !== undefined) config.permissions = toSnakePermissions(patch.defaultPermissions);
  return config;
}

export function extractSharedSessionToken(pathname: string): string | null {
  const match = pathname.match(/(?:^|\/)(?:s|session)\/([A-Za-z0-9_-]+)\/?$/);
  return match ? match[1] : null;
}

function guestApiUrl(path: string): string {
  const clean = path.startsWith("/") ? path : `/${path}`;
  if (typeof window === "undefined") return clean;
  const pathname = window.location.pathname || "/";
  const match = pathname.match(/^(.*?)\/(?:s|session)\/[A-Za-z0-9_-]+\/?$/);
  const prefix = match ? match[1] : "";
  return `${prefix}${clean}`;
}

export function buildShareUrl(shareToken: string): string {
  if (typeof window === "undefined") return `/s/${encodeURIComponent(shareToken)}`;
  const origin = window.location.origin;
  const pathname = window.location.pathname || "/";
  const ingressMatch = pathname.match(/^(\/api\/hassio_ingress\/[^/]+)/);
  const prefix = ingressMatch ? ingressMatch[1] : "";
  return `${origin}${prefix}/s/${encodeURIComponent(shareToken)}`;
}

async function guestFetchJson<T>(
  path: string,
  init?: RequestInit & { guestToken?: string },
): Promise<T> {
  const { guestToken, ...rest } = init ?? {};
  const headers = buildApiHeaders(rest);
  if (guestToken) headers.set("X-Session-Guest-Token", guestToken);
  const resp = await fetch(guestApiUrl(path), { ...rest, headers });
  if (!resp.ok) {
    let detail = `HTTP ${resp.status}`;
    try {
      const body = (await resp.json()) as { detail?: string; message?: string; error?: string };
      detail = body.detail || body.message || body.error || detail;
    } catch {
      // keep HTTP status text
    }
    const err = new Error(detail) as Error & { status?: number };
    err.status = resp.status;
    throw err;
  }
  return (await resp.json()) as T;
}

// ---------- Host API (uses authenticated Hub apiJson) ----------

export function createSharedSession(payload: CreateSessionRequest): Promise<SharedSessionState> {
  const config: Record<string, unknown> = {
    app_kind: payload.appKind,
    playback_mode: payload.playbackMode,
    queue_mode: payload.queueMode,
    max_participants: payload.maxParticipants,
    knock_to_join: payload.knockToJoin,
    vote_to_skip_threshold: payload.voteToSkipPercent / 100,
    guest_rate_limit_per_min: payload.rateLimitPerMinute,
    permissions: toSnakePermissions(payload.defaultPermissions),
  };
  if (payload.ttlMinutes !== undefined) config.idle_ttl_minutes = payload.ttlMinutes;
  return apiJson<SharedSessionState>(HOST_SESSIONS_BASE, {
    method: "POST",
    body: JSON.stringify({
      title: payload.title,
      ...(payload.password ? { password: payload.password } : {}),
      config,
    }),
  });
}

export async function listSharedSessions(): Promise<SharedSessionState[]> {
  const res = await apiJson<{ sessions?: SharedSessionState[] } | SharedSessionState[]>(
    HOST_SESSIONS_BASE,
  );
  return Array.isArray(res) ? res : (res.sessions ?? []);
}

export function updateSharedSessionConfig(
  sessionId: string,
  patch: Partial<SharedSessionConfig> & { password?: string },
): Promise<SharedSessionState> {
  const { password, ...configPatch } = patch;
  return apiJson<SharedSessionState>(`${HOST_SESSIONS_BASE}/${encodeURIComponent(sessionId)}/config`, {
    method: "PATCH",
    body: JSON.stringify({
      config: toSessionConfigPayload(configPatch),
      ...(password !== undefined ? { password } : {}),
    }),
  });
}

export async function rotateSharedSessionLink(sessionId: string): Promise<SharedSessionState> {
  const res = await apiJson<SharedSessionState & { session?: SharedSessionState }>(
    `${HOST_SESSIONS_BASE}/${encodeURIComponent(sessionId)}/rotate-link`,
    { method: "POST" },
  );
  return res.session ?? res;
}

export async function approveSessionGuest(
  sessionId: string,
  participantId: string,
  approve = true,
): Promise<SharedSessionState> {
  const res = await apiJson<SharedSessionState & { session?: SharedSessionState }>(
    `${HOST_SESSIONS_BASE}/${encodeURIComponent(sessionId)}/guests/${encodeURIComponent(participantId)}/approve`,
    {
      method: "POST",
      body: JSON.stringify({ approve }),
    },
  );
  return res.session ?? res;
}

export async function kickSessionGuest(
  sessionId: string,
  participantId: string,
): Promise<SharedSessionState> {
  const res = await apiJson<SharedSessionState & { session?: SharedSessionState }>(
    `${HOST_SESSIONS_BASE}/${encodeURIComponent(sessionId)}/guests/${encodeURIComponent(participantId)}/kick`,
    { method: "POST" },
  );
  return res.session ?? res;
}

export async function updateSessionGuestPermissions(
  sessionId: string,
  participantId: string,
  permissions: Partial<SharedSessionPermissions>,
): Promise<SharedSessionState> {
  const res = await apiJson<SharedSessionState & { session?: SharedSessionState }>(
    `${HOST_SESSIONS_BASE}/${encodeURIComponent(sessionId)}/guests/${encodeURIComponent(participantId)}/permissions`,
    {
      method: "PATCH",
      body: JSON.stringify({ permissions: toSnakePermissions(permissions) }),
    },
  );
  return res.session ?? res;
}

export function endSharedSession(sessionId: string): Promise<{ ok: boolean }> {
  return apiJson<{ ok: boolean }>(`${HOST_SESSIONS_BASE}/${encodeURIComponent(sessionId)}`, {
    method: "DELETE",
  });
}

// ---------- Guest API (raw fetch + X-Session-Guest-Token, no Hub login) ----------

export function fetchSessionJoinPreview(shareToken: string): Promise<SessionJoinPreview> {
  return guestFetchJson<SessionJoinPreview>(
    `${JOIN_SESSIONS_BASE}/${encodeURIComponent(shareToken)}`,
  );
}

export async function joinSharedSession(
  shareToken: string,
  payload: { displayName: string; password?: string },
): Promise<JoinSessionResponse> {
  const res = await guestFetchJson<JoinSessionResponse & { session?: SharedSessionState }>(
    `${JOIN_SESSIONS_BASE}/${encodeURIComponent(shareToken)}`,
    {
      method: "POST",
      body: JSON.stringify({
        display_name: payload.displayName,
        ...(payload.password ? { password: payload.password } : {}),
      }),
    },
  );
  return { ...res, ok: res.ok ?? true, state: res.state ?? res.session };
}

export function fetchLiveGuestSession(
  shareToken: string,
  guestToken: string,
): Promise<SharedSessionState> {
  return guestFetchJson<SharedSessionState>(
    `${LIVE_SESSIONS_BASE}/${encodeURIComponent(shareToken)}`,
    { guestToken },
  );
}

export async function searchGuestSessionCatalog(
  shareToken: string,
  query: string,
  guestToken: string,
): Promise<GuestCatalogSearchItem[]> {
  const res = await guestFetchJson<{ items?: GuestCatalogSearchItem[]; results?: GuestCatalogSearchItem[] } | GuestCatalogSearchItem[]>(
    `${LIVE_SESSIONS_BASE}/${encodeURIComponent(shareToken)}/search?q=${encodeURIComponent(query)}`,
    { guestToken },
  );
  if (Array.isArray(res)) return res;
  return res.items ?? res.results ?? [];
}

export async function guestAddToQueue(
  shareToken: string,
  item: {
    id?: string;
    title: string;
    artist?: string;
    artworkUrl?: string;
    durationMs?: number;
    streamUrl?: string;
    videoId?: string;
    provider?: string;
  },
  guestToken: string,
): Promise<SharedSessionState> {
  const res = await guestFetchJson<SharedSessionState & { session?: SharedSessionState }>(
    `${LIVE_SESSIONS_BASE}/${encodeURIComponent(shareToken)}/queue/add`,
    {
      method: "POST",
      guestToken,
      body: JSON.stringify({
        title: item.title,
        artist: item.artist ?? "",
        uri: item.streamUrl ?? item.videoId ?? "",
        artwork: item.artworkUrl ?? "",
        provider: item.provider ?? "",
        duration_s: item.durationMs ? item.durationMs / 1000 : 0,
      }),
    },
  );
  return res.session ?? res;
}

export async function guestRemoveFromQueue(
  shareToken: string,
  itemId: string,
  guestToken: string,
): Promise<SharedSessionState> {
  const res = await guestFetchJson<SharedSessionState & { session?: SharedSessionState }>(
    `${LIVE_SESSIONS_BASE}/${encodeURIComponent(shareToken)}/queue/${encodeURIComponent(itemId)}`,
    {
      method: "DELETE",
      guestToken,
    },
  );
  return res.session ?? res;
}

export async function guestReorderQueue(
  shareToken: string,
  itemId: string,
  direction: "up" | "down",
  guestToken: string,
  toIndex?: number,
): Promise<SharedSessionState> {
  const res = await guestFetchJson<SharedSessionState & { session?: SharedSessionState }>(
    `${LIVE_SESSIONS_BASE}/${encodeURIComponent(shareToken)}/queue/reorder`,
    {
      method: "POST",
      guestToken,
      body: JSON.stringify({ itemId, direction, ...(toIndex !== undefined ? { toIndex } : {}) }),
    },
  );
  return res.session ?? res;
}

export async function guestPlaybackAction(
  shareToken: string,
  action: GuestPlaybackAction,
  guestToken: string,
  options?: { positionMs?: number; volume?: number; muted?: boolean },
): Promise<SharedSessionState> {
  const res = await guestFetchJson<SharedSessionState & { session?: SharedSessionState }>(
    `${LIVE_SESSIONS_BASE}/${encodeURIComponent(shareToken)}/playback`,
    {
      method: "POST",
      guestToken,
      body: JSON.stringify({
        action,
        ...(options?.positionMs !== undefined ? { position_ms: options.positionMs } : {}),
        ...(options?.volume !== undefined ? { volume: options.volume } : {}),
        ...(options?.muted !== undefined ? { muted: options.muted } : {}),
      }),
    },
  );
  return res.session ?? res;
}

export async function guestVoteToSkip(
  shareToken: string,
  guestToken: string,
): Promise<SharedSessionState> {
  const res = await guestFetchJson<SharedSessionState & { session?: SharedSessionState }>(
    `${LIVE_SESSIONS_BASE}/${encodeURIComponent(shareToken)}/vote-skip`,
    {
      method: "POST",
      guestToken,
    },
  );
  return res.session ?? res;
}

export async function guestReact(
  shareToken: string,
  emoji: string,
  guestToken: string,
): Promise<SharedSessionState> {
  const res = await guestFetchJson<SharedSessionState & { session?: SharedSessionState }>(
    `${LIVE_SESSIONS_BASE}/${encodeURIComponent(shareToken)}/react`,
    {
      method: "POST",
      guestToken,
      body: JSON.stringify({ emoji }),
    },
  );
  return res.session ?? res;
}

// SPDX-License-Identifier: GPL-3.0-only
import { apiJson } from "../lib/api";
import type { MediaTrack } from "./mediaTypes";

export interface ResolvedDeepLink {
  ok: boolean;
  provider: "spotify" | "youtube_music" | string;
  kind: string;
  id: string;
  collab_pt?: string;
  playlist_id?: string;
  canonical_url: string;
  title: string;
  artist?: string;
  artwork_url?: string;
  is_session_invite?: boolean;
  tracks?: Array<Record<string, unknown>>;
}

export interface SpotifyJamJoinResponse {
  ok: boolean;
  mode: "hybrid_connected" | "fallback_together" | string;
  session_id: string;
  room_code: string;
  room?: Record<string, unknown>;
}

const SPOTIFY_URI_RE =
  /^spotify:(track|album|playlist|artist|show|episode|jam|socialsession|blend(?::(?:taste-match|invitation))?):[A-Za-z0-9_-]+/i;
const SPOTIFY_HOST_RE = /^(?:open|play)\.spotify\.com$/i;
const SPOTIFY_SHORT_HOSTS = new Set(["spotify.link", "spoti.fi", "spotify.app.link", "link.tospotify.com"]);
const YT_HOSTS = new Set(["music.youtube.com", "youtube.com", "m.youtube.com", "youtu.be"]);
const COLLECTION_KINDS = new Set(["album", "playlist", "artist", "show", "channel", "browse"]);

export function isSupportedMusicDeepLink(raw: string): boolean {
  const clean = raw.trim();
  if (!clean) return false;
  if (SPOTIFY_URI_RE.test(clean)) return true;
  let parsed: URL;
  try {
    parsed = new URL(clean);
  } catch {
    return false;
  }
  if (parsed.protocol !== "https:" && parsed.protocol !== "http:") return false;
  const host = parsed.hostname.toLowerCase().replace(/^www\./, "");
  if (SPOTIFY_SHORT_HOSTS.has(host)) return parsed.pathname.length > 1;
  if (SPOTIFY_HOST_RE.test(host)) {
    return /^\/(?:intl-[a-z]{2}(?:-[a-z0-9]{2,4})?\/)?(?:track|album|playlist|artist|show|episode|jam|socialsession|blend)(?:\/|$)/i.test(
      parsed.pathname,
    );
  }
  if (YT_HOSTS.has(host)) {
    if (host === "youtu.be") return parsed.pathname.length > 1;
    if (parsed.searchParams.has("v") || parsed.searchParams.has("list")) return true;
    if (/^\/(?:shorts|live|embed)\/[A-Za-z0-9_-]{11}(?:\/|$)/.test(parsed.pathname)) return true;
    return host === "music.youtube.com" && /^\/(?:browse|channel|podcast|playlist)(?:\/|$)/i.test(parsed.pathname);
  }
  return false;
}

export function isCollectionKind(kind: string): boolean {
  return COLLECTION_KINDS.has(kind.trim().toLowerCase());
}

export function isSafeHttpUrl(url?: string): boolean {
  if (!url) return false;
  try {
    const u = new URL(url);
    return u.protocol === "https:" || u.protocol === "http:";
  } catch {
    return false;
  }
}

export function resolveDeepLink(url: string): Promise<ResolvedDeepLink> {
  return apiJson<ResolvedDeepLink>("/api/v1/resolve/deeplink", {
    method: "POST",
    body: JSON.stringify({ url: url.trim() }),
  });
}

export function joinSpotifyJamHybrid(payload: {
  session_id: string;
  raw_url?: string;
  title?: string;
  kind?: string;
}): Promise<SpotifyJamJoinResponse> {
  return apiJson<SpotifyJamJoinResponse>("/api/v1/together/spotify-jam", {
    method: "POST",
    body: JSON.stringify(payload),
  });
}

function asString(val: unknown): string {
  return typeof val === "string" ? val : "";
}

export function deepLinkTracks(preview: ResolvedDeepLink): MediaTrack[] {
  const fromBridge = (preview.tracks ?? [])
    .map((raw, idx): MediaTrack | null => {
      const title = asString(raw.title) || asString(raw.name);
      if (!title) return null;
      const id = asString(raw.id) || `${preview.provider}:${preview.id}:${idx}`;
      return {
        id,
        title,
        artist: asString(raw.artist) || asString(raw.subtitle) || preview.artist || "",
        album: asString(raw.album) || undefined,
        artwork: asString(raw.artwork_url) || asString(raw.artwork) || preview.artwork_url || undefined,
        duration_s: typeof raw.duration_s === "number" ? raw.duration_s : undefined,
        provider: asString(raw.provider) || preview.provider,
        uri: asString(raw.uri) || asString(raw.canonical_url) || preview.canonical_url || undefined,
        stream_url: asString(raw.stream_url) || undefined,
        type: "track",
      };
    })
    .filter((t): t is MediaTrack => t !== null);

  if (fromBridge.length > 0) return fromBridge;
  return [
    {
      id:
        preview.provider === "youtube_music" || preview.provider === "youtube"
          ? preview.id
          : `spotify:${preview.kind}:${preview.id}`,
      title: preview.title,
      artist: preview.artist || "",
      artwork: preview.artwork_url || undefined,
      provider: preview.provider,
      uri: preview.canonical_url || undefined,
      type: preview.kind === "album" || preview.kind === "playlist" || preview.kind === "artist"
        ? preview.kind
        : "track",
    },
  ];
}

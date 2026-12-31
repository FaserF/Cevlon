// SPDX-License-Identifier: GPL-3.0-only
import type { MediaTrack } from "./mediaTypes";

export type LibrarySortMode = "custom" | "recents" | "recently_added" | "alphabetical" | "creator";
export const CACHE_CAP_PRESETS_MB = [256, 512, 1024, 2048, 5120, 0] as const;
export type CacheCapMb = (typeof CACHE_CAP_PRESETS_MB)[number];

export interface PreloadSettings {
  enabled: boolean;
  count: number;
  capMb: CacheCapMb;
  postPlayPurgeSec: number;
  miniLyricSizePx: number;
}

export const DEFAULT_PRELOAD_SETTINGS: PreloadSettings = {
  enabled: true,
  count: 2,
  capMb: 1024,
  postPlayPurgeSec: 15,
  miniLyricSizePx: 15,
};

const PRELOAD_STORAGE_KEY = "cevlon.music.preloadSettings.v1";
const LIBRARY_ORDER_KEY = "cevlon.music.libraryOrder.v1";
const UTF8_BOM = "\uFEFF";

export interface PortablePlaylistTrack {
  uri: string;
  title: string;
  artist: string;
  artists: string[];
  album: string;
  duration_ms: number;
  explicit: boolean;
}

export interface PlaylistMergePlan {
  all: string[];
  fresh: string[];
  duplicateCount: number;
  hasDuplicates: boolean;
  allDuplicate: boolean;
  someDuplicate: boolean;
  chunkSize: number;
}

function csvEscape(val: string): string {
  return /[",\r\n]/.test(val) ? `"${val.replace(/"/g, '""')}"` : val;
}

export function parseCsvRows(raw: string): string[][] {
  const text = raw.replace(/^\uFEFF/, "");
  if (!text) return [];
  const rows: string[][] = [];
  let row: string[] = [];
  let field = "";
  let inQuotes = false;
  for (let i = 0; i < text.length; i++) {
    const ch = text[i];
    if (inQuotes) {
      if (ch === '"') {
        if (text[i + 1] === '"') {
          field += '"';
          i++;
        } else {
          inQuotes = false;
        }
      } else {
        field += ch;
      }
    } else if (ch === '"') {
      inQuotes = true;
    } else if (ch === ",") {
      row.push(field);
      field = "";
    } else if (ch === "\r" || ch === "\n") {
      if (ch === "\r" && text[i + 1] === "\n") i++;
      row.push(field);
      field = "";
      if (row.some((c) => c.length > 0)) rows.push(row);
      row = [];
    } else {
      field += ch;
    }
  }
  if (field.length > 0 || row.length > 0) {
    row.push(field);
    if (row.some((c) => c.length > 0)) rows.push(row);
  }
  return rows;
}

export function formatExportifyCsv(tracks: MediaTrack[]): string {
  const header = "Track URI,Track Name,Album Name,Artist Name(s),Duration (ms),Explicit";
  const lines = [header];
  for (const t of tracks) {
    const uri = t.stream_url || t.id;
    const durMs = Math.max(0, Math.round((t.duration_s ?? 0) * 1000));
    lines.push([uri, t.title, t.album ?? "", (t.artist ?? "").replace(/,\s*/g, "; "), String(durMs), "false"].map(csvEscape).join(","));
  }
  return UTF8_BOM + lines.join("\r\n") + "\r\n";
}

export function parseExportifyCsv(raw: string): PortablePlaylistTrack[] {
  const rows = parseCsvRows(raw);
  if (rows.length < 2) return [];
  const headerMap = new Map<string, number>();
  rows[0].forEach((h, i) => headerMap.set(h.replace(/^\uFEFF/, "").trim().toLowerCase(), i));
  const pick = (r: string[], ...names: string[]) => {
    for (const name of names) {
      const idx = headerMap.get(name.toLowerCase());
      if (idx !== undefined) {
        const val = (r[idx] ?? "").trim();
        if (val) return val;
      }
    }
    return "";
  };
  const out: PortablePlaylistTrack[] = [];
  for (const r of rows.slice(1)) {
    const uri = pick(r, "Track URI", "uri", "id", "url", "location");
    const title = pick(r, "Track Name", "title", "name", "track");
    if (!uri && !title) continue;
    const artistRaw = pick(r, "Artist Name(s)", "artist", "artists");
    const artists = artistRaw ? artistRaw.split(";").map((s) => s.trim()).filter(Boolean) : [];
    const durMsRaw = Number(pick(r, "Duration (ms)", "duration_ms"));
    const durSRaw = Number(pick(r, "duration_s", "duration_sec"));
    const duration_ms = Number.isFinite(durMsRaw) && durMsRaw > 0 ? Math.round(durMsRaw) : Number.isFinite(durSRaw) && durSRaw > 0 ? Math.round(durSRaw * 1000) : 0;
    out.push({
      uri,
      title: title || uri,
      artist: artists.join(", "),
      artists,
      album: pick(r, "Album Name", "album"),
      duration_ms,
      explicit: ["true", "1", "yes"].includes(pick(r, "Explicit", "explicit").toLowerCase()),
    });
  }
  return out;
}

export function formatM3u(tracks: MediaTrack[]): string {
  const lines = ["#EXTM3U"];
  for (const t of tracks) {
    const loc = (t.stream_url || t.id || "").trim();
    if (!loc) continue;
    const dur = Math.round(t.duration_s ?? -1);
    const label = t.artist ? `${t.artist} - ${t.title}` : t.title;
    lines.push(`#EXTINF:${dur},${label}`, loc);
  }
  return lines.join("\n") + "\n";
}

export function formatPlaylistJson(name: string, tracks: MediaTrack[]): string {
  return JSON.stringify(
    {
      schema_version: 1,
      name: name.trim() || "playlist",
      count: tracks.length,
      tracks: tracks.map((t) => ({
        id: t.id,
        uri: t.stream_url || t.id,
        title: t.title,
        artist: t.artist,
        album: t.album ?? "",
        duration_ms: Math.max(0, Math.round((t.duration_s ?? 0) * 1000)),
        artwork: t.artwork ?? "",
      })),
    },
    null,
    2,
  );
}

export function planPlaylistMerge(existingIds: string[], incomingIds: string[]): PlaylistMergePlan {
  const existing = new Set(existingIds.map((s) => s.trim()).filter(Boolean));
  const all = incomingIds.map((s) => s.trim()).filter(Boolean);
  const fresh = all.filter((id) => !existing.has(id));
  const duplicateCount = all.length - fresh.length;
  return {
    all,
    fresh,
    duplicateCount,
    hasDuplicates: duplicateCount > 0,
    allDuplicate: all.length > 0 && fresh.length === 0,
    someDuplicate: fresh.length > 0 && duplicateCount > 0,
    chunkSize: 100,
  };
}

function foldAccents(input: string): string {
  return input.normalize("NFD").replace(/\p{M}+/gu, "").toLowerCase();
}

export function matchesFindInList(query: string, ...fields: Array<string | undefined>): boolean {
  const norm = foldAccents(query.trim());
  if (!norm) return true;
  const words = norm.split(/\s+/).filter(Boolean);
  const haystack = fields.map((f) => foldAccents(f ?? "")).join(" ");
  return words.every((w) => haystack.includes(w));
}

export function arrangeLibraryItems<T extends { id: string; title: string; artist?: string; addedAt?: number; playedAt?: number }>(
  items: T[],
  sort: LibrarySortMode,
  pinnedIds: ReadonlySet<string>,
  customOrder: string[] = [],
): T[] {
  const orderIdx = new Map(customOrder.map((id, i) => [id, i]));
  const cmp = (a: string, b: string) => a.localeCompare(b, undefined, { sensitivity: "base" });
  const sorted = [...items].sort((a, b) => {
    if (sort === "custom") {
      const ia = orderIdx.get(a.id) ?? Number.MAX_SAFE_INTEGER;
      const ib = orderIdx.get(b.id) ?? Number.MAX_SAFE_INTEGER;
      return ia !== ib ? ia - ib : cmp(a.title, b.title);
    }
    if (sort === "recents") return (b.playedAt ?? 0) - (a.playedAt ?? 0) || cmp(a.title, b.title);
    if (sort === "recently_added") return (b.addedAt ?? 0) - (a.addedAt ?? 0) || cmp(a.title, b.title);
    if (sort === "creator") return cmp(a.artist ?? "", b.artist ?? "") || cmp(a.title, b.title);
    return cmp(a.title, b.title);
  });
  const pinned: T[] = [];
  const rest: T[] = [];
  for (const item of sorted) (pinnedIds.has(item.id) ? pinned : rest).push(item);
  return [...pinned, ...rest];
}

export function createRunawaySkipGuard(limit = 3, windowMs = 30_000, shortMs = 10_000) {
  let events: number[] = [];
  return {
    record(nowMs: number, cause: "command" | "ad" | "ended" | "own", elapsedMs: number): boolean {
      if (cause === "command") {
        events = [];
        return false;
      }
      if (cause !== "own" || elapsedMs >= shortMs) return false;
      events = events.filter((ts) => nowMs - ts <= windowMs);
      events.push(nowMs);
      return events.length >= limit;
    },
    reset() {
      events = [];
    },
  };
}

export function maskDiagnosticDigest(raw: string): string {
  return raw
    .replace(/(Bearer\s+)[A-Za-z0-9._~+/=-]+/gi, "$1[REDACTED]")
    .replace(/\bspotify:user:[A-Za-z0-9._-]+/gi, "spotify:user:[REDACTED]")
    .replace(/[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g, "[EMAIL]")
    .replace(/("(?:access_?token|refresh_?token|id_?token|token|password|secret|api_?key|authorization|cookie|email|account_?id|user_?id)"\s*:\s*")([^"]*)(")/gi, "$1[REDACTED]$3")
    .replace(/([?&](?:token|access_token|refresh_token|sig|signature|key|api_key|apikey|auth|sid|session)=)([^&#\s]+)/gi, "$1[REDACTED]")
    .replace(/\b(?:[0-9a-fA-F]{1,4}:){3,7}[0-9a-fA-F]{1,4}\b/g, "[IP]")
    .replace(/\b(?:\d{1,3}\.){3}\d{1,3}\b/g, "[IP]")
    .replace(/(?<![A-Za-z0-9_])[A-Za-z0-9_-]{32,}(?![A-Za-z0-9_])/g, "[TOKEN]");
}

const NAMED_HTML: Record<string, string> = {
  amp: "&", lt: "<", gt: ">", quot: '"', apos: "'", nbsp: " ", mdash: "—", ndash: "–", hellip: "…",
};

export function stripHtmlEntities(raw: string): string {
  const noTags = raw.replace(/<br\s*\/?>/gi, "\n").replace(/<\/p\s*>/gi, "\n\n").replace(/<[^>]+>/g, "");
  return noTags.replace(/&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);/g, (full, tok: string) => {
    if (tok.startsWith("#x") || tok.startsWith("#X")) {
      const code = Number.parseInt(tok.slice(2), 16);
      return Number.isFinite(code) ? String.fromCodePoint(code) : full;
    }
    if (tok.startsWith("#")) {
      const code = Number.parseInt(tok.slice(1), 10);
      return Number.isFinite(code) ? String.fromCodePoint(code) : full;
    }
    return NAMED_HTML[tok.toLowerCase()] ?? full;
  }).trim();
}

export function loadPreloadSettings(): PreloadSettings {
  try {
    const raw = localStorage.getItem(PRELOAD_STORAGE_KEY);
    if (!raw) return DEFAULT_PRELOAD_SETTINGS;
    const p = JSON.parse(raw) as Partial<PreloadSettings>;
    const count = Math.min(10, Math.max(1, Number(p.count ?? DEFAULT_PRELOAD_SETTINGS.count)));
    const capMb = (CACHE_CAP_PRESETS_MB as readonly number[]).includes(Number(p.capMb))
      ? (Number(p.capMb) as CacheCapMb)
      : DEFAULT_PRELOAD_SETTINGS.capMb;
    return {
      enabled: p.enabled !== false,
      count,
      capMb,
      postPlayPurgeSec: Number(p.postPlayPurgeSec ?? 15) || 15,
      miniLyricSizePx: Math.min(22, Math.max(12, Number(p.miniLyricSizePx ?? 15))),
    };
  } catch {
    return DEFAULT_PRELOAD_SETTINGS;
  }
}

export function savePreloadSettings(next: PreloadSettings): void {
  try {
    localStorage.setItem(PRELOAD_STORAGE_KEY, JSON.stringify(next));
  } catch {
    // Ignore storage quota errors in restricted WebViews.
  }
}

export function loadLibraryOrderState(): { sort: LibrarySortMode; pinnedIds: string[] } {
  try {
    const raw = localStorage.getItem(LIBRARY_ORDER_KEY);
    if (!raw) return { sort: "custom", pinnedIds: [] };
    const parsed = JSON.parse(raw) as { sort?: LibrarySortMode; pinnedIds?: string[] };
    return {
      sort: parsed.sort ?? "custom",
      pinnedIds: Array.isArray(parsed.pinnedIds) ? parsed.pinnedIds : [],
    };
  } catch {
    return { sort: "custom", pinnedIds: [] };
  }
}

export function saveLibraryOrderState(sort: LibrarySortMode, pinnedIds: string[]): void {
  try {
    localStorage.setItem(LIBRARY_ORDER_KEY, JSON.stringify({ sort, pinnedIds }));
  } catch {
    // Ignore storage quota errors.
  }
}

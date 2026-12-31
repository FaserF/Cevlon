# SPDX-License-Identifier: GPL-3.0-only
"""Clean-room playlist portability (Exportify RFC-4180 CSV, JSON, M3U reuse) and duplicate-aware merge planning."""

from __future__ import annotations

import csv
import io
import json
from typing import Any

from .queue_history import export_m3u, parse_m3u

UTF8_BOM = "\ufeff"
PLAYLIST_MERGE_CHUNK_SIZE = 100

EXPORTIFY_HEADERS: tuple[str, ...] = (
    "Track URI",
    "Track Name",
    "Album Name",
    "Artist Name(s)",
    "Release Date",
    "Duration (ms)",
    "Popularity",
    "Explicit",
    "Added By",
    "Added At",
)


def _first_non_empty(row: dict[str, str], *keys: str) -> str:
    lowered = {k.strip().lstrip(UTF8_BOM).lower(): (v or "").strip() for k, v in row.items() if k}
    for key in keys:
        val = lowered.get(key.lower(), "")
        if val:
            return val
    return ""


def _parse_int_safe(raw: str, default: int = 0) -> int:
    text = (raw or "").strip()
    if not text:
        return default
    try:
        return max(0, int(float(text)))
    except ValueError:
        return default


def _format_artists_field(track: dict[str, Any]) -> str:
    artists = track.get("artists")
    if isinstance(artists, list):
        names = [str(a.get("name") if isinstance(a, dict) else a).strip() for a in artists]
        cleaned = [n for n in names if n]
        if cleaned:
            return "; ".join(cleaned)
    raw = str(track.get("artist") or "").strip()
    if not raw:
        return ""
    if ";" in raw:
        return "; ".join(part.strip() for part in raw.split(";") if part.strip())
    return raw


def export_exportify_csv(tracks: list[dict[str, Any]]) -> str:
    """Format playlist tracks as UTF-8 BOM RFC-4180 CSV compatible with Exportify."""
    buf = io.StringIO()
    writer = csv.writer(buf, lineterminator="\r\n", quoting=csv.QUOTE_MINIMAL)
    writer.writerow(EXPORTIFY_HEADERS)
    for t in tracks:
        if not isinstance(t, dict):
            continue
        uri = str(t.get("uri") or t.get("stream_url") or t.get("url") or t.get("location") or t.get("id") or "").strip()
        title = str(t.get("title") or "").strip()
        if not uri and not title:
            continue
        dur_ms = t.get("duration_ms")
        if dur_ms is None:
            dur_s = t.get("duration_s") or t.get("duration_sec") or 0
            dur_ms = int(float(dur_s or 0) * 1000)
        writer.writerow(
            [
                uri,
                title,
                str(t.get("album") or "").strip(),
                _format_artists_field(t),
                str(t.get("release_date") or "").strip(),
                str(max(0, int(float(dur_ms or 0)))),
                str(t.get("popularity") or ""),
                "true" if t.get("explicit") else "false",
                str(t.get("added_by") or "").strip(),
                str(t.get("added_at") or "").strip(),
            ]
        )
    return UTF8_BOM + buf.getvalue()


def parse_exportify_csv(content: str) -> list[dict[str, Any]]:
    """Parse RFC-4180 CSV (BOM, quoted fields, escaped quotes, embedded commas/newlines, semicolon artists)."""
    text = (content or "").lstrip(UTF8_BOM)
    if not text.strip():
        return []
    reader = csv.DictReader(io.StringIO(text, newline=""))
    tracks: list[dict[str, Any]] = []
    for row in reader:
        if not row:
            continue
        uri = _first_non_empty(row, "Track URI", "uri", "id", "url", "stream_url", "location")
        title = _first_non_empty(row, "Track Name", "title", "name", "track")
        if not uri and not title:
            continue
        artist_raw = _first_non_empty(row, "Artist Name(s)", "artist", "artists", "artist name")
        artists = [part.strip() for part in artist_raw.split(";") if part.strip()] if artist_raw else []
        dur_ms_raw = _first_non_empty(row, "Duration (ms)", "duration_ms")
        dur_s_raw = _first_non_empty(row, "duration_s", "duration_sec", "duration")
        if dur_ms_raw:
            dur_ms = _parse_int_safe(dur_ms_raw)
            dur_s = round(dur_ms / 1000)
        else:
            dur_s = _parse_int_safe(dur_s_raw)
            dur_ms = dur_s * 1000
        tracks.append(
            {
                "id": uri or f"{', '.join(artists)}:{title}".strip(":"),
                "uri": uri,
                "title": title or uri,
                "artist": ", ".join(artists) if artists else "",
                "artists": artists,
                "album": _first_non_empty(row, "Album Name", "album"),
                "duration_ms": dur_ms,
                "duration_s": dur_s,
                "release_date": _first_non_empty(row, "Release Date", "release_date"),
                "explicit": _first_non_empty(row, "Explicit", "explicit").lower() in {"true", "1", "yes"},
            }
        )
    return tracks


def export_playlist_json(name: str, tracks: list[dict[str, Any]]) -> dict[str, Any]:
    """Return canonical portable JSON payload for a playlist."""
    normalized: list[dict[str, Any]] = []
    for t in tracks:
        if not isinstance(t, dict):
            continue
        title = str(t.get("title") or "").strip()
        tid = str(t.get("id") or t.get("uri") or t.get("stream_url") or t.get("url") or "").strip()
        if not title and not tid:
            continue
        dur_ms = t.get("duration_ms")
        if dur_ms is None:
            dur_ms = int(float(t.get("duration_s") or t.get("duration_sec") or 0) * 1000)
        normalized.append(
            {
                "id": tid,
                "uri": str(t.get("uri") or tid),
                "title": title or tid,
                "artist": str(t.get("artist") or _format_artists_field(t).replace("; ", ", ")),
                "album": str(t.get("album") or ""),
                "duration_ms": max(0, int(float(dur_ms or 0))),
                "duration_s": max(0, round(float(dur_ms or 0) / 1000)),
                "artwork": str(t.get("artwork") or ""),
            }
        )
    return {
        "schema_version": 1,
        "name": (name or "playlist").strip() or "playlist",
        "count": len(normalized),
        "tracks": normalized,
    }


def parse_playlist_json(payload: str | dict[str, Any] | list[Any]) -> tuple[str, list[dict[str, Any]]]:
    """Parse a playlist JSON string or decoded object into `(name, tracks)`."""
    if isinstance(payload, str):
        raw = json.loads(payload)
    else:
        raw = payload
    name = "Imported Playlist"
    items: list[Any]
    if isinstance(raw, list):
        items = raw
    elif isinstance(raw, dict):
        name = str(raw.get("name") or raw.get("title") or name).strip() or name
        candidate = raw.get("tracks") or raw.get("items") or []
        items = candidate if isinstance(candidate, list) else []
    else:
        raise ValueError("Unsupported playlist JSON shape")
    tracks: list[dict[str, Any]] = []
    for item in items:
        if not isinstance(item, dict):
            continue
        title = str(item.get("title") or item.get("name") or "").strip()
        tid = str(item.get("id") or item.get("uri") or item.get("url") or item.get("location") or "").strip()
        if not title and not tid:
            continue
        dur_ms = item.get("duration_ms")
        if dur_ms is None:
            dur_ms = int(float(item.get("duration_s") or item.get("duration_sec") or 0) * 1000)
        tracks.append(
            {
                "id": tid or title,
                "uri": str(item.get("uri") or tid),
                "title": title or tid,
                "artist": str(item.get("artist") or _format_artists_field(item).replace("; ", ", ")),
                "album": str(item.get("album") or ""),
                "duration_ms": max(0, int(float(dur_ms or 0))),
                "duration_s": max(0, round(float(dur_ms or 0) / 1000)),
                "artwork": str(item.get("artwork") or ""),
            }
        )
    return name, tracks


def plan_playlist_merge(existing_ids: list[str], incoming_ids: list[str]) -> dict[str, Any]:
    """Compute a duplicate-aware playlist add plan matching client chunking rules."""
    existing_norm = {str(x).strip() for x in existing_ids if str(x).strip()}
    all_items = [str(x).strip() for x in incoming_ids if str(x).strip()]
    fresh = [x for x in all_items if x not in existing_norm]
    dup_count = len(all_items) - len(fresh)
    return {
        "all": all_items,
        "fresh": fresh,
        "duplicate_count": dup_count,
        "has_duplicates": dup_count > 0,
        "all_duplicate": len(all_items) > 0 and len(fresh) == 0,
        "some_duplicate": len(fresh) > 0 and dup_count > 0,
        "chunk_size": PLAYLIST_MERGE_CHUNK_SIZE,
    }


__all__ = [
    "EXPORTIFY_HEADERS",
    "PLAYLIST_MERGE_CHUNK_SIZE",
    "UTF8_BOM",
    "export_exportify_csv",
    "export_m3u",
    "export_playlist_json",
    "parse_exportify_csv",
    "parse_m3u",
    "parse_playlist_json",
    "plan_playlist_merge",
]

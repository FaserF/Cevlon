# SPDX-License-Identifier: GPL-3.0-only
"""Lightweight InnerTube fallback resolver for YouTube video and YouTube Music audio."""

from __future__ import annotations

import logging
import re
import secrets
import string
import time
from typing import Any

import httpx

_LOGGER = logging.getLogger("media_hub.video_innertube")
_GOOGLEAPIS_BASE = "https://youtubei.googleapis.com/youtubei/v1"
_PLAYER_URL = f"{_GOOGLEAPIS_BASE}/player?prettyPrint=false"
_VISITOR_URL = f"{_GOOGLEAPIS_BASE}/visitor_id?prettyPrint=false"
_YTM_SEARCH_URL = "https://music.youtube.com/youtubei/v1/search?prettyPrint=false"
_SEARCH_URL = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false"
_VIDEO_ID_RE = re.compile(r"^[A-Za-z0-9_-]{11}$")
_ALNUM = string.ascii_letters + string.digits
_VISITOR_TTL_S = 1800.0
_VISITOR_CACHE: dict[str, tuple[str, float]] = {}

_VISIONOS_PROFILE: dict[str, Any] = {
    "name": "VISIONOS",
    "context": {
        "client": {
            "clientName": "VISIONOS",
            "clientVersion": "1.02",
            "deviceMake": "Apple",
            "deviceModel": "RealityDevice17,1",
            "osName": "visionOS",
            "osVersion": "2.3.1.22N900",
            "platform": "MOBILE",
            "hl": "en",
            "gl": "US",
        }
    },
    "ua": "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
}
_ANDROID_VR_PROFILE: dict[str, Any] = {
    "name": "ANDROID_VR",
    "context": {
        "client": {
            "clientName": "ANDROID_VR",
            "clientVersion": "1.62.27",
            "deviceMake": "Oculus",
            "deviceModel": "Quest 3",
            "osName": "Android",
            "osVersion": "12L",
            "platform": "MOBILE",
            "androidSdkVersion": 32,
            "hl": "en",
            "gl": "US",
        }
    },
    "ua": "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
}
_IOS_PROFILE: dict[str, Any] = {
    "name": "IOS",
    "context": {
        "client": {
            "clientName": "IOS",
            "clientVersion": "19.45.4",
            "deviceMake": "Apple",
            "deviceModel": "iPhone16,2",
            "osName": "iPhone",
            "osVersion": "18.1.0.22B83",
            "hl": "en",
            "gl": "US",
        }
    },
    "ua": "com.google.ios.youtube/19.45.4 (iPhone16,2; U; CPU iOS 18_1_0 like Mac OS X)",
}
_TV_EMBED_PROFILE: dict[str, Any] = {
    "name": "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
    "context": {
        "client": {
            "clientName": "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
            "clientVersion": "2.0",
            "hl": "en",
            "gl": "US",
        },
        "thirdParty": {"embedUrl": "https://www.youtube.com/"},
    },
    "ua": "Mozilla/5.0 (SMART-TV; Linux; Tizen 6.5) AppleWebKit/537.36 (KHTML, like Gecko) Version/6.5 TV Safari/537.36",
}
_WEB_EMBED_PROFILE: dict[str, Any] = {
    "name": "WEB_EMBEDDED_PLAYER",
    "context": {
        "client": {
            "clientName": "WEB_EMBEDDED_PLAYER",
            "clientVersion": "1.20250101.00.00",
            "hl": "en",
            "gl": "US",
        },
        "thirdParty": {"embedUrl": "https://www.youtube.com/"},
    },
    "ua": "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
}


def _extract_captions(data: dict[str, Any]) -> list[dict[str, Any]]:
    tracklist = ((data.get("captions") or {}).get("playerCaptionsTracklistRenderer") or {})
    tracks = tracklist.get("captionTracks") or []
    out: list[dict[str, Any]] = []
    for tr in tracks:
        if not isinstance(tr, dict):
            continue
        url = str(tr.get("baseUrl") or "").strip()
        if not url.startswith(("http://", "https://")):
            continue
        name_obj = tr.get("name") or {}
        label = str(name_obj.get("simpleText") or "") if isinstance(name_obj, dict) else ""
        if not label and isinstance(name_obj, dict):
            runs = name_obj.get("runs") or []
            label = "".join(str(r.get("text") or "") for r in runs if isinstance(r, dict))
        out.append({
            "url": url,
            "lang": str(tr.get("languageCode") or "").strip(),
            "label": label.strip() or str(tr.get("languageCode") or "Sub"),
            "is_auto": str(tr.get("kind") or "") == "asr",
        })
    return out


def _extract_storyboard_spec(data: dict[str, Any]) -> str:
    spec = (((data.get("storyboards") or {}).get("playerStoryboardSpecRenderer") or {}).get("spec"))
    return str(spec or "").strip()


async def fetch_youtube_suggestions(query: str, *, client: httpx.AsyncClient | None = None) -> list[str]:
    """Fetch live YouTube autocomplete suggestions safely."""
    clean = query.strip()
    if not clean:
        return []
    owns = client is None
    http = client or httpx.AsyncClient(timeout=4.0, follow_redirects=True)
    try:
        resp = await http.get(
            "https://suggestqueries.google.com/complete/search",
            params={"client": "youtube", "ds": "yt", "q": clean, "hl": "en"},
        )
        if resp.status_code != 200:
            return []
        text = resp.text.strip()
        if "(" in text and text.endswith(")"):
            import json
            raw = json.loads(text[text.index("(") + 1 : -1])
            if isinstance(raw, list) and len(raw) > 1 and isinstance(raw[1], list):
                return [str(item[0]) for item in raw[1] if isinstance(item, list) and item and isinstance(item[0], str)][:10]
    except (httpx.HTTPError, ValueError, TypeError) as exc:
        _LOGGER.debug("YouTube suggest failed: %s", exc)
    finally:
        if owns:
            await http.aclose()
    return []


def _nonce(length: int) -> str:
    return "".join(secrets.choice(_ALNUM) for _ in range(length))


async def _fetch_visitor_data(http: httpx.AsyncClient, profile: dict[str, Any]) -> str:
    name = str(profile["name"])
    now = time.monotonic()
    cached = _VISITOR_CACHE.get(name)
    if cached and cached[1] > now:
        return cached[0]
    try:
        resp = await http.post(
            _VISITOR_URL,
            json={"context": profile["context"]},
            headers={"User-Agent": str(profile["ua"]), "X-Goog-Api-Format-Version": "2"},
        )
        if resp.status_code == 200:
            vdata = str(((resp.json().get("responseContext") or {}).get("visitorData")) or "").strip()
            if vdata:
                _VISITOR_CACHE[name] = (vdata, now + _VISITOR_TTL_S)
                return vdata
    except (httpx.HTTPError, ValueError, TypeError) as exc:
        _LOGGER.debug("InnerTube visitor_id fetch failed for %s: %s", name, exc)
    return ""


def _mime_from_raw(raw_mime: str) -> str:
    return raw_mime.split(";", 1)[0].strip() if raw_mime else ""


def _parse_formats(
    streaming: dict[str, Any], *, audio_only: bool, max_height: int
) -> tuple[str, str, list[dict[str, Any]], list[dict[str, Any]]]:
    muxed = streaming.get("formats") or []
    adaptive = streaming.get("adaptiveFormats") or []
    videos: list[dict[str, Any]] = []
    audios: list[dict[str, Any]] = []
    for fmt in [*muxed, *adaptive]:
        if not isinstance(fmt, dict):
            continue
        url = str(fmt.get("url") or "").strip()
        if not url.startswith(("http://", "https://")):
            continue
        mime = _mime_from_raw(str(fmt.get("mimeType") or ""))
        height = int(fmt.get("height") or 0)
        bitrate_kbps = max(0, int(fmt.get("bitrate") or 0) // 1000)
        audio_track = fmt.get("audioTrack") if isinstance(fmt.get("audioTrack"), dict) else {}
        display_name = str(audio_track.get("displayName") or "").lower()
        audio_is_default = bool(audio_track.get("audioIsDefault", False))
        is_dubbed = "dubbed" in display_name or "auto-dubbed" in display_name
        entry = {
            "url": url,
            "mime_type": mime,
            "height": height,
            "bitrate_kbps": bitrate_kbps,
            "itag": int(fmt.get("itag") or 0),
            "is_muxed": bool(fmt.get("width") and fmt.get("audioQuality")),
            "is_audio_only": mime.startswith("audio/"),
            "audio_is_default": audio_is_default,
            "is_dubbed": is_dubbed,
        }
        if entry["is_audio_only"]:
            audios.append(entry)
        else:
            videos.append(entry)
    audios.sort(key=lambda f: (not f["is_dubbed"], f["audio_is_default"], f["bitrate_kbps"]), reverse=True)
    if audio_only:
        if audios:
            return str(audios[0]["url"]), str(audios[0]["mime_type"]), videos, audios
        return "", "", videos, audios
    hls_url = str(streaming.get("hlsManifestUrl") or "").strip()
    if hls_url.startswith(("http://", "https://")):
        return hls_url, "application/x-mpegURL", videos, audios
    muxed_ok = [v for v in videos if v["is_muxed"] and (v["height"] == 0 or v["height"] <= max_height)]
    if muxed_ok:
        muxed_ok.sort(key=lambda f: (f["height"], f["bitrate_kbps"]), reverse=True)
        return str(muxed_ok[0]["url"]), str(muxed_ok[0]["mime_type"]), videos, audios
    vid_ok = [v for v in videos if v["height"] == 0 or v["height"] <= max_height]
    if vid_ok:
        vid_ok.sort(key=lambda f: (f["height"], f["bitrate_kbps"]), reverse=True)
        return str(vid_ok[0]["url"]), str(vid_ok[0]["mime_type"]), videos, audios
    return "", "", videos, audios


async def resolve_video_innertube(
    video_id: str,
    *,
    audio_only: bool = False,
    max_height: int = 2160,
    client: httpx.AsyncClient | None = None,
) -> dict[str, Any] | None:
    """Resolve YouTube playback URL directly via InnerTube player API without external Piped."""
    clean_id = video_id.strip()
    if not _VIDEO_ID_RE.match(clean_id):
        return None
    owns_client = client is None
    http = client or httpx.AsyncClient(timeout=8.0, follow_redirects=True)
    profiles = (
        (_VISIONOS_PROFILE, _IOS_PROFILE, _ANDROID_VR_PROFILE)
        if audio_only
        else (_VISIONOS_PROFILE, _TV_EMBED_PROFILE, _WEB_EMBED_PROFILE, _IOS_PROFILE, _ANDROID_VR_PROFILE)
    )
    import os
    pot_token = os.environ.get("INNERTUBE_PO_TOKEN", "").strip()
    try:
        for profile in profiles:
            vdata = await _fetch_visitor_data(http, profile)
            client_ctx = dict(profile["context"]["client"])
            if vdata:
                client_ctx["visitorData"] = vdata
            payload = {
                "videoId": clean_id,
                "cpn": _nonce(16),
                "context": {"client": client_ctx},
                "contentCheckOk": True,
                "racyCheckOk": True,
            }
            if pot_token:
                payload["serviceIntegrityDimensions"] = {"poToken": pot_token}
            headers = {"User-Agent": str(profile["ua"]), "X-Goog-Api-Format-Version": "2"}
            if vdata:
                headers["X-Goog-Visitor-Id"] = vdata
            try:
                resp = await http.post(f"{_PLAYER_URL}&id={clean_id}&t={_nonce(12)}", json=payload, headers=headers)
                if resp.status_code != 200:
                    continue
                data = resp.json()
                if not isinstance(data, dict):
                    continue
                status = str((data.get("playabilityStatus") or {}).get("status") or "").upper()
                if status and status != "OK":
                    if status in {"LOGIN_REQUIRED", "UNPLAYABLE", "ERROR"}:
                        _VISITOR_CACHE.pop(str(profile["name"]), None)
                    continue
                streaming = data.get("streamingData") or {}
                if not isinstance(streaming, dict):
                    continue
                url, mime, videos, audios = _parse_formats(streaming, audio_only=audio_only, max_height=max_height)
                if not url:
                    continue
                details = data.get("videoDetails") or {}
                length_s = int(details.get("lengthSeconds") or 0)
                return {
                    "video_id": clean_id,
                    "url": url,
                    "mime_type": mime,
                    "headers": {"User-Agent": str(profile["ua"])},
                    "formats": videos,
                    "audio_tracks": audios,
                    "subtitles": _extract_captions(data),
                    "chapters": [],
                    "storyboard_spec": _extract_storyboard_spec(data),
                    "description": str(details.get("shortDescription") or "").strip(),
                    "title": str(details.get("title") or "").strip(),
                    "channel_name": str(details.get("author") or "").strip(),
                    "channel_id": str(details.get("channelId") or "").strip(),
                    "duration_ms": max(0, length_s * 1000),
                    "thumbnail_url": f"https://i.ytimg.com/vi/{clean_id}/hqdefault.jpg",
                    "is_live": bool(details.get("isLive", False)),
                    "source": f"innertube_{profile['name'].lower()}",
                }
            except (httpx.HTTPError, ValueError, TypeError) as exc:
                _LOGGER.debug("InnerTube %s failed for %s: %s", profile["name"], clean_id, exc)
    finally:
        if owns_client:
            await http.aclose()
    return None


def _collect_video_ids(node: Any, out: list[str], limit: int = 5) -> None:
    if len(out) >= limit:
        return
    if isinstance(node, dict):
        vid = node.get("videoId")
        if isinstance(vid, str) and _VIDEO_ID_RE.match(vid) and vid not in out:
            out.append(vid)
        for value in node.values():
            _collect_video_ids(value, out, limit)
    elif isinstance(node, list):
        for item in node:
            _collect_video_ids(item, out, limit)


async def search_audio_innertube(
    query: str,
    *,
    client: httpx.AsyncClient | None = None,
) -> dict[str, Any] | None:
    """Search YouTube Music (`WEB_REMIX`) then YouTube (`WEB`) and resolve first playable audio."""
    q = query.strip()
    if not q:
        return None
    owns_client = client is None
    http = client or httpx.AsyncClient(timeout=8.0, follow_redirects=True)
    try:
        candidates: list[str] = []
        for url, ctx in (
            (_YTM_SEARCH_URL, {"client": {"clientName": "WEB_REMIX", "clientVersion": "1.20251013.03.00", "hl": "en", "gl": "US"}}),
            (_SEARCH_URL, {"client": {"clientName": "WEB", "clientVersion": "2.20250101.00.00", "hl": "en", "gl": "US"}}),
        ):
            try:
                resp = await http.post(url, json={"query": q, "context": ctx})
                if resp.status_code == 200:
                    _collect_video_ids(resp.json(), candidates, limit=5)
            except (httpx.HTTPError, ValueError, TypeError) as exc:
                _LOGGER.debug("InnerTube search %s failed for '%s': %s", url, q, exc)
            if len(candidates) >= 5:
                break
        for vid in candidates[:5]:
            resolved = await resolve_video_innertube(vid, audio_only=True, client=http)
            if resolved and resolved.get("url"):
                return resolved
        return None
    finally:
        if owns_client:
            await http.aclose()

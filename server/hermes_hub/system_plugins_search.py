# SPDX-License-Identifier: GPL-3.0-only
"""Universal search indexing and live weather refresh helpers for Cevlon core_system plugins."""

from __future__ import annotations

import logging
import os
import re
import time
from pathlib import Path
from typing import Any

import aiohttp

from .system_plugins_services import read_json_if_exists

log = logging.getLogger("hub.system_plugins_search")

_SEARCH_CACHE: dict[str, list[dict[str, Any]]] = {}
_OPEN_METEO_CONDITIONS: dict[int, str] = {
    0: "sunny",
    1: "partlycloudy",
    2: "partlycloudy",
    3: "cloudy",
    45: "fog",
    48: "fog",
    51: "rainy",
    53: "rainy",
    55: "rainy",
    61: "rainy",
    63: "rainy",
    65: "pouring",
    71: "snowy",
    73: "snowy",
    75: "snowy",
    80: "rainy",
    81: "rainy",
    82: "pouring",
    95: "lightning-rainy",
}


def _data_dir() -> Path:
    return Path(os.environ.get("DATA_DIR", "/data"))


def _repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


def _build_search_index(store: dict[str, Any]) -> list[dict[str, Any]]:
    root = _repo_root()
    data_dir = _data_dir()
    items: list[dict[str, Any]] = []

    subapps = read_json_if_exists(root / "server" / "subapps_catalog.json")
    for app in (subapps.get("apps") if isinstance(subapps, dict) else []) or []:
        if isinstance(app, dict) and app.get("id"):
            items.append(
                {
                    "id": f"app:{app['id']}",
                    "title": str(app.get("title") or app["id"]),
                    "subtitle": str(app.get("subtitle") or ""),
                    "category": str(app.get("category") or "app"),
                    "source": "apps",
                    "route": app.get("webRoute"),
                }
            )

    repo = read_json_if_exists(root / "plugins" / "repository.json")
    for plugin in (repo.get("plugins") if isinstance(repo, dict) else []) or []:
        if isinstance(plugin, dict) and plugin.get("slug"):
            items.append(
                {
                    "id": f"plugin:{plugin['slug']}",
                    "title": str(plugin.get("name") or plugin["slug"]),
                    "subtitle": str(plugin.get("description") or ""),
                    "category": str(plugin.get("category") or "plugin"),
                    "source": "plugins",
                }
            )

    for fname in ("learned_routines.json", "routines.json"):
        raw = read_json_if_exists(data_dir / fname)
        entries = raw.get("routines") if isinstance(raw, dict) else raw
        for rt in entries if isinstance(entries, list) else []:
            if isinstance(rt, dict):
                rid = str(rt.get("id") or rt.get("routine_id") or rt.get("name") or "")
                title = str(rt.get("name") or rt.get("title") or rid)
                if title:
                    items.append(
                        {
                            "id": f"routine:{rid or title}",
                            "title": title,
                            "subtitle": str(rt.get("description") or rt.get("trigger") or ""),
                            "category": "routine",
                            "source": "routines",
                        }
                    )

    bm_raw = read_json_if_exists(data_dir / "music_bookmarks.json")
    for bm in (bm_raw.get("bookmarks") if isinstance(bm_raw, dict) else []) or []:
        if isinstance(bm, dict) and bm.get("title"):
            items.append(
                {
                    "id": f"bookmark:{bm.get('id') or bm['title']}",
                    "title": str(bm["title"]),
                    "subtitle": str(bm.get("note") or bm.get("track_id") or ""),
                    "category": "bookmark",
                    "source": "bookmarks",
                }
            )
    for fav in store.get("radio_favorites") or []:
        if isinstance(fav, dict) and fav.get("name"):
            items.append(
                {
                    "id": f"bookmark:radio:{fav.get('station_id') or fav['name']}",
                    "title": str(fav["name"]),
                    "subtitle": str(fav.get("stream_url") or ""),
                    "category": "radio",
                    "source": "bookmarks",
                }
            )
    return items


def reindex_universal_search(store: dict[str, Any]) -> list[dict[str, Any]]:
    """Rebuild and cache the universal search index for the current DATA_DIR."""
    key = str(_data_dir())
    index = _build_search_index(store)
    _SEARCH_CACHE[key] = index
    return index


def query_universal_search(store: dict[str, Any], query: str, *, limit: int = 25) -> list[dict[str, Any]]:
    """Score indexed apps, plugins, routines, and bookmarks against query tokens."""
    key = str(_data_dir())
    index = _SEARCH_CACHE.get(key) or reindex_universal_search(store)
    tokens = [t for t in re.split(r"\s+", query.strip().lower()) if t]
    if not tokens:
        return []
    scored: list[dict[str, Any]] = []
    for entry in index:
        title_l = entry["title"].lower()
        id_l = entry["id"].lower()
        sub_l = entry["subtitle"].lower()
        cat_l = entry["category"].lower()
        score = 0
        matched_all = True
        for tok in tokens:
            if tok == title_l or id_l.endswith(f":{tok}"):
                score += 10
            elif title_l.startswith(tok):
                score += 6
            elif tok in title_l:
                score += 4
            elif tok in id_l or tok in cat_l:
                score += 2
            elif tok in sub_l:
                score += 1
            else:
                matched_all = False
                break
        if matched_all and score > 0:
            scored.append({**entry, "score": score})
    scored.sort(key=lambda r: (-int(r["score"]), r["title"].lower()))
    return scored[: max(1, min(100, limit))]


async def refresh_weather_live(weather: dict[str, Any], body: dict[str, Any]) -> tuple[bool, str, dict[str, Any]]:
    """Fetch live weather from Open-Meteo (coords) or HA ``weather.*`` state."""
    updated = dict(weather)
    raw_lat = body.get("latitude", body.get("lat", updated.get("latitude", os.getenv("WEATHER_LAT"))))
    raw_lon = body.get("longitude", body.get("lon", updated.get("longitude", os.getenv("WEATHER_LON"))))
    lat = lon = None
    try:
        if raw_lat not in (None, "") and raw_lon not in (None, ""):
            lat = float(raw_lat)
            lon = float(raw_lon)
    except (TypeError, ValueError):
        lat = lon = None

    timeout = aiohttp.ClientTimeout(total=8.0)
    if lat is not None and lon is not None:
        url = (
            f"https://api.open-meteo.com/v1/forecast?latitude={lat}&longitude={lon}"
            "&current=temperature_2m,relative_humidity_2m,weather_code"
        )
        try:
            async with aiohttp.ClientSession(timeout=timeout) as session, session.get(url) as resp:
                if resp.status == 200:
                    data = await resp.json()
                    cur = data.get("current") if isinstance(data, dict) else {}
                    if isinstance(cur, dict):
                        code = int(cur.get("weather_code") or 0)
                        updated.update(
                            {
                                "latitude": lat,
                                "longitude": lon,
                                "temperature_c": cur.get("temperature_2m"),
                                "humidity_pct": cur.get("relative_humidity_2m"),
                                "condition": _OPEN_METEO_CONDITIONS.get(code, "unknown"),
                                "source": "open-meteo",
                                "last_refresh": time.time(),
                            }
                        )
                        return True, "ok", updated
                return False, f"http_{resp.status}", updated
        except (aiohttp.ClientError, TimeoutError, ValueError) as exc:
            log.warning("Open-Meteo weather refresh failed: %s", exc)
            return False, "error", updated

    ha_url = (os.getenv("HA_INTERNAL_URL") or os.getenv("HASS_URL") or "").strip().rstrip("/")
    ha_token = (os.getenv("HASS_TOKEN") or os.getenv("HA_TOKEN") or os.getenv("HOME_ASSISTANT_TOKEN") or "").strip()
    if ha_url and ha_token:
        import re

        raw_entity = str(body.get("entity_id") or updated.get("entity_id") or "weather.home").strip()
        entity_id = raw_entity if re.fullmatch(r"weather\.[a-z0-9_]+", raw_entity) else "weather.home"
        headers = {"Authorization": f"Bearer {ha_token}"}
        try:
            async with aiohttp.ClientSession(timeout=timeout) as session:
                async with session.get(f"{ha_url}/api/states/{entity_id}", headers=headers) as resp:
                    if resp.status == 200:
                        st = await resp.json()
                    else:
                        async with session.get(f"{ha_url}/api/states", headers=headers) as all_resp:
                            if all_resp.status != 200:
                                return False, f"ha_http_{all_resp.status}", updated
                            states = await all_resp.json()
                            st = next(
                                (
                                    s
                                    for s in states
                                    if isinstance(s, dict) and str(s.get("entity_id", "")).startswith("weather.")
                                ),
                                None,
                            )
                if isinstance(st, dict):
                    attrs = st.get("attributes") if isinstance(st.get("attributes"), dict) else {}
                    updated.update(
                        {
                            "entity_id": st.get("entity_id", entity_id),
                            "condition": str(st.get("state") or "unknown"),
                            "temperature_c": attrs.get("temperature"),
                            "humidity_pct": attrs.get("humidity"),
                            "source": "homeassistant",
                            "last_refresh": time.time(),
                        }
                    )
                    return True, "ok", updated
        except (aiohttp.ClientError, TimeoutError, ValueError) as exc:
            log.warning("Home Assistant weather refresh failed: %s", exc)
            return False, "error", updated

    return False, "unconfigured", updated


def read_universal_search_plugin_state(store: dict[str, Any], plugins_dir: Path) -> dict[str, Any]:
    """Build HA-style `universal-search` system plugin state via `faserf_search_core.SearchPluginRegistry`."""
    import sys as _sys

    local_core = Path(__file__).resolve().parents[3] / "repo-template" / "packages" / "faserf-search-core" / "src"
    if local_core.is_dir() and str(local_core) not in _sys.path:
        _sys.path.insert(0, str(local_core))
    from faserf_search_core import SearchPluginExtension, SearchPluginRegistry  # type: ignore[import-not-found]

    disabled = {str(s).strip().lower() for s in (store.get("search_disabled_providers") or [])}
    reg = SearchPluginRegistry(disabled_slugs=disabled)
    reg.discover_from_plugins_dir(plugins_dir)
    for ext_dict in store.get("search_dynamic_providers") or []:
        if isinstance(ext_dict, dict) and ext_dict.get("plugin_slug"):
            reg.register(
                SearchPluginExtension(
                    plugin_slug=str(ext_dict["plugin_slug"]),
                    display_name=str(ext_dict.get("display_name") or ext_dict["plugin_slug"]),
                    priority=int(ext_dict.get("priority") or 50),
                    scopes=[str(s) for s in (ext_dict.get("scopes") or [])],
                    synonyms=ext_dict.get("synonyms") if isinstance(ext_dict.get("synonyms"), dict) else {},
                )
            )
    state = reg.serialize_state()
    return {
        "slug": "universal-search",
        "entities": {
            "sensor.cevlon_search_providers": state["active_slugs"] or ["apps", "plugins", "media", "settings", "smart_home"],
            "sensor.cevlon_search_indexed_items": len(reindex_universal_search(store)),
        },
        "providers": state["extensions"],
        "disabled_providers": state["disabled_slugs"],
        "synonyms": state["synonyms"],
    }

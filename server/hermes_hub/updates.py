"""Universal OTA release checker & optional plugin catalog across Windows, Android, Android TV, and Web/PWA."""

from __future__ import annotations

import glob
import json
import logging
import os
from typing import Any

from faserf_addon_sdk import ETagReleaseCache
from faserf_update_core.version import is_newer as _sdk_is_newer

from server.common.http_pool import get_http_client

log = logging.getLogger("hub.updates")

CACHE_TTL_SEC = 300.0
_RELEASE_ETAG_CACHE = ETagReleaseCache(
    ttl_seconds=CACHE_TTL_SEC,
    force_cooldown_seconds=60.0,
    timeout_seconds=6.0,
    user_agent="Cevlon-Updater",
)
SERVER_DIR = os.path.dirname(os.path.dirname(__file__))
REPO_ROOT = os.path.dirname(SERVER_DIR)
PLUGINS_DIR = os.path.join(SERVER_DIR, "plugins")
MONO_PLUGINS_DIR = os.path.join(REPO_ROOT, "plugins")


def _is_newer_version(candidate: str, current: str) -> bool:
    """Return True strictly when candidate SemVer is newer than current."""
    return bool(_sdk_is_newer(candidate, current))


def _pick_asset(assets: list[dict[str, Any]], platform: str) -> dict[str, Any] | None:
    plat = platform.lower()
    apks = [
        a
        for a in assets
        if "plugin-" not in str(a.get("name") or "").lower() and str(a.get("name") or "").lower().endswith(".apk")
    ]
    if plat in ("android-tv", "androidtv"):
        for asset in apks:
            if "tv" in str(asset.get("name") or "").lower():
                return asset
        for asset in apks:
            if "android" in str(asset.get("name") or "").lower():
                return asset
        return apks[0] if apks else None
    if plat == "android":
        for asset in apks:
            name = str(asset.get("name") or "").lower()
            if "android" in name or "tv" not in name:
                return asset
        return apks[0] if apks else None
    for asset in assets:
        name = str(asset.get("name") or "").lower()
        if "plugin-" in name:
            continue
        if (
            plat == "windows"
            and "hub" not in name
            and (name.endswith(".exe") or name.endswith(".zip") or "windows" in name)
        ):
            return asset
    return None


def _pick_plugin_asset(assets: list[dict[str, Any]], plugin_id: str, platform: str) -> dict[str, Any] | None:
    pid = plugin_id.lower()
    plat = platform.lower()
    universal_match: dict[str, Any] | None = None
    for asset in assets:
        name = str(asset.get("name") or "").lower()
        if f"plugin-{pid}" not in name or not name.endswith(".zip"):
            continue
        if plat and plat in name:
            return asset
        if "universal" in name and universal_match is None:
            universal_match = asset
    return universal_match


async def _fetch_releases(repo: str) -> list[dict[str, Any]]:
    url = f"https://api.github.com/repos/{repo}/releases?per_page=50"
    headers = {"Accept": "application/vnd.github.v3+json"}
    gh_tok = os.getenv("GITHUB_TOKEN", "").strip()
    if gh_tok:
        headers["Authorization"] = f"Bearer {gh_tok}"
    try:
        client = await get_http_client()
        data = await _RELEASE_ETAG_CACHE.fetch_json(client, url, headers=headers)
        if isinstance(data, list):
            return data
    except Exception as exc:  # noqa: BLE001
        log.debug("GitHub release check skipped: %s", exc)
    return []


def _parse_simple_yaml_scalars(path: str) -> dict[str, str]:
    out: dict[str, str] = {}
    with open(path, encoding="utf-8") as f:
        for line in f:
            if not line or line.startswith((" ", "\t", "#")) or ":" not in line:
                continue
            k, v = line.split(":", 1)
            key = k.strip()
            val = v.strip().strip('"').strip("'")
            if key and val and not val.startswith(("[", "{", "|", ">")):
                out[key] = val
    return out


def load_local_plugin_manifests() -> list[dict[str, Any]]:
    """Discover plugins from server/plugins/*/plugin.manifest.json and monorepo plugins/repository.json."""
    manifests: list[dict[str, Any]] = []
    seen_ids: set[str] = set()
    pattern = os.path.join(PLUGINS_DIR, "*", "plugin.manifest.json")
    for path in sorted(glob.glob(pattern)):
        try:
            with open(path, encoding="utf-8") as f:
                raw = json.load(f)
                if isinstance(raw, dict) and raw.get("id"):
                    pid = str(raw["id"]).strip().lower()
                    seen_ids.add(pid)
                    manifests.append(raw)
        except (OSError, ValueError) as exc:
            log.warning("Failed reading plugin manifest %s: %s", path, exc)

    repo_index = os.path.join(MONO_PLUGINS_DIR, "repository.json")
    if os.path.isfile(repo_index):
        try:
            with open(repo_index, encoding="utf-8") as f:
                index = json.load(f)
            for item in index.get("plugins") or [] if isinstance(index, dict) else []:
                if not isinstance(item, dict):
                    continue
                slug = str(item.get("slug") or item.get("id") or "").strip().lower()
                if not slug or slug in seen_ids:
                    continue
                cfg_path = os.path.join(MONO_PLUGINS_DIR, slug, "config.yaml")
                meta = _parse_simple_yaml_scalars(cfg_path) if os.path.isfile(cfg_path) else {}
                manifests.append(
                    {
                        "id": slug,
                        "slug": slug,
                        "name": str(item.get("name") or meta.get("name") or slug),
                        "version": str(item.get("version") or meta.get("version") or "1.0.0"),
                        "description": str(item.get("description") or meta.get("description") or ""),
                        "builtin": bool(item.get("builtin", True)),
                        "removable": bool(item.get("removable", False)),
                        "engine": str(meta.get("engine") or f"native:{slug}"),
                        "platforms": item.get("platforms") or ["universal"],
                        "url": str(item.get("url") or meta.get("url") or ""),
                    }
                )
                seen_ids.add(slug)
        except (OSError, ValueError) as exc:
            log.warning("Failed reading monorepo plugin repository %s: %s", repo_index, exc)
    return manifests

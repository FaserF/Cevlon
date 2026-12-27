# SPDX-License-Identifier: GPL-3.0-only
"""Native NexScore game discovery, deals, wishlist & optional env-gated Prowlarr/SABnzbd requests.

Zero hardcoded credentials and zero GameVault coupling. Prowlarr/SABnzbd release lookup
activates strictly when PROWLARR_API_KEY / SABNZBD_API_KEY are set in the environment.
"""

from __future__ import annotations

import json
import logging
import os
import tempfile
import time
from pathlib import Path
from typing import Any

import aiohttp
from fastapi import APIRouter, Depends, Request
from fastapi.responses import JSONResponse

from .core import get_nexscore_data_dir, is_nexscore_enabled

_LOGGER = logging.getLogger("nexscore.discover")


def _load_json_list(path: Path | None) -> list[dict[str, Any]]:
    if path is None or not path.exists():
        return []
    try:
        raw = json.loads(path.read_text(encoding="utf-8"))
        return raw if isinstance(raw, list) else []
    except (OSError, ValueError):  # fmt: skip
        return []


def _atomic_write_json_list(path: Path | None, items: list[dict[str, Any]]) -> None:
    if path is None:
        return
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(dir=str(path.parent), suffix=".tmp")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as fh:
            json.dump(items[:200], fh, indent=2, ensure_ascii=False)
        os.replace(tmp_name, path)
    except OSError:
        try:
            os.unlink(tmp_name)
        except OSError as cleanup_exc:
            _LOGGER.debug("Failed removing temp file %s: %s", tmp_name, cleanup_exc)
        raise


OPENSOURCE_ANDROID_GAMES: tuple[dict[str, Any], ...] = (
    {
        "id": "org.lichess.mobileapp",
        "title": "Lichess",
        "platform": "Android",
        "source": "fdroid",
        "free": True,
        "url": "https://lichess.org",
    },
    {
        "id": "com.shatteredpixel.shatteredpixeldungeon",
        "title": "Shattered Pixel Dungeon",
        "platform": "Android",
        "source": "fdroid",
        "free": True,
        "url": "https://shatteredpixel.com",
    },
    {
        "id": "org.supertuxkart.stk",
        "title": "SuperTuxKart",
        "platform": "Android/PC",
        "source": "github",
        "free": True,
        "url": "https://supertuxkart.net",
    },
    {
        "id": "com.unciv.app",
        "title": "Unciv",
        "platform": "Android/PC",
        "source": "fdroid",
        "free": True,
        "url": "https://github.com/yairm210/Unciv",
    },
    {
        "id": "io.anuke.mindustry",
        "title": "Mindustry",
        "platform": "Android/PC",
        "source": "github",
        "free": True,
        "url": "https://mindustrygame.github.io",
    },
    {
        "id": "name.boyle.chris.sgtpuzzles",
        "title": "Simon Tatham's Puzzles",
        "platform": "Android",
        "source": "fdroid",
        "free": True,
        "url": "https://chris.boyle.name/projects/android-puzzles/",
    },
)


def _indexer_config() -> tuple[str, str, str, str]:
    return (
        os.getenv("PROWLARR_INTERNAL_URL", "").strip().rstrip("/"),
        os.getenv("PROWLARR_API_KEY", "").strip(),
        os.getenv("SABNZBD_INTERNAL_URL", "").strip().rstrip("/"),
        os.getenv("SABNZBD_API_KEY", "").strip(),
    )


def _is_indexer_enabled() -> bool:
    p_url, p_key, s_url, s_key = _indexer_config()
    return bool((p_url and p_key) or (s_url and s_key))


def build_discover_router(state: Any = None, auth_deps: list[Any] | None = None) -> APIRouter:
    router = APIRouter(prefix="/discover", tags=["nexscore-discover"])
    deps = auth_deps or [Depends(lambda: None)]
    data_dir = get_nexscore_data_dir(state) if getattr(state, "data_dir", None) is not None else None
    wishlist_path = (data_dir / "discover_wishlist.json") if data_dir is not None else None
    requests_path = (data_dir / "discover_requests.json") if data_dir is not None else None

    def _gate() -> JSONResponse | None:
        if not is_nexscore_enabled(state):
            return JSONResponse({"error": "nexscore_disabled"}, status_code=503)
        return None

    def _load_list(path: Any) -> list[dict[str, Any]]:
        return _load_json_list(path)

    def _save_list(path: Any, items: list[dict[str, Any]]) -> None:
        _atomic_write_json_list(path, items)

    @router.get("/status", dependencies=deps)
    async def discover_status() -> dict[str, Any]:
        return {
            "ok": True,
            "indexer_requests_enabled": _is_indexer_enabled(),
            "opensource_count": len(OPENSOURCE_ANDROID_GAMES),
        }

    @router.get("/trending", dependencies=deps)
    async def trending(category: str = "top_sellers") -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        cat = category.strip().lower()
        steam_items: list[dict[str, Any]] = []
        url = "https://store.steampowered.com/api/featuredcategories?cc=DE&l=english"
        try:
            async with aiohttp.ClientSession() as session:
                async with session.get(url, timeout=aiohttp.ClientTimeout(total=6)) as resp:
                    if resp.status == 200:
                        data = await resp.json()
                        bucket = data.get(cat) or data.get("top_sellers") or {}
                        for it in (bucket.get("items") or [])[:20]:
                            price = it.get("final_price")
                            steam_items.append(
                                {
                                    "id": str(it.get("id")),
                                    "title": it.get("name"),
                                    "platform": "PC",
                                    "price": round(price / 100.0, 2)
                                    if isinstance(price, (int, float)) and price > 0
                                    else 0.0,
                                    "currency": it.get("currency", "EUR"),
                                    "discount_percent": int(it.get("discount_percent") or 0),
                                    "cover_url": it.get("header_image") or it.get("large_capsule_image") or "",
                                    "source": "steam",
                                }
                            )
        except Exception as exc:
            _LOGGER.warning("Steam trending lookup unavailable: %s", exc)
        return {
            "ok": True,
            "category": cat,
            "indexer_requests_enabled": _is_indexer_enabled(),
            "results": steam_items,
            "opensource_android": list(OPENSOURCE_ANDROID_GAMES),
        }

    @router.get("/search", dependencies=deps)
    async def search(q: str = "") -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        needle = q.strip()
        if not needle:
            return {"ok": True, "results": list(OPENSOURCE_ANDROID_GAMES)}
        results = [g for g in OPENSOURCE_ANDROID_GAMES if needle.lower() in g["title"].lower()]
        url = f"https://store.steampowered.com/api/storesearch/?term={aiohttp.helpers.quote(needle)}&l=english&cc=DE"
        try:
            async with aiohttp.ClientSession() as session:
                async with session.get(url, timeout=aiohttp.ClientTimeout(total=6)) as resp:
                    if resp.status == 200:
                        data = await resp.json()
                        for it in (data.get("items") or [])[:20]:
                            price_obj = it.get("price") or {}
                            final = price_obj.get("final")
                            results.append(
                                {
                                    "id": str(it.get("id")),
                                    "title": it.get("name"),
                                    "platform": "PC",
                                    "price": round(final / 100.0, 2)
                                    if isinstance(final, (int, float)) and final > 0
                                    else 0.0,
                                    "currency": price_obj.get("currency", "EUR"),
                                    "cover_url": str(it.get("tiny_image") or "").replace(
                                        "capsule_sm_120.jpg", "header.jpg"
                                    ),
                                    "source": "steam",
                                }
                            )
        except Exception as exc:
            _LOGGER.warning("Steam search failed for %r: %s", needle, exc)
        return {"ok": True, "results": results}

    @router.get("/wishlist", dependencies=deps)
    async def list_wishlist() -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        return {"ok": True, "items": _load_list(wishlist_path)}

    @router.post("/wishlist", dependencies=deps)
    async def add_wishlist(request: Request) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        try:
            body = await request.json()
        except ValueError:
            return JSONResponse({"error": "invalid_json"}, status_code=400)
        title = str(body.get("title") or "").strip()
        if not title:
            return JSONResponse({"error": "missing_title"}, status_code=400)
        items = _load_list(wishlist_path)
        entry = {
            "id": str(body.get("id") or f"wish_{int(time.time() * 1000)}"),
            "title": title,
            "platform": str(body.get("platform") or "PC"),
            "cover_url": str(body.get("cover_url") or ""),
            "added_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        }
        items = [x for x in items if x.get("id") != entry["id"]]
        items.insert(0, entry)
        _save_list(wishlist_path, items)
        return {"ok": True, "item": entry}

    @router.delete("/wishlist/{item_id}", dependencies=deps)
    async def delete_wishlist(item_id: str) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        items = _load_list(wishlist_path)
        kept = [x for x in items if str(x.get("id")) != item_id]
        _save_list(wishlist_path, kept)
        return {"ok": True, "deleted": item_id, "remaining": len(kept)}

    @router.get("/releases", dependencies=deps)
    async def lookup_releases(q: str = "", platform: str = "pc") -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        p_url, p_key, _, _ = _indexer_config()
        if not (p_url and p_key):
            return JSONResponse({"error": "indexer_not_configured", "releases": []}, status_code=503)
        if not q.strip():
            return {"ok": True, "releases": []}
        cats = "&categories=4050&categories=4020" if platform.lower() == "pc" else "&categories=1080&categories=1000"
        url = f"{p_url}/api/v1/search?query={aiohttp.helpers.quote(q.strip())}{cats}&type=search"
        try:
            async with aiohttp.ClientSession() as session:
                async with session.get(
                    url, headers={"X-Api-Key": p_key}, timeout=aiohttp.ClientTimeout(total=10)
                ) as resp:
                    if resp.status != 200:
                        return JSONResponse({"error": f"prowlarr_http_{resp.status}"}, status_code=502)
                    raw = await resp.json()
                    releases = [
                        {
                            "guid": r.get("guid"),
                            "title": r.get("title"),
                            "size_gb": round(float(r.get("size") or 0) / (1024**3), 2),
                            "indexer": r.get("indexer"),
                            "download_url": r.get("downloadUrl"),
                        }
                        for r in (raw or [])[:15]
                    ]
                    return {"ok": True, "releases": releases}
        except Exception as exc:
            _LOGGER.warning("Prowlarr release lookup failed: %s", exc)
            return JSONResponse({"error": "prowlarr_unreachable"}, status_code=502)

    @router.post("/request", dependencies=deps)
    async def submit_request(request: Request) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        if not _is_indexer_enabled():
            return JSONResponse({"error": "indexer_not_configured"}, status_code=503)
        try:
            body = await request.json()
        except ValueError:
            return JSONResponse({"error": "invalid_json"}, status_code=400)
        title = str(body.get("title") or "").strip()
        if not title:
            return JSONResponse({"error": "missing_title"}, status_code=400)
        platform = str(body.get("platform") or "pc").lower()
        download_url = str(body.get("download_url") or "").strip()
        _, _, s_url, s_key = _indexer_config()
        dispatched = False
        status_text = "queued_pending_release"
        if download_url and s_url and s_key:
            cat = "switch" if platform == "switch" else "games"
            try:
                async with aiohttp.ClientSession() as session:
                    params = {"mode": "addurl", "name": download_url, "cat": cat, "apikey": s_key, "output": "json"}
                    async with session.get(
                        f"{s_url}/api", params=params, timeout=aiohttp.ClientTimeout(total=10)
                    ) as resp:
                        if resp.status == 200 and (await resp.json()).get("status"):
                            dispatched = True
                            status_text = "dispatched_sabnzbd"
            except Exception as exc:
                _LOGGER.warning("SABnzbd dispatch failed: %s", exc)
        entry = {
            "id": f"req_{int(time.time() * 1000)}",
            "title": title,
            "platform": platform.upper(),
            "dispatched": dispatched,
            "status": status_text,
            "requested_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        }
        items = _load_list(requests_path)
        items.insert(0, entry)
        _save_list(requests_path, items)
        return {"ok": True, "request": entry}

    @router.get("/requests", dependencies=deps)
    async def list_requests() -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        return {"ok": True, "requests": _load_list(requests_path)}

    @router.delete("/requests/{req_id}", dependencies=deps)
    async def delete_request(req_id: str) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        items = _load_list(requests_path)
        kept = [x for x in items if str(x.get("id")) != req_id]
        _save_list(requests_path, kept)
        return {"ok": True, "deleted": req_id, "remaining": len(kept)}

    return router

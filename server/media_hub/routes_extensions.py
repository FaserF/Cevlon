# SPDX-License-Identifier: GPL-3.0-only
"""Pure helper utilities for audio/extension manifest metadata and safe ZIP downloads."""

from __future__ import annotations

import asyncio
import ipaddress
import json
import socket
from typing import Any
from urllib.parse import urlparse

import httpx
from fastapi import HTTPException


def _normalize_schema_field(raw: dict[str, Any], idx: int) -> dict[str, Any]:
    key = str(raw.get("key") or raw.get("name") or f"opt_{idx}")
    label = str(raw.get("label") or raw.get("title") or raw.get("name") or key)
    field_type = str(raw.get("type") or "text").lower()
    choices = raw.get("choices") or raw.get("options") or []
    return {
        "key": key,
        "label": label,
        "title": label,
        "type": field_type,
        "description": str(raw.get("description") or raw.get("subtitle") or ""),
        "default": raw.get("default"),
        "placeholder": str(raw.get("placeholder") or ""),
        "choices": choices if isinstance(choices, list) else [],
        "min": raw.get("min"),
        "max": raw.get("max"),
        "step": raw.get("step"),
    }


_MANIFEST_META_CACHE: dict[str, tuple[int, dict[str, Any]]] = {}


def _read_ext_manifest_meta(ext: Any) -> dict[str, Any]:
    raw: dict[str, Any] = {}
    manifest_path = ext.directory / "manifest.json"
    cache_key = str(manifest_path)
    mtime_ns = -1
    if manifest_path.is_file():
        try:
            mtime_ns = manifest_path.stat().st_mtime_ns
            cached = _MANIFEST_META_CACHE.get(cache_key)
            if cached and cached[0] == mtime_ns:
                return cached[1]
            loaded = json.loads(manifest_path.read_text(encoding="utf-8"))
            if isinstance(loaded, dict):
                raw = loaded
        except (OSError, ValueError):
            raw = {}
    schema_raw = raw.get("settings") if isinstance(raw.get("settings"), list) else []
    schema = [_normalize_schema_field(x, i) for i, x in enumerate(schema_raw) if isinstance(x, dict)]
    icon_name = str(raw.get("icon") or "icon.png").strip().lstrip("/")
    icon_path = ext.directory / icon_name if icon_name and ".." not in icon_name else None
    has_icon = bool(icon_path and icon_path.is_file())
    perms_raw = raw.get("permissions") or raw.get("network") or getattr(ext.manifest, "network_hosts", []) or []
    perms = [str(p) for p in perms_raw] if isinstance(perms_raw, list) else []
    homepage = str(raw.get("homepage") or raw.get("repository") or raw.get("repo") or "").strip()
    repo_url = str(getattr(ext, "repo_url", "") or "").strip()
    meta = {
        "description": str(raw.get("description") or "").strip(),
        "homepage": homepage or repo_url,
        "repo_url": repo_url or homepage,
        "has_icon": has_icon,
        "icon_path": icon_path if has_icon else None,
        "permissions": perms,
        "settings_schema": schema,
        "settings_count": len(schema),
        "sha256": str(getattr(ext, "sha256", "") or ""),
    }
    if mtime_ns >= 0:
        _MANIFEST_META_CACHE[cache_key] = (mtime_ns, meta)
    return meta


def _enriched_extensions_summary(state: Any) -> list[dict[str, Any]]:
    items = state.extensions.list_extensions_summary()
    for item in items:
        ext = state.extensions.extensions.get(item.get("id"))
        if not ext:
            continue
        meta = _read_ext_manifest_meta(ext)
        item["description"] = meta["description"]
        item["homepage"] = meta["homepage"]
        item["repo_url"] = meta["repo_url"]
        item["has_icon"] = meta["has_icon"]
        item["permissions"] = meta["permissions"]
        item["settings_count"] = meta["settings_count"]
        item["settings"] = dict(getattr(ext, "settings", {}) or {})
        item["schema"] = meta["settings_schema"]
        item["sha256"] = meta["sha256"]
    return items


def _validate_public_extension_host(host: str) -> None:
    try:
        ip_obj = ipaddress.ip_address(host.strip("[]"))
        if isinstance(ip_obj, ipaddress.IPv6Address) and ip_obj.ipv4_mapped is not None:
            ip_obj = ip_obj.ipv4_mapped
        if (
            ip_obj.is_private
            or ip_obj.is_loopback
            or ip_obj.is_link_local
            or ip_obj.is_reserved
            or ip_obj.is_multicast
            or ip_obj.is_unspecified
        ):
            raise HTTPException(status_code=400, detail="Forbidden extension host")
        return
    except ValueError as exc:
        _ = exc  # Not an IP literal; proceed to DNS resolution
    try:
        infos = socket.getaddrinfo(host, None, type=socket.SOCK_STREAM)
    except OSError as exc:
        raise HTTPException(status_code=400, detail="Extension host DNS resolution failed") from exc
    for info in infos:
        raw_ip = str(info[4][0]).split("%")[0]
        try:
            ip_obj = ipaddress.ip_address(raw_ip)
        except ValueError:
            raise HTTPException(status_code=400, detail="Forbidden extension host") from None
        if isinstance(ip_obj, ipaddress.IPv6Address) and ip_obj.ipv4_mapped is not None:
            ip_obj = ip_obj.ipv4_mapped
        if (
            ip_obj.is_private
            or ip_obj.is_loopback
            or ip_obj.is_link_local
            or ip_obj.is_reserved
            or ip_obj.is_multicast
            or ip_obj.is_unspecified
        ):
            raise HTTPException(status_code=400, detail="Forbidden extension host")


async def download_extension_zip_bytes(url: str, *, max_zip_bytes: int = 10 * 1024 * 1024) -> bytes:
    """SSRF-guarded download helper for plugin/extension ZIP archives."""
    parsed_url = urlparse(url.strip())
    host = (parsed_url.hostname or "").lower().rstrip(".")
    if parsed_url.scheme not in ("http", "https") or not host:
        raise HTTPException(status_code=400, detail="Invalid extension URL")
    if host in ("localhost", "localhost.localdomain") or host.endswith((".local", ".internal")):
        raise HTTPException(status_code=400, detail="Forbidden extension host")
    await asyncio.to_thread(_validate_public_extension_host, host)
    buf = bytearray()
    async with httpx.AsyncClient(timeout=20.0, follow_redirects=False) as client:
        async with client.stream("GET", parsed_url.geturl()) as resp:
            resp.raise_for_status()
            cl = resp.headers.get("content-length")
            if cl and cl.isdigit() and int(cl) > max_zip_bytes:
                raise HTTPException(status_code=413, detail="Extension ZIP exceeds 10 MB limit")
            async for chunk in resp.aiter_bytes(chunk_size=65536):
                buf.extend(chunk)
                if len(buf) > max_zip_bytes:
                    raise HTTPException(status_code=413, detail="Extension ZIP exceeds 10 MB limit")
    return bytes(buf)


__all__ = [
    "_enriched_extensions_summary",
    "_normalize_schema_field",
    "_read_ext_manifest_meta",
    "download_extension_zip_bytes",
]

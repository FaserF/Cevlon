"""TV Studio routes for Smart Home Launcher Hub.

Provides API endpoints for live TV launcher preview, channel/app ordering,
wallpaper/appearance customization, and Companion :8765 live push.
"""

from __future__ import annotations

import json
import logging
import os
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

import httpx
from fastapi import APIRouter, HTTPException, Request, Response
from fastapi.responses import JSONResponse

from .auth import require_principal

_LOGGER = logging.getLogger("media_hub.routes_tv_studio")
_DEFAULT_DATA_DIR = Path(__file__).parent.parent / "data" / "tv_studio"


def _studio_file(state: Any) -> Path:
    base = getattr(state, "data_dir", None)
    root = (Path(base) / "tv_studio") if base else _DEFAULT_DATA_DIR
    root.mkdir(parents=True, exist_ok=True)
    return root / "devices.json"


def _load_devices(path: Path) -> dict[str, Any]:
    if not path.is_file():
        return {}
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError) as exc:
        _LOGGER.warning("Failed to read TV Studio state %s: %s", path, exc)
        return {}


def _save_devices(path: Path, devices: dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(devices, indent=2), encoding="utf-8")


def _default_device(device_id: str) -> dict[str, Any]:
    return {
        "device_id": device_id,
        "name": f"TV {device_id}",
        "host": "",
        "port": 8765,
        "online": False,
        "channels": [],
        "pinned_apps": [],
        "installed_apps": [],
        "wallpaper": {"mode": "carousel", "interval": 30, "sources": []},
        "appearance": {
            "theme": "dark",
            "contrast": 100,
            "brightness": 50,
            "compactTiles": False,
            "largeText": False,
            "oled": False,
        },
        "updated_at": datetime.now(UTC).isoformat(),
    }


def _require_auth(state: Any, request: Request) -> None:
    auth = getattr(state, "auth", None)
    if auth is None:
        return
    sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
    principal = auth.resolve_request(request, supervisor_token=sup_tok)
    require_principal(principal)


async def _push_to_companion(device: dict[str, Any], payload: dict[str, Any]) -> bool:
    host = str(device.get("host") or "").strip()
    if not host:
        return False
    port = int(device.get("port") or 8765)
    url = f"http://{host}:{port}/api/v1/studio/apply"
    headers = {}
    token = str(device.get("companion_token") or "").strip()
    if token:
        headers["Authorization"] = f"Bearer {token}"
    try:
        async with httpx.AsyncClient(timeout=4.0) as client:
            resp = await client.post(url, json=payload, headers=headers)
            return 200 <= resp.status_code < 300
    except httpx.HTTPError as exc:
        _LOGGER.debug("TV Studio Companion push skipped for %s: %s", host, exc)
        return False


def build_tv_studio_router(state: Any) -> APIRouter:
    """Build and return the TV Studio router registered in main.py."""
    router = APIRouter(prefix="/api/v1/tv-studio", tags=["tv-studio"])

    @router.get("/devices")
    async def list_devices(request: Request) -> dict[str, Any]:
        _require_auth(state, request)
        devices = _load_devices(_studio_file(state))
        public = [
            {k: v for k, v in dev.items() if k != "companion_token"}
            for dev in devices.values()
            if isinstance(dev, dict)
        ]
        return {"devices": public}

    @router.get("/{device_id}/state")
    async def get_device_state(device_id: str, request: Request) -> dict[str, Any]:
        _require_auth(state, request)
        devices = _load_devices(_studio_file(state))
        dev = devices.get(device_id) or _default_device(device_id)
        return {k: v for k, v in dev.items() if k != "companion_token"}

    @router.post("/{device_id}/apply")
    async def apply_device_updates(device_id: str, request: Request) -> dict[str, Any]:
        _require_auth(state, request)
        path = _studio_file(state)
        devices = _load_devices(path)
        device = devices.get(device_id) or _default_device(device_id)

        try:
            body = await request.json()
        except ValueError as exc:
            raise HTTPException(status_code=400, detail="Invalid JSON payload") from exc
        if not isinstance(body, dict):
            raise HTTPException(status_code=400, detail="JSON object expected")

        for field in (
            "channels",
            "pinned_apps",
            "visibility",
            "titles",
            "sizes",
            "wallpaper",
            "appearance",
            "name",
            "host",
            "port",
        ):
            if field in body:
                device[field] = body[field]
        device["updated_at"] = datetime.now(UTC).isoformat()

        devices[device_id] = device
        _save_devices(path, devices)
        pushed_live = await _push_to_companion(device, body)
        return {"ok": True, "pushed_live": pushed_live, "saved": True}

    @router.get("/{device_id}/screenshot")
    async def get_device_screenshot(device_id: str, request: Request) -> Response:
        _require_auth(state, request)
        devices = _load_devices(_studio_file(state))
        device = devices.get(device_id) or {}
        host = str(device.get("host") or "").strip()
        if host:
            port = int(device.get("port") or 8765)
            headers = {}
            token = str(device.get("companion_token") or "").strip()
            if token:
                headers["Authorization"] = f"Bearer {token}"
            try:
                async with httpx.AsyncClient(timeout=5.0) as client:
                    resp = await client.get(f"http://{host}:{port}/api/v1/screenshot", headers=headers)
                    if resp.status_code == 200 and resp.content:
                        return Response(
                            content=resp.content,
                            media_type=resp.headers.get("content-type", "image/png"),
                        )
            except httpx.HTTPError as exc:
                _LOGGER.debug("TV Studio screenshot proxy failed for %s: %s", host, exc)
        return JSONResponse(
            {"error": "offline", "detail": "Companion screenshot endpoint not reachable"},
            status_code=503,
        )

    return router

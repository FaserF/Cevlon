# SPDX-License-Identifier: GPL-3.0-only
"""Docker host connector (local Unix socket or opted-in HTTPS Docker API)."""

from __future__ import annotations

import asyncio
import os
from typing import Any

import httpx

from .registry import validate_outbound_url


def _docker_client(params: dict[str, Any]) -> tuple[httpx.AsyncClient | None, str]:
    api_url = str(params.get("docker_url") or os.getenv("DOCKER_HOST_URL", "")).strip()
    if api_url:
        ok, err = validate_outbound_url(api_url, allow_private_network=bool(params.get("allow_private_network", True)))
        if not ok:
            return None, err
        return httpx.AsyncClient(base_url=api_url.rstrip("/"), timeout=10.0), ""
    sock = str(params.get("socket_path") or os.getenv("DOCKER_SOCKET_PATH", "/var/run/docker.sock")).strip()
    if not os.path.exists(sock):
        return None, f"Docker socket not found: {sock}"
    transport = httpx.AsyncHTTPTransport(uds=sock)
    return httpx.AsyncClient(transport=transport, base_url="http://docker", timeout=10.0), ""


async def get_cards(_uid: str) -> list[dict[str, Any]]:
    sock = os.getenv("DOCKER_SOCKET_PATH", "/var/run/docker.sock")
    available = (await asyncio.to_thread(os.path.exists, sock)) or bool(os.getenv("DOCKER_HOST_URL", "").strip())
    return [
        {
            "id": "docker-host-status",
            "title": "Docker Host",
            "status": "online" if available else "unavailable",
            "summary": "Container health inspection and allowlisted restart control.",
            "actions": [{"id": "list_containers", "label": "List Containers"}],
        }
    ]


async def handle_action(action: str, params: dict[str, Any], _uid: str) -> dict[str, Any]:
    client, err = _docker_client(params)
    if client is None:
        return {"ok": False, "error": err, "status_code": 503}
    async with client:
        if action == "list_containers":
            resp = await client.get("/containers/json?all=1")
            if resp.status_code >= 400:
                return {"ok": False, "error": f"Docker API HTTP {resp.status_code}", "status_code": 502}
            raw = resp.json()
            containers = [
                {
                    "id": str(c.get("Id", ""))[:12],
                    "name": (c.get("Names") or [""])[0].lstrip("/"),
                    "image": c.get("Image", ""),
                    "state": c.get("State", ""),
                    "status": c.get("Status", ""),
                }
                for c in (raw if isinstance(raw, list) else [])
            ]
            return {"ok": True, "count": len(containers), "containers": containers}
        if action == "restart_container":
            cid = str(params.get("container_id") or "").strip()
            if not cid or not cid.replace("-", "").replace("_", "").isalnum():
                return {"ok": False, "error": "invalid container_id", "status_code": 400}
            resp = await client.post(f"/containers/{cid}/restart")
            return {"ok": resp.status_code in (200, 204), "container_id": cid, "status": resp.status_code}
        return {"ok": False, "error": f"unsupported action '{action}'", "status_code": 404}

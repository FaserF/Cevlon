# SPDX-License-Identifier: GPL-3.0-only
"""Cloudflare v4 API connector: zones, DNS records, cache purge, and tunnel health."""

from __future__ import annotations

import os
from typing import Any

import httpx

CF_API_BASE = "https://api.cloudflare.com/client/v4"


def _token(params: dict[str, Any]) -> str:
    return str(params.get("api_token") or os.getenv("CLOUDFLARE_API_TOKEN", "")).strip()


def _headers(token: str) -> dict[str, str]:
    return {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}


async def get_cards(_uid: str) -> list[dict[str, Any]]:
    configured = bool(_token({}))
    return [
        {
            "id": "cloudflare-status",
            "title": "Cloudflare DNS & Tunnels",
            "status": "configured" if configured else "unconfigured",
            "summary": "Manage zones, DNS records, cache purges, and tunnel health via v4 API.",
            "actions": [{"id": "list_zones", "label": "List Zones"}],
        }
    ]


async def handle_action(action: str, params: dict[str, Any], _uid: str) -> dict[str, Any]:
    token = _token(params)
    if not token:
        return {"ok": False, "error": "CLOUDFLARE_API_TOKEN is not configured", "status_code": 503}
    async with httpx.AsyncClient(base_url=CF_API_BASE, headers=_headers(token), timeout=12.0) as client:
        if action == "list_zones":
            resp = await client.get("/zones")
            data = resp.json()
            zones = [{"id": z.get("id"), "name": z.get("name"), "status": z.get("status")} for z in data.get("result") or []]
            return {"ok": bool(data.get("success")), "zones": zones}
        if action == "list_dns":
            zone_id = str(params.get("zone_id") or "").strip()
            if not zone_id:
                return {"ok": False, "error": "zone_id is required", "status_code": 400}
            resp = await client.get(f"/zones/{zone_id}/dns_records")
            data = resp.json()
            return {"ok": bool(data.get("success")), "records": data.get("result") or []}
        if action == "upsert_dns":
            zone_id = str(params.get("zone_id") or "").strip()
            rec_id = str(params.get("record_id") or "").strip()
            if not zone_id or not params.get("name") or not params.get("content"):
                return {"ok": False, "error": "zone_id, name, and content are required", "status_code": 400}
            payload = {
                "type": str(params.get("type") or "A").upper(),
                "name": str(params["name"]),
                "content": str(params["content"]),
                "proxied": bool(params.get("proxied", False)),
                "ttl": int(params.get("ttl") or 1),
            }
            resp = (
                await client.put(f"/zones/{zone_id}/dns_records/{rec_id}", json=payload)
                if rec_id
                else await client.post(f"/zones/{zone_id}/dns_records", json=payload)
            )
            data = resp.json()
            return {"ok": bool(data.get("success")), "record": data.get("result")}
        if action == "purge_cache":
            zone_id = str(params.get("zone_id") or "").strip()
            if not zone_id:
                return {"ok": False, "error": "zone_id is required", "status_code": 400}
            files = params.get("files")
            payload = {"files": list(files)} if isinstance(files, list) and files else {"purge_everything": True}
            resp = await client.post(f"/zones/{zone_id}/purge_cache", json=payload)
            data = resp.json()
            return {"ok": bool(data.get("success")), "result": data.get("result")}
        if action == "list_tunnels":
            acct_id = str(params.get("account_id") or os.getenv("CLOUDFLARE_ACCOUNT_ID", "")).strip()
            if not acct_id:
                return {"ok": False, "error": "account_id is required", "status_code": 400}
            resp = await client.get(f"/accounts/{acct_id}/cfd_tunnel")
            data = resp.json()
            return {"ok": bool(data.get("success")), "tunnels": data.get("result") or []}
        return {"ok": False, "error": f"unsupported action '{action}'", "status_code": 404}

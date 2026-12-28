# SPDX-License-Identifier: GPL-3.0-only
"""Generic outbound webhook connector with HMAC-SHA256 signing, retries, and SSRF guard."""

from __future__ import annotations

import asyncio
import hashlib
import hmac
import json
import os
from typing import Any

import httpx

from .registry import validate_outbound_url

_ALLOWED_METHODS = frozenset({"GET", "POST", "PUT", "PATCH", "DELETE"})


async def get_cards(_uid: str) -> list[dict[str, Any]]:
    configured = bool(os.getenv("WEBHOOK_GENERIC_DEFAULT_URL", "").strip())
    return [
        {
            "id": "webhook-generic-status",
            "title": "Generic Outbound Webhook",
            "status": "configured" if configured else "unconfigured",
            "summary": "Outbound HTTP(S) dispatcher with HMAC-SHA256 signing and retry backoff.",
            "actions": [{"id": "send", "label": "Send Test Webhook"}],
        }
    ]


async def handle_action(action: str, params: dict[str, Any], _uid: str) -> dict[str, Any]:
    if action not in ("send", "request"):
        return {"ok": False, "error": f"unsupported action '{action}'", "status_code": 404}
    url = str(params.get("url") or os.getenv("WEBHOOK_GENERIC_DEFAULT_URL", "")).strip()
    allow_priv = bool(params.get("allow_private_network", False))
    ok, err = validate_outbound_url(url, allow_private_network=allow_priv)
    if not ok:
        return {"ok": False, "error": err, "status_code": 400}

    method = str(params.get("method") or "POST").upper()
    if method not in _ALLOWED_METHODS:
        return {"ok": False, "error": f"unsupported HTTP method '{method}'", "status_code": 400}

    headers = {str(k): str(v) for k, v in (params.get("headers") or {}).items()}
    body_obj = params.get("payload") if "payload" in params else params.get("body", {})
    body_bytes = json.dumps(body_obj).encode("utf-8") if method != "GET" else b""
    if method != "GET":
        headers.setdefault("Content-Type", "application/json")

    secret = str(params.get("signing_secret") or os.getenv("WEBHOOK_GENERIC_SECRET", "")).strip()
    if secret and body_bytes:
        sig = hmac.new(secret.encode("utf-8"), body_bytes, hashlib.sha256).hexdigest()
        headers["X-Cevlon-Signature-256"] = f"sha256={sig}"

    retries = max(1, min(3, int(params.get("retries") or 2)))
    timeout_s = max(1.0, min(30.0, float(params.get("timeout_s") or 10.0)))
    last_err = ""
    for attempt in range(1, retries + 1):
        try:
            async with httpx.AsyncClient(timeout=timeout_s, follow_redirects=False) as client:
                resp = await client.request(method, url, headers=headers, content=body_bytes or None)
            if resp.status_code < 500:
                return {
                    "ok": 200 <= resp.status_code < 400,
                    "status": resp.status_code,
                    "attempts": attempt,
                    "response_preview": resp.text[:500],
                }
            last_err = f"upstream HTTP {resp.status_code}"
        except httpx.HTTPError as exc:
            last_err = str(exc)
        if attempt < retries:
            await asyncio.sleep(0.25 * attempt)
    return {"ok": False, "error": last_err or "webhook delivery failed", "attempts": retries, "status_code": 502}

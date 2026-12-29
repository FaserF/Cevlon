"""Stateless GitHub OAuth Device Flow relay (`scope=gist`) for client-only backups.

Never persists, caches, or logs access tokens on the server.
"""

from __future__ import annotations

import json
import os
import urllib.error
import urllib.parse
import urllib.request
from typing import Any

from faserf_addon_sdk.issue_reporter_routes import DEFAULT_GITHUB_OAUTH_CLIENT_ID

_DEFAULT_GITHUB_BASE = "https://github.com"
_DEFAULT_API_BASE = "https://api.github.com"
_TIMEOUT_SEC = 15


def _resolve_client_id(client_id: str) -> str:
    return (
        client_id.strip()
        or os.getenv("GITHUB_OAUTH_CLIENT_ID", "").strip()
        or DEFAULT_GITHUB_OAUTH_CLIENT_ID
    )


def _post_form(url: str, fields: dict[str, str]) -> dict[str, Any]:
    encoded = urllib.parse.urlencode(fields).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=encoded,
        method="POST",
        headers={
            "Accept": "application/json",
            "Content-Type": "application/x-www-form-urlencoded",
            "User-Agent": "Cevlon-GistBackup-Relay/1.0",
        },
    )
    with urllib.request.urlopen(req, timeout=_TIMEOUT_SEC) as resp:  # noqa: S310
        raw = resp.read().decode("utf-8", errors="replace")
    parsed = json.loads(raw) if raw.strip() else {}
    return parsed if isinstance(parsed, dict) else {}


def _fetch_user(api_base: str, token: str) -> dict[str, str]:
    req = urllib.request.Request(
        f"{api_base.rstrip('/')}/user",
        method="GET",
        headers={
            "Authorization": f"Bearer {token}",
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28",
            "User-Agent": "Cevlon-GistBackup-Relay/1.0",
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=_TIMEOUT_SEC) as resp:  # noqa: S310
            data = json.loads(resp.read().decode("utf-8", errors="replace"))
        if isinstance(data, dict):
            return {
                "login": str(data.get("login") or ""),
                "name": str(data.get("name") or data.get("login") or ""),
                "avatar_url": str(data.get("avatar_url") or ""),
            }
    except (urllib.error.URLError, TimeoutError, ValueError):
        return {"login": "", "name": "", "avatar_url": ""}
    return {"login": "", "name": "", "avatar_url": ""}


def start_gist_device_flow(
    *,
    client_id: str = "",
    scope: str = "gist",
    github_base: str = _DEFAULT_GITHUB_BASE,
) -> dict[str, Any]:
    cid = _resolve_client_id(client_id)
    try:
        data = _post_form(
            f"{github_base.rstrip('/')}/login/device/code",
            {"client_id": cid, "scope": scope or "gist"},
        )
    except urllib.error.HTTPError as exc:
        return {"ok": False, "error": f"GitHub HTTP {exc.code}"}
    except (urllib.error.URLError, TimeoutError, ValueError) as exc:
        return {"ok": False, "error": f"GitHub unreachable: {exc}"}

    device_code = str(data.get("device_code") or "")
    user_code = str(data.get("user_code") or "")
    if not device_code or not user_code:
        return {"ok": False, "error": str(data.get("error_description") or data.get("error") or "Incomplete response")}
    return {
        "ok": True,
        "client_id": cid,
        "device_code": device_code,
        "user_code": user_code,
        "verification_uri": str(data.get("verification_uri") or "https://github.com/login/device"),
        "expires_in": int(data.get("expires_in") or 900),
        "interval": max(1, int(data.get("interval") or 5)),
    }


def poll_gist_device_flow(
    device_code: str,
    *,
    client_id: str = "",
    github_base: str = _DEFAULT_GITHUB_BASE,
    api_base: str = _DEFAULT_API_BASE,
) -> dict[str, Any]:
    clean_code = device_code.strip()
    if not clean_code:
        return {"ok": False, "status": "invalid_request", "error": "device_code is required"}
    cid = _resolve_client_id(client_id)
    try:
        data = _post_form(
            f"{github_base.rstrip('/')}/login/oauth/access_token",
            {
                "client_id": cid,
                "device_code": clean_code,
                "grant_type": "urn:ietf:params:oauth:grant-type:device_code",
            },
        )
    except urllib.error.HTTPError as exc:
        return {"ok": False, "status": "http_error", "error": f"GitHub HTTP {exc.code}"}
    except (urllib.error.URLError, TimeoutError, ValueError) as exc:
        return {"ok": False, "status": "network_error", "error": f"GitHub unreachable: {exc}"}

    token = str(data.get("access_token") or "")
    if token:
        # Strictly stateless: return token directly to client without persisting or logging.
        user = _fetch_user(api_base, token)
        return {
            "ok": True,
            "status": "authorized",
            "access_token": token,
            "token_type": str(data.get("token_type") or "bearer"),
            "scope": str(data.get("scope") or "gist"),
            "user": user,
        }

    status = str(data.get("error") or "unknown_error")
    return {
        "ok": False,
        "status": status,
        "error": str(data.get("error_description") or status),
    }

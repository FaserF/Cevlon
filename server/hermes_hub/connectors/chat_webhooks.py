# SPDX-License-Identifier: GPL-3.0-only
"""Unified chat webhook connector supporting Discord, Slack, Microsoft Teams, and Mattermost."""

from __future__ import annotations

import os
from typing import Any

import httpx

from .registry import validate_outbound_url

_SEVERITY_COLORS = {
    "critical": "DC2626",
    "high": "EA580C",
    "warning": "D97706",
    "info": "0284C7",
    "ok": "16A34A",
}


def build_chat_payload(provider: str, title: str, message: str, severity: str = "info") -> dict[str, Any]:
    """Format provider-specific webhook payload."""
    sev = severity.strip().lower()
    color_hex = _SEVERITY_COLORS.get(sev, "0284C7")
    norm = provider.strip().lower()
    if norm == "discord":
        return {
            "embeds": [
                {
                    "title": title[:256],
                    "description": message[:2000],
                    "color": int(color_hex, 16),
                }
            ]
        }
    if norm == "teams":
        return {
            "@type": "MessageCard",
            "@context": "http://schema.org/extensions",
            "themeColor": color_hex,
            "summary": title[:120],
            "title": title[:200],
            "text": message[:2000],
        }
    if norm == "mattermost":
        return {"text": f"**[{sev.upper()}] {title}**\n{message}"}
    # Slack default
    return {
        "text": f"*{title}*\n{message}",
        "attachments": [{"color": f"#{color_hex}", "title": title, "text": message}],
    }


def _resolve_webhook(provider: str, params: dict[str, Any]) -> str:
    explicit = str(params.get("webhook_url") or "").strip()
    if explicit:
        return explicit
    env_map = {
        "discord": "DISCORD_WEBHOOK_URL",
        "slack": "SLACK_WEBHOOK_URL",
        "teams": "TEAMS_WEBHOOK_URL",
        "mattermost": "MATTERMOST_WEBHOOK_URL",
    }
    return os.getenv(env_map.get(provider, "SLACK_WEBHOOK_URL"), "").strip()


async def get_cards(_uid: str) -> list[dict[str, Any]]:
    active = [p for p in ("discord", "slack", "teams", "mattermost") if _resolve_webhook(p, {})]
    return [
        {
            "id": "chat-webhooks-status",
            "title": "Chat Webhooks",
            "status": "configured" if active else "unconfigured",
            "summary": f"Active providers: {', '.join(active)}" if active else "Configure Discord, Slack, Teams, or Mattermost webhooks.",
            "actions": [{"id": "send", "label": "Send Test Alert"}],
        }
    ]


async def handle_action(action: str, params: dict[str, Any], _uid: str) -> dict[str, Any]:
    if action not in ("send", "alert"):
        return {"ok": False, "error": f"unsupported action '{action}'", "status_code": 404}
    provider = str(params.get("provider") or "slack").strip().lower()
    if provider not in ("discord", "slack", "teams", "mattermost"):
        return {"ok": False, "error": f"unsupported provider '{provider}'", "status_code": 400}
    url = _resolve_webhook(provider, params)
    if not url:
        return {"ok": False, "error": f"{provider} webhook URL not configured", "status_code": 503}
    ok, err = validate_outbound_url(url, allow_private_network=bool(params.get("allow_private_network", False)))
    if not ok:
        return {"ok": False, "error": err, "status_code": 400}

    payload = build_chat_payload(
        provider,
        str(params.get("title") or "Cevlon Alert"),
        str(params.get("message") or ""),
        str(params.get("severity") or "info"),
    )
    async with httpx.AsyncClient(timeout=10.0, follow_redirects=False) as client:
        resp = await client.post(url, json=payload)
    return {
        "ok": 200 <= resp.status_code < 400,
        "provider": provider,
        "status": resp.status_code,
    }

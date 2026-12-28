# SPDX-License-Identifier: GPL-3.0-only
"""Outbound SMTP email connector (STARTTLS / SSL) for notifications and workflow alerts."""

from __future__ import annotations

import asyncio
import os
import smtplib
import ssl
from email.message import EmailMessage
from typing import Any


def _smtp_cfg(params: dict[str, Any]) -> dict[str, Any]:
    return {
        "host": str(params.get("host") or os.getenv("SMTP_HOST", "")).strip(),
        "port": int(params.get("port") or os.getenv("SMTP_PORT", "587") or 587),
        "username": str(params.get("username") or os.getenv("SMTP_USERNAME", "")).strip(),
        "password": str(params.get("password") or os.getenv("SMTP_PASSWORD", "")).strip(),
        "from_addr": str(params.get("from_addr") or os.getenv("SMTP_FROM", "")).strip(),
        "use_ssl": bool(params.get("use_ssl", os.getenv("SMTP_USE_SSL", "").lower() in ("1", "true"))),
        "starttls": bool(params.get("starttls", os.getenv("SMTP_STARTTLS", "true").lower() not in ("0", "false"))),
    }


def _send_sync(cfg: dict[str, Any], to_addr: str, subject: str, body: str, html_body: str = "") -> None:
    msg = EmailMessage()
    msg["From"] = cfg["from_addr"] or cfg["username"]
    msg["To"] = to_addr
    msg["Subject"] = subject
    msg.set_content(body)
    if html_body:
        msg.add_alternative(html_body, subtype="html")
    ctx = ssl.create_default_context()
    if cfg["use_ssl"]:
        with smtplib.SMTP_SSL(cfg["host"], cfg["port"], context=ctx, timeout=15) as server:
            if cfg["username"]:
                server.login(cfg["username"], cfg["password"])
            server.send_message(msg)
    else:
        with smtplib.SMTP(cfg["host"], cfg["port"], timeout=15) as server:
            if cfg["starttls"]:
                server.starttls(context=ctx)
            if cfg["username"]:
                server.login(cfg["username"], cfg["password"])
            server.send_message(msg)


async def get_cards(_uid: str) -> list[dict[str, Any]]:
    host = os.getenv("SMTP_HOST", "").strip()
    return [
        {
            "id": "smtp-outbound-status",
            "title": "SMTP Outbound",
            "status": "configured" if host else "unconfigured",
            "summary": f"Relay host: {host}" if host else "Set SMTP_HOST/SMTP_FROM to enable email delivery.",
            "actions": [{"id": "test", "label": "Send Test Email"}],
        }
    ]


async def handle_action(action: str, params: dict[str, Any], _uid: str) -> dict[str, Any]:
    if action not in ("send", "test"):
        return {"ok": False, "error": f"unsupported action '{action}'", "status_code": 404}
    cfg = _smtp_cfg(params)
    if not cfg["host"]:
        return {"ok": False, "error": "SMTP host is not configured", "status_code": 503}
    to_addr = str(params.get("to") or os.getenv("SMTP_DEFAULT_TO", "")).strip()
    if not to_addr or "@" not in to_addr:
        return {"ok": False, "error": "valid recipient email 'to' is required", "status_code": 400}
    subject = str(params.get("subject") or ("Cevlon SMTP Test" if action == "test" else "Cevlon Notification"))
    body = str(params.get("body") or "SMTP outbound connectivity check succeeded.")
    html_body = str(params.get("html") or "")
    await asyncio.to_thread(_send_sync, cfg, to_addr, subject, body, html_body)
    return {"ok": True, "to": to_addr, "subject": subject}

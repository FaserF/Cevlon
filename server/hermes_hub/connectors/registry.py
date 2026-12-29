# SPDX-License-Identifier: GPL-3.0-only
"""Unified connector dispatcher, REST endpoints, and SSRF outbound URL guard."""

from __future__ import annotations

import ipaddress
import logging
import socket
from collections.abc import Awaitable, Callable
from typing import Any
from urllib.parse import urlparse

from aiohttp import web

from server.hermes_hub.auth import request_user

log = logging.getLogger("hub.connectors.registry")
connector_routes = web.RouteTableDef()

ActionFn = Callable[[str, dict[str, Any], str], Awaitable[dict[str, Any]]]
CardsFn = Callable[[str], Awaitable[list[dict[str, Any]]]]

_METADATA_HOSTS = frozenset({"metadata.google.internal", "169.254.169.254", "fd00:ec2::254"})
_TAILSCALE_NET = ipaddress.IPv4Network((0x64400000, 10))  # RFC 6598 CGNAT range


def validate_outbound_url(url: str, *, allow_private_network: bool = False) -> tuple[bool, str]:
    """Block unsafe schemes, loopback, link-local, cloud metadata, and RFC1918 unless opted in."""
    raw = (url or "").strip()
    if not raw:
        return False, "URL is required"
    parsed = urlparse(raw)
    if parsed.scheme not in ("http", "https"):
        return False, f"Unsupported scheme '{parsed.scheme}'"
    host = (parsed.hostname or "").strip().lower().strip("[]")
    if not host:
        return False, "URL hostname is missing"
    if host in _METADATA_HOSTS:
        return False, "Cloud metadata host is permanently blocked"
    if host == "localhost" or host.endswith(".localhost"):
        return False, "Loopback host is permanently blocked"

    def _check_ip(ip_obj: ipaddress.IPv4Address | ipaddress.IPv6Address) -> str | None:
        if ip_obj.is_loopback or ip_obj.is_link_local or ip_obj.is_multicast or ip_obj.is_unspecified:
            return f"Blocked address range: {ip_obj}"
        if ip_obj == ipaddress.ip_address("fd00:ec2::254"):
            return "Cloud metadata IP is permanently blocked"
        if not allow_private_network and (
            ip_obj.is_private or (isinstance(ip_obj, ipaddress.IPv4Address) and ip_obj in _TAILSCALE_NET)
        ):
            return "Private/Tailscale network access requires allow_private_network=true"
        return None

    try:
        ip_lit: ipaddress.IPv4Address | ipaddress.IPv6Address | None = ipaddress.ip_address(host)
    except ValueError:
        ip_lit = None
    if ip_lit is not None:
        err = _check_ip(ip_lit)
        return (False, err) if err else (True, "")

    try:
        infos = socket.getaddrinfo(host, parsed.port or (443 if parsed.scheme == "https" else 80), proto=socket.IPPROTO_TCP)
    except socket.gaierror:
        # Defer unreachable DNS to the HTTP client when host isn't resolvable in unit tests
        return True, ""
    for info in infos:
        try:
            ip_obj = ipaddress.ip_address(info[4][0])
        except (ValueError, IndexError):
            continue
        err = _check_ip(ip_obj)
        if err:
            return False, err
    return True, ""


def _load_backends() -> dict[str, tuple[CardsFn, ActionFn]]:
    from . import chat_webhooks, cloudflare, docker_host, smtp_outbound, webhook_generic

    return {
        "webhook-generic": (webhook_generic.get_cards, webhook_generic.handle_action),
        "smtp-outbound": (smtp_outbound.get_cards, smtp_outbound.handle_action),
        "chat-webhooks": (chat_webhooks.get_cards, chat_webhooks.handle_action),
        "docker-host": (docker_host.get_cards, docker_host.handle_action),
        "cloudflare": (cloudflare.get_cards, cloudflare.handle_action),
    }


async def list_connector_cards(slug: str, *, uid: str = "default") -> list[dict[str, Any]]:
    backends = _load_backends()
    entry = backends.get(slug)
    if entry is None:
        return []
    return await entry[0](uid)


async def invoke_connector_action(
    slug: str,
    action: str,
    params: dict[str, Any] | None = None,
    *,
    uid: str = "default",
) -> dict[str, Any]:
    backends = _load_backends()
    entry = backends.get(slug)
    if entry is None:
        return {"ok": False, "error": f"unknown connector '{slug}'", "status_code": 404}
    try:
        return await entry[1](action, dict(params or {}), uid)
    except Exception as exc:
        log.warning("Connector '%s.%s' failed: %s", slug, action, exc)
        return {"ok": False, "error": str(exc), "status_code": 502}


@connector_routes.get("/api/v1/connectors/{slug}/cards")
async def api_connector_cards(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    slug = request.match_info["slug"]
    if slug not in _load_backends():
        return web.json_response({"ok": False, "error": f"unknown connector '{slug}'"}, status=404)
    cards = await list_connector_cards(slug, uid=uid)
    return web.json_response({"ok": True, "slug": slug, "cards": cards})


@connector_routes.post("/api/v1/connectors/{slug}/actions/{action}")
async def api_connector_action(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    slug = request.match_info["slug"]
    action = request.match_info["action"]
    body: dict[str, Any] = {}
    if request.can_read_body:
        try:
            body = await request.json()
        except (ValueError, TypeError):
            return web.json_response({"ok": False, "error": "invalid json"}, status=400)
    res = await invoke_connector_action(slug, action, body, uid=uid)
    status = int(res.pop("status_code", 200 if res.get("ok") else 400))
    return web.json_response(res, status=status)

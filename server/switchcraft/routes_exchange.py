# SPDX-License-Identifier: GPL-3.0-only
"""SwitchCraft Enterprise IT-Ops sub-router for Exchange Online (Graph) and On-Prem (PS Relay)."""

from __future__ import annotations

import logging
from typing import Any
from urllib.parse import quote

import httpx
from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse

from .core_loader import is_switchcraft_enabled
from .graph_ops import extract_graph_error, resolve_graph_token_async
from .windows_relay import WindowsAgentRegistry

_LOGGER = logging.getLogger("switchcraft.exchange")
GRAPH_BASE = "https://graph.microsoft.com/v1.0"
ALLOWED_EXCHANGE_CMDLETS: frozenset[str] = frozenset(
    {
        "Get-Mailbox",
        "Set-MailboxAutoReplyConfiguration",
        "Get-DistributionGroup",
    }
)


def _disabled() -> JSONResponse:
    return JSONResponse(status_code=503, content={"error": "switchcraft_disabled", "message": "SwitchCraft is disabled."})


def register_exchange_routes(
    router: APIRouter,
    state: Any,
    agents: WindowsAgentRegistry,
    auth_deps: list[Any],
) -> None:
    """Attach Exchange Online & On-Prem endpoints under ``/api/v1/switchcraft/exchange/*``."""

    def _gate() -> JSONResponse | None:
        return None if is_switchcraft_enabled(state) else _disabled()

    async def _token(request: Request, body: dict[str, Any] | None = None) -> tuple[str | None, JSONResponse | None]:
        src = dict(body or {})
        if request.headers.get("X-Graph-Token"):
            src.setdefault("token", request.headers["X-Graph-Token"])
        tok, err = await resolve_graph_token_async(src, state)
        if not tok:
            return None, JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        return tok, None

    @router.get("/exchange/mailboxes", dependencies=auth_deps)
    async def list_mailboxes(request: Request, top: int = 25) -> Any:
        if (resp := _gate()) is not None:
            return resp
        token, err_resp = await _token(request)
        if err_resp is not None or not token:
            return err_resp
        headers = {"Authorization": f"Bearer {token}", "ConsistencyLevel": "eventual"}
        try:
            async with httpx.AsyncClient(base_url=GRAPH_BASE, headers=headers, timeout=15.0) as client:
                res = await client.get(
                    "/users",
                    params={
                        "$top": max(1, min(top, 100)),
                        "$select": "id,displayName,mail,userPrincipalName,accountEnabled",
                        "$filter": "mail ne null",
                        "$count": "true",
                    },
                )
            if res.status_code >= 400:
                return JSONResponse(
                    {"error": "graph_error", "status": res.status_code, "message": extract_graph_error(res)},
                    status_code=502,
                )
            return {"ok": True, "mailboxes": res.json().get("value", [])}
        except httpx.HTTPError as exc:
            _LOGGER.warning("Exchange list mailboxes failed: %s", exc)
            return JSONResponse({"error": "graph_error", "message": "Graph request failed"}, status_code=502)

    @router.post("/exchange/mailboxes/{mailbox_id}/ooof", dependencies=auth_deps)
    async def update_ooof(mailbox_id: str, request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        body = await request.json()
        token, err_resp = await _token(request, body)
        if err_resp is not None or not token:
            return err_resp
        payload = {
            "automaticRepliesSetting": {
                "status": str(body.get("status") or "disabled"),
                "internalReplyMessage": str(body.get("internal_message") or ""),
                "externalReplyMessage": str(body.get("external_message") or ""),
            }
        }
        headers = {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}
        try:
            async with httpx.AsyncClient(base_url=GRAPH_BASE, headers=headers, timeout=15.0) as client:
                res = await client.patch(f"/users/{quote(mailbox_id.strip(), safe='')}/mailboxSettings", json=payload)
            if res.status_code >= 400:
                return JSONResponse(
                    {"error": "graph_error", "status": res.status_code, "message": extract_graph_error(res)},
                    status_code=502,
                )
            return {"ok": True, "mailbox_id": mailbox_id, "updated": True}
        except httpx.HTTPError as exc:
            _LOGGER.warning("Exchange OOOF update failed: %s", exc)
            return JSONResponse({"error": "graph_error", "message": "Graph request failed"}, status_code=502)

    @router.post("/exchange/send", dependencies=auth_deps)
    async def send_mail(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        body = await request.json()
        token, err_resp = await _token(request, body)
        if err_resp is not None or not token:
            return err_resp
        sender = str(body.get("from") or "").strip()
        to_addr = str(body.get("to") or "").strip()
        if not sender or not to_addr:
            return JSONResponse({"error": "missing_from_or_to"}, status_code=400)
        mail_body = {
            "message": {
                "subject": str(body.get("subject") or "SwitchCraft Notification"),
                "body": {"contentType": "Text", "content": str(body.get("body") or "")},
                "toRecipients": [{"emailAddress": {"address": to_addr}}],
            },
            "saveToSentItems": bool(body.get("save_to_sent", True)),
        }
        headers = {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}
        try:
            async with httpx.AsyncClient(base_url=GRAPH_BASE, headers=headers, timeout=15.0) as client:
                res = await client.post(f"/users/{quote(sender, safe='')}/sendMail", json=mail_body)
            if res.status_code >= 400:
                return JSONResponse(
                    {"error": "graph_error", "status": res.status_code, "message": extract_graph_error(res)},
                    status_code=502,
                )
            return {"ok": True, "from": sender, "to": to_addr}
        except httpx.HTTPError as exc:
            _LOGGER.warning("Exchange sendMail failed: %s", exc)
            return JSONResponse({"error": "graph_error", "message": "Graph request failed"}, status_code=502)

    @router.post("/exchange/onprem/run", dependencies=auth_deps)
    async def run_onprem_cmdlet(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        body = await request.json()
        cmdlet = str(body.get("cmdlet") or "").strip()
        if cmdlet not in ALLOWED_EXCHANGE_CMDLETS:
            return JSONResponse(
                {"error": "cmdlet_not_allowed", "allowed": sorted(ALLOWED_EXCHANGE_CMDLETS)},
                status_code=400,
            )
        online = [a for a in agents.list_online() if "exchange_ps" in a.capabilities]
        if not online:
            return JSONResponse(
                {"error": "windows_agent_offline", "message": "No online Windows agent with 'exchange_ps' capability."},
                status_code=503,
            )
        params = body.get("parameters") if isinstance(body.get("parameters"), dict) else {}
        try:
            status_code, env = await agents.dispatch(
                "exchange_ps",
                {"cmdlet": cmdlet, "parameters": params},
                preferred_agent_id=online[0].agent_id,
            )
            if status_code != 200:
                return JSONResponse(env, status_code=status_code)
            result = env.get("result") if isinstance(env.get("result"), dict) else env
            return {"ok": bool(result.get("ok", True)), "cmdlet": cmdlet, "result": result}
        except Exception:
            _LOGGER.exception("Exchange on-prem relay failed")
            return JSONResponse({"error": "relay_error", "message": "Exchange relay request failed"}, status_code=502)

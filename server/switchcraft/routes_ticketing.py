# SPDX-License-Identifier: GPL-3.0-only
"""SwitchCraft Enterprise IT-Ops ticketing sub-router (Jira REST v2/v3 & OTOBO/Znuny)."""

from __future__ import annotations

import base64
import logging
from typing import Any
from urllib.parse import quote

import httpx
from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse

from server.security_utils import validate_outbound_url

from .core_loader import get_switchcraft_secret, is_switchcraft_enabled

_LOGGER = logging.getLogger("switchcraft.ticketing")


def _disabled() -> JSONResponse:
    return JSONResponse(status_code=503, content={"error": "switchcraft_disabled", "message": "SwitchCraft is disabled."})


def _validate_override_urls(body: dict[str, Any]) -> JSONResponse | None:
    for key in ("jira_base_url", "otobo_base_url"):
        raw = str(body.get(key) or "").strip()
        if raw:
            try:
                validate_outbound_url(raw, allow_private=False)
            except ValueError:
                return JSONResponse({"error": "invalid_url", "message": f"Disallowed {key}"}, status_code=400)
    return None


def _cfg(state: Any, body: dict[str, Any] | None = None) -> dict[str, str]:
    src = body or {}
    return {
        "provider": str(src.get("provider") or "").strip().lower(),
        "jira_base_url": str(src.get("jira_base_url") or get_switchcraft_secret("jira_base_url", state) or "").strip().rstrip("/"),
        "jira_email": str(src.get("jira_email") or get_switchcraft_secret("jira_email", state) or "").strip(),
        "jira_api_token": str(src.get("jira_api_token") or get_switchcraft_secret("jira_api_token", state) or "").strip(),
        "jira_project_key": str(src.get("project_key") or "IT").strip(),
        "otobo_base_url": str(src.get("otobo_base_url") or get_switchcraft_secret("otobo_base_url", state) or "").strip().rstrip("/"),
        "otobo_password": str(src.get("otobo_password") or get_switchcraft_secret("otobo_password", state) or "").strip(),
        "otobo_user": str(src.get("otobo_user") or get_switchcraft_secret("otobo_user", state) or "api").strip(),
    }


def _jira_headers(c: dict[str, str], *, json_body: bool = False) -> dict[str, str]:
    if c.get("jira_email"):
        raw = f"{c['jira_email']}:{c['jira_api_token']}".encode()
        auth = f"Basic {base64.b64encode(raw).decode('ascii')}"
    else:
        auth = f"Bearer {c['jira_api_token']}"
    headers = {"Authorization": auth}
    if json_body:
        headers["Content-Type"] = "application/json"
    return headers


def _resolve_provider(c: dict[str, str]) -> str:
    if c["provider"] in ("jira", "otobo"):
        return c["provider"]
    if c["jira_base_url"] and c["jira_api_token"]:
        return "jira"
    if c["otobo_base_url"]:
        return "otobo"
    return ""


async def create_ticket(
    state: Any,
    *,
    title: str,
    description: str,
    provider: str = "",
    project_key: str = "IT",
) -> dict[str, Any]:
    """Reusable ticket creator invoked by SwitchCraft HTTP routes and Workflow Engine v2."""
    c = _cfg(state, {"provider": provider, "project_key": project_key})
    prov = _resolve_provider(c)
    if not prov:
        return {"ok": False, "error": "ticketing_not_configured", "status_code": 503}
    try:
        async with httpx.AsyncClient(timeout=15.0) as client:
            if prov == "jira":
                res = await client.post(
                    f"{c['jira_base_url']}/rest/api/2/issue",
                    headers=_jira_headers(c, json_body=True),
                    json={"fields": {"project": {"key": c["jira_project_key"]}, "summary": title, "description": description, "issuetype": {"name": "Task"}}},
                )
                if res.status_code >= 400:
                    return {"ok": False, "error": f"Jira HTTP {res.status_code}", "status_code": 502}
                data = res.json()
                return {"ok": True, "provider": "jira", "ticket_id": data.get("key") or data.get("id"), "raw": data}
            res = await client.post(
                f"{c['otobo_base_url']}/nph-genericinterface.pl/Webservice/GenericTicketConnectorREST/Ticket",
                json={
                    "UserLogin": c["otobo_user"],
                    "Password": c["otobo_password"],
                    "Ticket": {"Title": title, "Queue": project_key or "Raw", "State": "new", "Priority": "3 normal"},
                    "Article": {"Subject": title, "Body": description, "ContentType": "text/plain; charset=utf8"},
                },
            )
            if res.status_code >= 400:
                return {"ok": False, "error": f"OTOBO HTTP {res.status_code}", "status_code": 502}
            data = res.json()
            return {"ok": True, "provider": "otobo", "ticket_id": data.get("TicketNumber") or data.get("TicketID"), "raw": data}
    except httpx.HTTPError as exc:
        _LOGGER.warning("Create ticket (%s) failed: %s", prov, exc)
        _LOGGER.exception("Ticketing provider create_ticket failed")
        return {"ok": False, "error": "Ticketing request failed", "status_code": 502}


def register_ticketing_routes(router: APIRouter, state: Any, auth_deps: list[Any]) -> None:
    """Attach Jira & OTOBO ticketing routes under ``/api/v1/switchcraft/tickets/*``."""

    def _gate() -> JSONResponse | None:
        return None if is_switchcraft_enabled(state) else _disabled()

    @router.get("/tickets", dependencies=auth_deps)
    async def list_tickets(provider: str = "", query: str = "", max_results: int = 25) -> Any:
        if (resp := _gate()) is not None:
            return resp
        c = _cfg(state, {"provider": provider})
        prov = _resolve_provider(c)
        if not prov:
            return JSONResponse({"error": "ticketing_not_configured", "message": "Configure Jira or OTOBO credentials in SwitchCraft."}, status_code=503)
        try:
            async with httpx.AsyncClient(timeout=15.0) as client:
                if prov == "jira":
                    jql = query.strip() or "statusCategory != Done ORDER BY updated DESC"
                    res = await client.get(
                        f"{c['jira_base_url']}/rest/api/2/search",
                        headers=_jira_headers(c),
                        params={"jql": jql, "maxResults": max(1, min(max_results, 100))},
                    )
                    if res.status_code >= 400:
                        return JSONResponse({"error": "jira_error", "status": res.status_code}, status_code=502)
                    issues = res.json().get("issues", [])
                    return {"ok": True, "provider": "jira", "tickets": issues}
                res = await client.get(
                    f"{c['otobo_base_url']}/nph-genericinterface.pl/Webservice/GenericTicketConnectorREST/Ticket",
                    params={"UserLogin": c["otobo_user"], "Password": c["otobo_password"], "Limit": max(1, min(max_results, 100))},
                )
                if res.status_code >= 400:
                    return JSONResponse({"error": "otobo_error", "status": res.status_code}, status_code=502)
                return {"ok": True, "provider": "otobo", "tickets": res.json().get("TicketID", [])}
        except httpx.HTTPError:
            _LOGGER.exception("List tickets (%s) failed", prov)
            return JSONResponse({"error": "ticketing_error", "message": "Ticketing request failed"}, status_code=502)

    @router.post("/tickets", dependencies=auth_deps)
    async def api_create_ticket(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        try:
            body = await request.json()
        except ValueError:
            return JSONResponse({"error": "invalid_json"}, status_code=400)
        if not isinstance(body, dict):
            return JSONResponse({"error": "invalid_json"}, status_code=400)
        if (url_err := _validate_override_urls(body)) is not None:
            return url_err
        title = str(body.get("title") or "").strip()
        if not title:
            return JSONResponse({"error": "missing_title"}, status_code=400)
        res = await create_ticket(
            state,
            title=title,
            description=str(body.get("description") or ""),
            provider=str(body.get("provider") or ""),
            project_key=str(body.get("project_key") or "IT"),
        )
        return JSONResponse(res, status_code=int(res.get("status_code", 200 if res.get("ok") else 400)))

    @router.post("/tickets/{ticket_id}/comment", dependencies=auth_deps)
    async def comment_ticket(ticket_id: str, request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        try:
            body = await request.json()
        except ValueError:
            return JSONResponse({"error": "invalid_json"}, status_code=400)
        if not isinstance(body, dict):
            return JSONResponse({"error": "invalid_json"}, status_code=400)
        if (url_err := _validate_override_urls(body)) is not None:
            return url_err
        comment = str(body.get("comment") or "").strip()
        if not comment:
            return JSONResponse({"error": "missing_comment"}, status_code=400)
        c = _cfg(state, body)
        prov = _resolve_provider(c)
        if not prov:
            return JSONResponse({"error": "ticketing_not_configured"}, status_code=503)
        tid = quote(ticket_id.strip(), safe="")
        try:
            async with httpx.AsyncClient(timeout=15.0) as client:
                if prov == "jira":
                    res = await client.post(
                        f"{c['jira_base_url']}/rest/api/2/issue/{tid}/comment",
                        headers=_jira_headers(c, json_body=True),
                        json={"body": comment},
                    )
                else:
                    res = await client.patch(
                        f"{c['otobo_base_url']}/nph-genericinterface.pl/Webservice/GenericTicketConnectorREST/Ticket/{tid}",
                        json={"UserLogin": c["otobo_user"], "Password": c["otobo_password"], "Article": {"Subject": "Comment", "Body": comment, "ContentType": "text/plain; charset=utf8"}},
                    )
            if res.status_code >= 400:
                return JSONResponse({"error": f"{prov}_error", "status": res.status_code}, status_code=502)
            return {"ok": True, "provider": prov, "ticket_id": ticket_id}
        except httpx.HTTPError:
            _LOGGER.exception("Comment ticket failed")
            return JSONResponse({"error": "ticketing_error", "message": "Ticketing request failed"}, status_code=502)

    @router.patch("/tickets/{ticket_id}/status", dependencies=auth_deps)
    async def update_ticket_status(ticket_id: str, request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        try:
            body = await request.json()
        except ValueError:
            return JSONResponse({"error": "invalid_json"}, status_code=400)
        if not isinstance(body, dict):
            return JSONResponse({"error": "invalid_json"}, status_code=400)
        if (url_err := _validate_override_urls(body)) is not None:
            return url_err
        status = str(body.get("status") or "").strip()
        if not status:
            return JSONResponse({"error": "missing_status"}, status_code=400)
        c = _cfg(state, body)
        prov = _resolve_provider(c)
        if not prov:
            return JSONResponse({"error": "ticketing_not_configured"}, status_code=503)
        tid = quote(ticket_id.strip(), safe="")
        try:
            async with httpx.AsyncClient(timeout=15.0) as client:
                if prov == "jira":
                    res = await client.post(
                        f"{c['jira_base_url']}/rest/api/2/issue/{tid}/transitions",
                        headers=_jira_headers(c, json_body=True),
                        json={"transition": {"id": status}},
                    )
                else:
                    res = await client.patch(
                        f"{c['otobo_base_url']}/nph-genericinterface.pl/Webservice/GenericTicketConnectorREST/Ticket/{tid}",
                        json={"UserLogin": c["otobo_user"], "Password": c["otobo_password"], "Ticket": {"State": status}},
                    )
            if res.status_code >= 400:
                return JSONResponse({"error": f"{prov}_error", "status": res.status_code}, status_code=502)
            return {"ok": True, "provider": prov, "ticket_id": ticket_id, "status": status}
        except httpx.HTTPError:
            _LOGGER.exception("Update ticket status failed")
            return JSONResponse({"error": "ticketing_error", "message": "Ticketing request failed"}, status_code=502)

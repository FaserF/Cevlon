# SPDX-License-Identifier: GPL-3.0-only
"""SwitchCraft Enterprise IT-Ops sub-router for Microsoft Entra ID (Graph v1.0)."""

from __future__ import annotations

import logging
from typing import Any
from urllib.parse import quote

import httpx
from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse

from .core_loader import is_switchcraft_enabled
from .graph_ops import extract_graph_error, resolve_graph_token_async

_LOGGER = logging.getLogger("switchcraft.entra")
GRAPH_BASE = "https://graph.microsoft.com/v1.0"
_ALLOWED_ACTIONS = frozenset({"enable", "disable", "revoke_sessions", "assign_license", "add_to_group"})


def _disabled() -> JSONResponse:
    return JSONResponse(status_code=503, content={"error": "switchcraft_disabled", "message": "SwitchCraft is disabled."})


def _graph_headers(token: str) -> dict[str, str]:
    return {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}


def register_entra_routes(router: APIRouter, state: Any, auth_deps: list[Any]) -> None:
    """Attach Microsoft Entra ID endpoints under ``/api/v1/switchcraft/entra/*``."""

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

    @router.get("/entra/users", dependencies=auth_deps)
    async def list_entra_users(request: Request, search: str = "", top: int = 25) -> Any:
        if (resp := _gate()) is not None:
            return resp
        token, err_resp = await _token(request)
        if err_resp is not None or not token:
            return err_resp
        params: dict[str, Any] = {
            "$top": max(1, min(top, 100)),
            "$select": "id,displayName,userPrincipalName,mail,accountEnabled,jobTitle,department",
        }
        if search.strip():
            safe = search.strip().replace("'", "''")
            params["$filter"] = f"startswith(displayName,'{safe}') or startswith(userPrincipalName,'{safe}')"
        try:
            async with httpx.AsyncClient(base_url=GRAPH_BASE, headers=_graph_headers(token), timeout=15.0) as client:
                res = await client.get("/users", params=params)
            if res.status_code >= 400:
                return JSONResponse(
                    {"error": "graph_error", "status": res.status_code, "message": extract_graph_error(res)},
                    status_code=502,
                )
            return {"ok": True, "users": res.json().get("value", [])}
        except httpx.HTTPError as exc:
            _LOGGER.warning("Entra list users failed: %s", exc)
            return JSONResponse({"error": "graph_error", "message": "Microsoft Graph request failed"}, status_code=502)

    @router.get("/entra/groups", dependencies=auth_deps)
    async def list_entra_groups(request: Request, top: int = 50) -> Any:
        if (resp := _gate()) is not None:
            return resp
        token, err_resp = await _token(request)
        if err_resp is not None or not token:
            return err_resp
        try:
            async with httpx.AsyncClient(base_url=GRAPH_BASE, headers=_graph_headers(token), timeout=15.0) as client:
                res = await client.get("/groups", params={"$top": max(1, min(top, 100)), "$select": "id,displayName,mailEnabled,securityEnabled"})
            if res.status_code >= 400:
                return JSONResponse(
                    {"error": "graph_error", "status": res.status_code, "message": extract_graph_error(res)},
                    status_code=502,
                )
            return {"ok": True, "groups": res.json().get("value", [])}
        except httpx.HTTPError as exc:
            _LOGGER.warning("Entra list groups failed: %s", exc)
            return JSONResponse({"error": "graph_error", "message": "Microsoft Graph request failed"}, status_code=502)

    @router.get("/entra/licenses", dependencies=auth_deps)
    async def list_entra_licenses(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        token, err_resp = await _token(request)
        if err_resp is not None or not token:
            return err_resp
        try:
            async with httpx.AsyncClient(base_url=GRAPH_BASE, headers=_graph_headers(token), timeout=15.0) as client:
                res = await client.get("/subscribedSkus")
            if res.status_code >= 400:
                return JSONResponse(
                    {"error": "graph_error", "status": res.status_code, "message": extract_graph_error(res)},
                    status_code=502,
                )
            return {"ok": True, "licenses": res.json().get("value", [])}
        except httpx.HTTPError as exc:
            _LOGGER.warning("Entra list licenses failed: %s", exc)
            return JSONResponse({"error": "graph_error", "message": "Microsoft Graph request failed"}, status_code=502)

    @router.post("/entra/users/{user_id}/actions", dependencies=auth_deps)
    async def entra_user_action(user_id: str, request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        body = await request.json()
        action = str(body.get("action") or "").strip().lower()
        if action not in _ALLOWED_ACTIONS:
            return JSONResponse({"error": "invalid_action", "allowed": sorted(_ALLOWED_ACTIONS)}, status_code=400)
        token, err_resp = await _token(request, body)
        if err_resp is not None or not token:
            return err_resp
        uid_enc = quote(user_id.strip(), safe="")
        try:
            async with httpx.AsyncClient(base_url=GRAPH_BASE, headers=_graph_headers(token), timeout=15.0) as client:
                if action in ("enable", "disable"):
                    res = await client.patch(f"/users/{uid_enc}", json={"accountEnabled": action == "enable"})
                elif action == "revoke_sessions":
                    res = await client.post(f"/users/{uid_enc}/revokeSignInSessions")
                elif action == "assign_license":
                    sku_id = str(body.get("sku_id") or "").strip()
                    if not sku_id:
                        return JSONResponse({"error": "missing_sku_id"}, status_code=400)
                    res = await client.post(
                        f"/users/{uid_enc}/assignLicense",
                        json={"addLicenses": [{"skuId": sku_id}], "removeLicenses": []},
                    )
                else:
                    group_id = str(body.get("group_id") or "").strip()
                    if not group_id:
                        return JSONResponse({"error": "missing_group_id"}, status_code=400)
                    res = await client.post(
                        f"/groups/{quote(group_id, safe='')}/members/$ref",
                        json={"@odata.id": f"{GRAPH_BASE}/directoryObjects/{uid_enc}"},
                    )
            if res.status_code >= 400:
                return JSONResponse(
                    {"error": "graph_error", "status": res.status_code, "message": extract_graph_error(res)},
                    status_code=502,
                )
            return {"ok": True, "user_id": user_id, "action": action}
        except httpx.HTTPError as exc:
            _LOGGER.warning("Entra user action '%s' failed: %s", action, exc)
            return JSONResponse({"error": "graph_error", "message": "Microsoft Graph action failed"}, status_code=502)

# SPDX-License-Identifier: GPL-3.0-only
"""SwitchCraft Enterprise IT-Ops sub-router for Active Directory / LDAP (ldap3 or Windows Relay)."""

from __future__ import annotations

import logging
from typing import Any

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse

from .core_loader import get_switchcraft_secret, is_switchcraft_enabled
from .windows_relay import WindowsAgentRegistry

_LOGGER = logging.getLogger("switchcraft.directory")
_ALLOWED_DIR_ACTIONS = frozenset({"unlock", "enable", "disable", "add_group", "remove_group"})


def escape_ldap_filter(value: str) -> str:
    """RFC 4515 LDAP search filter escaping to prevent filter injection."""
    out: list[str] = []
    for ch in value:
        if ch == "\\":
            out.append("\\5c")
        elif ch == "*":
            out.append("\\2a")
        elif ch == "(":
            out.append("\\28")
        elif ch == ")":
            out.append("\\29")
        elif ch == "\x00":
            out.append("\\00")
        else:
            out.append(ch)
    return "".join(out)


def _disabled() -> JSONResponse:
    return JSONResponse(status_code=503, content={"error": "switchcraft_disabled", "message": "SwitchCraft is disabled."})


def _try_import_ldap3() -> Any | None:
    try:
        import ldap3  # type: ignore[import-untyped]

        return ldap3
    except ImportError:
        return None


def register_directory_routes(
    router: APIRouter,
    state: Any,
    agents: WindowsAgentRegistry,
    auth_deps: list[Any],
) -> None:
    """Attach AD/LDAP endpoints under ``/api/v1/switchcraft/directory/*``."""

    def _gate() -> JSONResponse | None:
        return None if is_switchcraft_enabled(state) else _disabled()

    def _ldap_cfg(body: dict[str, Any] | None = None) -> dict[str, str]:
        src = body or {}
        return {
            "url": str(src.get("ldap_url") or get_switchcraft_secret("ldap_url", state) or "").strip(),
            "base_dn": str(src.get("ldap_base_dn") or get_switchcraft_secret("ldap_base_dn", state) or "").strip(),
            "bind_dn": str(src.get("ldap_bind_dn") or get_switchcraft_secret("ldap_bind_dn", state) or "").strip(),
            "bind_password": str(src.get("ldap_bind_password") or get_switchcraft_secret("ldap_bind_password", state) or "").strip(),
        }

    def _relay_agent() -> Any | None:
        online = [a for a in agents.list_online() if "ad_query" in a.capabilities]
        return online[0] if online else None

    @router.post("/directory/test", dependencies=auth_deps)
    async def directory_test(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        body = await request.json() if await request.body() else {}
        cfg = _ldap_cfg(body if isinstance(body, dict) else {})
        agent = _relay_agent()
        if agent is not None:
            status_code, env = await agents.dispatch("ad_query", {"op": "ping"}, preferred_agent_id=agent.agent_id)
            if status_code != 200:
                return JSONResponse(env, status_code=status_code)
            res = env.get("result") if isinstance(env.get("result"), dict) else env
            return {"ok": bool(res.get("ok", True)), "mode": "windows_relay", "agent_id": agent.agent_id, "result": res}
        ldap3 = _try_import_ldap3()
        if not cfg["url"]:
            return JSONResponse({"error": "directory_not_configured", "message": "Configure ldap_url or pair an ad_query Windows agent."}, status_code=503)
        if ldap3 is None:
            return JSONResponse({"error": "ldap3_not_installed", "message": "Install optional 'ldap3' package or use Windows Relay 'ad_query'."}, status_code=503)
        try:
            server = ldap3.Server(cfg["url"], connect_timeout=5)
            conn = ldap3.Connection(server, user=cfg["bind_dn"] or None, password=cfg["bind_password"] or None, auto_bind=True)
            conn.unbind()
            return {"ok": True, "mode": "ldap3", "url": cfg["url"]}
        except Exception as exc:
            _LOGGER.warning("LDAP test failed: %s", exc)
            return JSONResponse({"error": "ldap_error", "message": str(exc)}, status_code=502)

    @router.get("/directory/users", dependencies=auth_deps)
    async def directory_users(search: str = "", limit: int = 50) -> Any:
        if (resp := _gate()) is not None:
            return resp
        safe_q = escape_ldap_filter(search.strip())
        ldap_filter = f"(&(objectClass=user)(|(sAMAccountName=*{safe_q}*)(displayName=*{safe_q}*)))" if safe_q else "(objectClass=user)"
        agent = _relay_agent()
        if agent is not None:
            status_code, env = await agents.dispatch(
                "ad_query",
                {"op": "users", "filter": ldap_filter, "limit": max(1, min(limit, 200))},
                preferred_agent_id=agent.agent_id,
            )
            if status_code != 200:
                return JSONResponse(env, status_code=status_code)
            res = env.get("result") if isinstance(env.get("result"), dict) else env
            return {"ok": bool(res.get("ok", True)), "mode": "windows_relay", "filter": ldap_filter, "users": res.get("users", [])}
        cfg = _ldap_cfg()
        ldap3 = _try_import_ldap3()
        if not cfg["url"] or ldap3 is None:
            return JSONResponse({"error": "directory_unavailable", "message": "No LDAP config/ldap3 or ad_query Windows agent online."}, status_code=503)
        try:
            server = ldap3.Server(cfg["url"], connect_timeout=5)
            with ldap3.Connection(server, user=cfg["bind_dn"] or None, password=cfg["bind_password"] or None, auto_bind=True) as conn:
                conn.search(cfg["base_dn"], ldap_filter, attributes=["sAMAccountName", "displayName", "mail", "userAccountControl"], size_limit=max(1, min(limit, 200)))
                users = [{"dn": str(e.entry_dn), "attrs": e.entry_attributes_as_dict} for e in conn.entries]
            return {"ok": True, "mode": "ldap3", "filter": ldap_filter, "users": users}
        except Exception as exc:
            _LOGGER.warning("LDAP user search failed: %s", exc)
            return JSONResponse({"error": "ldap_error", "message": str(exc)}, status_code=502)

    @router.get("/directory/groups", dependencies=auth_deps)
    async def directory_groups(search: str = "", limit: int = 50) -> Any:
        if (resp := _gate()) is not None:
            return resp
        safe_q = escape_ldap_filter(search.strip())
        ldap_filter = f"(&(objectClass=group)(cn=*{safe_q}*))" if safe_q else "(objectClass=group)"
        agent = _relay_agent()
        if agent is not None:
            status_code, env = await agents.dispatch(
                "ad_query",
                {"op": "groups", "filter": ldap_filter, "limit": max(1, min(limit, 200))},
                preferred_agent_id=agent.agent_id,
            )
            if status_code != 200:
                return JSONResponse(env, status_code=status_code)
            res = env.get("result") if isinstance(env.get("result"), dict) else env
            return {"ok": bool(res.get("ok", True)), "mode": "windows_relay", "filter": ldap_filter, "groups": res.get("groups", [])}
        cfg = _ldap_cfg()
        ldap3 = _try_import_ldap3()
        if not cfg["url"] or ldap3 is None:
            return JSONResponse({"error": "directory_unavailable", "message": "No LDAP config/ldap3 or ad_query Windows agent online."}, status_code=503)
        try:
            server = ldap3.Server(cfg["url"], connect_timeout=5)
            with ldap3.Connection(server, user=cfg["bind_dn"] or None, password=cfg["bind_password"] or None, auto_bind=True) as conn:
                conn.search(cfg["base_dn"], ldap_filter, attributes=["cn", "description", "distinguishedName"], size_limit=max(1, min(limit, 200)))
                groups = [{"dn": str(e.entry_dn), "attrs": e.entry_attributes_as_dict} for e in conn.entries]
            return {"ok": True, "mode": "ldap3", "filter": ldap_filter, "groups": groups}
        except Exception as exc:
            _LOGGER.warning("LDAP group search failed: %s", exc)
            return JSONResponse({"error": "ldap_error", "message": str(exc)}, status_code=502)

    @router.post("/directory/users/{dn:path}/actions", dependencies=auth_deps)
    async def directory_user_action(dn: str, request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        body = await request.json()
        action = str(body.get("action") or "").strip().lower()
        if action not in _ALLOWED_DIR_ACTIONS:
            return JSONResponse({"error": "invalid_action", "allowed": sorted(_ALLOWED_DIR_ACTIONS)}, status_code=400)
        agent = _relay_agent()
        if agent is None:
            return JSONResponse({"error": "windows_agent_offline", "message": "Directory write actions require an online 'ad_query' Windows agent."}, status_code=503)
        status_code, env = await agents.dispatch(
            "ad_query",
            {"op": action, "dn": dn.strip(), "group_dn": str(body.get("group_dn") or "").strip()},
            preferred_agent_id=agent.agent_id,
        )
        if status_code != 200:
            return JSONResponse(env, status_code=status_code)
        res = env.get("result") if isinstance(env.get("result"), dict) else env
        return {"ok": bool(res.get("ok", True)), "dn": dn, "action": action, "result": res}

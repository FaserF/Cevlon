# SPDX-License-Identifier: GPL-3.0-only
"""SwitchCraft Enterprise IT-Ops sub-router for Active Directory / LDAP (ldap3 or Windows Relay)."""

from __future__ import annotations

import asyncio
import logging
from typing import Any

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse

from server.security_utils import escape_ldap_filter, escape_ldap_rdn

from .core_loader import get_switchcraft_secret, is_switchcraft_enabled
from .windows_relay import WindowsAgentRegistry

_LOGGER = logging.getLogger("switchcraft.directory")
_ALLOWED_DIR_ACTIONS = frozenset({"unlock", "enable", "disable", "add_group", "remove_group"})


def _sanitize_ldap_dn(raw_dn: str) -> str:
    """Escape each RDN value in an LDAP distinguished name per RFC 4514."""
    import re

    parts: list[str] = []
    for rdn in re.split(r"(?<!\\),", str(raw_dn or "")):
        segment = rdn.strip()
        if "=" not in segment:
            continue
        attr, val = segment.split("=", 1)
        attr_clean = attr.strip()
        if not attr_clean or not attr_clean.replace("-", "").isalnum():
            continue
        parts.append(f"{attr_clean}={escape_ldap_rdn(val.strip().replace(r'\,', ','))}")
    return ",".join(parts)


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
        try:
            body = await request.json() if await request.body() else {}
        except ValueError:
            return JSONResponse({"error": "invalid_json"}, status_code=400)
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
            def _run_test() -> None:
                server = ldap3.Server(cfg["url"], connect_timeout=5)
                conn = ldap3.Connection(server, user=cfg["bind_dn"] or None, password=cfg["bind_password"] or None, auto_bind=True)
                conn.unbind()

            await asyncio.to_thread(_run_test)
            return {"ok": True, "mode": "ldap3", "url": cfg["url"]}
        except Exception:
            _LOGGER.exception("LDAP test failed")
            return JSONResponse({"error": "ldap_error", "message": "LDAP connection test failed."}, status_code=502)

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
            from ldap3.utils.conv import escape_filter_chars  # type: ignore[import-untyped]

            safe_user_q = escape_filter_chars(search.strip())
            ldap3_filter = f"(&(objectClass=user)(objectCategory=person)(|(sAMAccountName=*{safe_user_q}*)(displayName=*{safe_user_q}*)(mail=*{safe_user_q}*)))" if safe_user_q else "(&(objectClass=user)(objectCategory=person))"
            def _run_search() -> list[dict[str, Any]]:
                server = ldap3.Server(cfg["url"], connect_timeout=5)
                safe_base_dn = _sanitize_ldap_dn(cfg["base_dn"])
                with ldap3.Connection(server, user=cfg["bind_dn"] or None, password=cfg["bind_password"] or None, auto_bind=True) as conn:
                    conn.search(safe_base_dn, ldap3_filter, attributes=["sAMAccountName", "displayName", "mail", "userAccountControl"], size_limit=max(1, min(limit, 200)))
                    return [{"dn": str(e.entry_dn), "attrs": e.entry_attributes_as_dict} for e in conn.entries]

            users = await asyncio.to_thread(_run_search)
            return {"ok": True, "mode": "ldap3", "filter": ldap_filter, "users": users}
        except Exception:
            _LOGGER.exception("LDAP user search failed")
            return JSONResponse({"error": "ldap_error", "message": "LDAP user search failed."}, status_code=502)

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
            from ldap3.utils.conv import escape_filter_chars  # type: ignore[import-untyped]

            safe_grp_q = escape_filter_chars(search.strip())
            ldap3_filter = f"(&(objectClass=group)(cn=*{safe_grp_q}*))" if safe_grp_q else "(objectClass=group)"
            server = ldap3.Server(cfg["url"], connect_timeout=5)
            safe_base_dn = _sanitize_ldap_dn(cfg["base_dn"])
            with ldap3.Connection(server, user=cfg["bind_dn"] or None, password=cfg["bind_password"] or None, auto_bind=True) as conn:
                conn.search(safe_base_dn, ldap3_filter, attributes=["cn", "description", "distinguishedName"], size_limit=max(1, min(limit, 200)))
                groups = [{"dn": str(e.entry_dn), "attrs": e.entry_attributes_as_dict} for e in conn.entries]
            return {"ok": True, "mode": "ldap3", "filter": ldap_filter, "groups": groups}
        except Exception:
            _LOGGER.exception("LDAP group search failed")
            return JSONResponse({"error": "ldap_error", "message": "LDAP group search failed."}, status_code=502)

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
        safe_dn = _sanitize_ldap_dn(dn.strip())
        raw_group_dn = str(body.get("group_dn") or "").strip()
        safe_group_dn = _sanitize_ldap_dn(raw_group_dn) if raw_group_dn else ""
        status_code, env = await agents.dispatch(
            "ad_query",
            {"op": action, "dn": safe_dn, "group_dn": safe_group_dn},
            preferred_agent_id=agent.agent_id,
        )
        if status_code != 200:
            return JSONResponse(env, status_code=status_code)
        res = env.get("result") if isinstance(env.get("result"), dict) else env
        return {"ok": bool(res.get("ok", True)), "dn": dn, "action": action, "result": res}

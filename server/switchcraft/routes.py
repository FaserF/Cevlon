# SPDX-License-Identifier: GPL-3.0-only
"""FastAPI router mounting SwitchCraft endpoints at ``/api/v1/switchcraft/*``."""

from __future__ import annotations

import asyncio
import base64
import json
import logging
import os
import re
import tempfile
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends, File, Form, HTTPException, Request, UploadFile
from fastapi.responses import FileResponse, JSONResponse, Response

from .community_switches import search_community_switches
from .core_loader import (
    get_max_upload_bytes,
    get_switchcraft_data_dir,
    get_switchcraft_secret,
    is_switchcraft_enabled,
    load_packaging_core,
)
from .ops import (
    analyze_installer_file,
    build_intunewin_from_uploads,
    delete_artifact,
    download_url_limited,
    list_artifacts,
    request_ai_suggestion,
    save_intunewin_artifact,
    save_upload_limited,
)
from .routes_directory import register_directory_routes
from .routes_entra import register_entra_routes
from .routes_exchange import register_exchange_routes
from .routes_generators import register_generator_routes
from .routes_graph import register_graph_crud_and_relay_routes
from .routes_ticketing import register_ticketing_routes
from .storage import SwitchCraftStore
from .windows_relay import RELAY_ACTIONS, WindowsAgentRegistry

_LOGGER = logging.getLogger("switchcraft.routes")
_SHARED_WINDOWS_AGENTS: WindowsAgentRegistry | None = None


def get_shared_windows_agents() -> WindowsAgentRegistry:
    """Return the shared WindowsAgentRegistry used by SwitchCraft and Workflow Engine v2."""
    global _SHARED_WINDOWS_AGENTS
    if _SHARED_WINDOWS_AGENTS is None:
        _SHARED_WINDOWS_AGENTS = WindowsAgentRegistry()
    return _SHARED_WINDOWS_AGENTS

CAPABILITIES: tuple[str, ...] = (
    "analyze",
    "analyze_url",
    "intunewin",
    "artifacts",
    "generate_ps",
    "generate_psadt",
    "generate_macos",
    "generate_winget_manifest",
    "generate_wsb",
    "winget_search",
    "winget_hash_url",
    "community_switches",
    "ai_suggest",
    "ai_chat",
    "dashboard",
    "gist_sync",
    "graph_intune",
    "history_crud",
    "library_crud",
    "stacks_crud",
    "windows_relay",
    "entra_id",
    "exchange",
    "directory_ldap",
    "ticketing_jira_otobo",
)


def _resolve_safe_artifact_path(artifacts_dir: Path, artifact_id: str) -> str | None:
    base_abs = os.path.normpath(os.path.realpath(os.fspath(artifacts_dir)))
    joined = os.path.normpath(os.path.join(base_abs, f"{artifact_id}.intunewin"))
    if not joined.startswith(base_abs + os.sep):
        return None
    if os.path.islink(joined):
        return None
    path_abs = os.path.normpath(os.path.realpath(joined))
    if not path_abs.startswith(base_abs + os.sep) or not os.path.isfile(path_abs):
        return None
    return path_abs


def _disabled() -> JSONResponse:
    return JSONResponse(
        status_code=503,
        content={
            "error": "switchcraft_disabled",
            "message": "SwitchCraft is disabled. Enable it in Plugins or set SWITCHCRAFT_ENABLED=true.",
        },
    )


def _noop_auth() -> None:
    return None


def _serialize_winget_pkg(pkg: Any) -> dict[str, Any]:
    pkg_id = getattr(pkg, "package_identifier", "")
    version = getattr(pkg, "latest_version", "")
    return {
        "id": pkg_id,
        "package_identifier": pkg_id,
        "name": getattr(pkg, "name", ""),
        "publisher": getattr(pkg, "publisher", ""),
        "version": version,
        "latest_version": version,
        "description": getattr(pkg, "description", ""),
        "homepage": getattr(pkg, "homepage", ""),
        "license": getattr(pkg, "license", ""),
        "tags": list(getattr(pkg, "tags", []) or []),
        "source": getattr(pkg, "source", ""),
        "installers": list(getattr(pkg, "installers", []) or []),
    }


def _enrich_analysis(result: dict[str, Any]) -> dict[str, Any]:
    needle = str(result.get("product_name") or result.get("file_name") or "").strip()
    if needle:
        matches = search_community_switches(needle)
        if matches:
            result["community_match"] = matches[0]
    if load_packaging_core():
        from faserf_packaging.analyzers.switch_explainer import explain_switches

        analysis = result.get("analysis") if isinstance(result.get("analysis"), dict) else {}
        switches = analysis.get("install_switches") or []
        if switches and not result.get("switch_explanations"):
            result["switch_explanations"] = explain_switches(switches, str(result.get("installer_type") or ""))
        if analysis.get("silent_disabled_reason"):
            result["silent_disabled_reason"] = analysis["silent_disabled_reason"]
        result["is_corrupted"] = bool(analysis.get("is_corrupted", False))
        if analysis.get("corruption_reason"):
            result["corruption_reason"] = analysis["corruption_reason"]
    return result


def build_switchcraft_router(state: Any = None, get_user: Any | None = None) -> APIRouter:
    """Build the FastAPI APIRouter for ``/api/v1/switchcraft/*``."""
    router = APIRouter(prefix="/api/v1/switchcraft", tags=["switchcraft"])
    auth_deps = [Depends(get_user)] if get_user is not None else [Depends(_noop_auth)]
    store: SwitchCraftStore = getattr(state, "switchcraft_store", None) or SwitchCraftStore(
        get_switchcraft_data_dir(state) if getattr(state, "data_dir", None) is not None else None
    )
    agents: WindowsAgentRegistry = getattr(state, "switchcraft_agents", None) or get_shared_windows_agents()
    if state is not None and getattr(state, "switchcraft_agents", None) is None:
        state.switchcraft_agents = agents

    def _gate() -> JSONResponse | None:
        return None if is_switchcraft_enabled(state) else _disabled()

    @router.get("/status", dependencies=auth_deps)
    async def switchcraft_status() -> dict[str, Any]:
        online = [rec.to_dict() for rec in agents.list_online()]
        return {
            "enabled": is_switchcraft_enabled(state),
            "windows_agent_online": bool(online),
            "capabilities": list(CAPABILITIES),
            "relay_actions": sorted(RELAY_ACTIONS),
            "core_available": load_packaging_core(),
            "max_upload_bytes": get_max_upload_bytes(state),
            "windows_agents": online,
        }

    @router.post("/analyze", dependencies=auth_deps)
    async def analyze_upload(
        file: UploadFile = File(...),
        check_vt: bool = Form(False),
        osv_packages: str = Form(""),
        record_history: bool = Form(True),
    ) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)

        orig_name = Path(file.filename or "installer.bin").name or "installer.bin"
        parsed_osv: list[dict[str, str]] | None = None
        if osv_packages.strip():
            try:
                raw_osv = json.loads(osv_packages)
                if isinstance(raw_osv, list):
                    parsed_osv = [p for p in raw_osv if isinstance(p, dict) and p.get("name") and p.get("version")]
            except ValueError:
                return JSONResponse({"error": "invalid_osv_packages"}, status_code=400)

        vt_key = get_switchcraft_secret("virustotal_api_key", state) or None
        with tempfile.TemporaryDirectory(prefix="sc-analyze-") as tmp:
            dest = Path(tmp) / orig_name
            await save_upload_limited(file, dest, get_max_upload_bytes(state))
            try:
                result = await asyncio.to_thread(
                    analyze_installer_file,
                    dest,
                    original_name=orig_name,
                    check_vt=check_vt,
                    vt_api_key=vt_key,
                    osv_packages=parsed_osv,
                )
                result = _enrich_analysis(result)
            except Exception as exc:  # noqa: BLE001
                _LOGGER.warning("SwitchCraft analyze failed: %s", exc)
                return JSONResponse({"ok": False, "error": "analyze_failed", "message": "Installer analysis failed"}, status_code=400)

        if record_history:
            store.add_item(
                "history",
                {
                    "kind": "analyze",
                    "file_name": orig_name,
                    "installer_type": result.get("installer_type"),
                    "product_name": result.get("product_name"),
                    "product_version": result.get("product_version"),
                    "sha256": result.get("sha256"),
                },
                state=state,
                max_items=500,
            )
        return result

    @router.post("/analyze-url", dependencies=auth_deps)
    async def analyze_url(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        body = await request.json()
        raw_url = str(body.get("url") or "").strip()
        if not raw_url:
            return JSONResponse({"ok": False, "error": "url_required"}, status_code=400)
        vt_key = get_switchcraft_secret("virustotal_api_key", state) or None
        with tempfile.TemporaryDirectory(prefix="sc-analyze-url-") as tmp:
            dest = Path(tmp) / "downloaded.bin"
            try:
                orig_name = await asyncio.to_thread(download_url_limited, raw_url, dest, get_max_upload_bytes(state))
                result = await asyncio.to_thread(
                    analyze_installer_file,
                    dest,
                    original_name=orig_name,
                    check_vt=bool(body.get("check_vt", False)),
                    vt_api_key=vt_key,
                )
                result = _enrich_analysis(result)
            except HTTPException:
                raise
            except ValueError as exc:
                _LOGGER.warning("SwitchCraft invalid URL: %s", exc)
                return JSONResponse({"ok": False, "error": "invalid_url", "message": "Invalid or disallowed URL"}, status_code=400)
            except Exception as exc:  # noqa: BLE001
                _LOGGER.warning("SwitchCraft analyze URL failed: %s", exc)
                return JSONResponse({"ok": False, "error": "analyze_url_failed", "message": "Failed to analyze remote URL"}, status_code=502)
        store.add_item(
            "history",
            {
                "kind": "analyze_url",
                "file_name": result.get("file_name"),
                "installer_type": result.get("installer_type"),
                "sha256": result.get("sha256"),
            },
            state=state,
            max_items=500,
        )
        return result

    @router.post("/intunewin", dependencies=auth_deps)
    async def build_intunewin_endpoint(
        file: UploadFile = File(...),
        extra_files: list[UploadFile] = File(default=[]),
        setup_file: str | None = Form(None),
        package_name: str | None = Form(None),
        output_filename: str | None = Form(None),
        output_name: str | None = Form(None),
        return_base64: bool = Form(True),
    ) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        try:
            raw_bytes, meta = await build_intunewin_from_uploads(
                file,
                extra_files,
                setup_file=setup_file,
                package_name=package_name,
                output_filename=output_filename or output_name,
                state=state,
            )
        except HTTPException:
            raise
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("SwitchCraft intunewin packaging failed: %s", exc)
            return JSONResponse({"ok": False, "error": "intunewin_failed", "message": "Intunewin packaging failed"}, status_code=400)

        artifact_id, _ = save_intunewin_artifact(raw_bytes, state=state)
        store.add_item(
            "history",
            {"kind": "intunewin", "file_name": meta["output_filename"], "product_name": meta["package_name"]},
            state=state,
            max_items=500,
        )
        download_url = f"/api/v1/switchcraft/artifacts/{artifact_id}"
        if not return_base64:
            headers = {
                "Content-Disposition": f'attachment; filename="{meta["output_filename"]}"',
                "X-Setup-File": meta["setup_file"],
                "X-Artifact-Id": artifact_id,
            }
            return Response(content=raw_bytes, media_type="application/octet-stream", headers=headers)
        return {
            "ok": True,
            "artifact_id": artifact_id,
            "download_url": download_url,
            **meta,
            "intunewin_b64": base64.b64encode(raw_bytes).decode("ascii"),
        }

    @router.get("/artifacts", dependencies=auth_deps)
    async def get_artifacts_list() -> Any:
        if (resp := _gate()) is not None:
            return resp
        return {"ok": True, "artifacts": list_artifacts(state=state)}

    @router.get("/artifacts/{artifact_id}", dependencies=auth_deps)
    async def get_artifact(artifact_id: str) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not re.fullmatch(r"[a-f0-9-]+", artifact_id) or artifact_id.startswith("-"):
            return JSONResponse({"ok": False, "error": "not_found"}, status_code=404)
        artifacts_dir = get_switchcraft_data_dir(state) / "artifacts"
        path_abs = await asyncio.to_thread(_resolve_safe_artifact_path, artifacts_dir, artifact_id)
        if path_abs is None:
            return JSONResponse({"ok": False, "error": "not_found"}, status_code=404)
        return FileResponse(path=path_abs, filename=f"{artifact_id}.intunewin", media_type="application/octet-stream")

    @router.delete("/artifacts/{artifact_id}", dependencies=auth_deps)
    async def remove_artifact(artifact_id: str) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not delete_artifact(artifact_id, state=state):
            return JSONResponse({"ok": False, "error": "not_found"}, status_code=404)
        return {"ok": True, "deleted": artifact_id}

    @router.get("/winget/search", dependencies=auth_deps)
    async def winget_search(q: str = "", take: int = 10) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.clients.winget_client import WingetClient

        client = getattr(state, "switchcraft_winget_client", None) or WingetClient()
        try:
            packages = await asyncio.to_thread(client.search_packages, q, take=max(1, min(take, 50)))
            return {"ok": True, "query": q, "packages": [_serialize_winget_pkg(p) for p in packages]}
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("SwitchCraft winget error: %s", exc)
            return JSONResponse({"ok": False, "error": "winget_error", "message": "Winget lookup failed"}, status_code=502)

    @router.get("/winget/package/{pkg_id:path}", dependencies=auth_deps)
    async def winget_package_detail(pkg_id: str) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.clients.winget_client import WingetClient

        clean_id = pkg_id.strip()
        if not clean_id or ".." in clean_id or "\x00" in clean_id:
            return JSONResponse({"ok": False, "error": "invalid_package_id"}, status_code=400)
        client = getattr(state, "switchcraft_winget_client", None) or WingetClient()
        try:
            pkg = await asyncio.to_thread(client.get_package, clean_id)
            if pkg is None:
                return JSONResponse({"ok": False, "error": "not_found"}, status_code=404)
            return {"ok": True, "package": _serialize_winget_pkg(pkg)}
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("SwitchCraft winget error: %s", exc)
            return JSONResponse({"ok": False, "error": "winget_error", "message": "Winget lookup failed"}, status_code=502)

    @router.get("/community-switches", dependencies=auth_deps)
    async def community_switches(q: str = "") -> Any:
        if (resp := _gate()) is not None:
            return resp
        matches = search_community_switches(q)
        return {"ok": True, "query": q, "items": matches, "switches": matches}

    @router.post("/ai/suggest", dependencies=auth_deps)
    async def ai_suggest(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        body = await request.json()
        status_code, payload = await request_ai_suggestion(state, body if isinstance(body, dict) else {})
        return JSONResponse(payload, status_code=status_code)

    register_generator_routes(router, state, store, auth_deps, _gate)
    register_graph_crud_and_relay_routes(router, state, store, agents, auth_deps)
    register_entra_routes(router, state, auth_deps)
    register_exchange_routes(router, state, agents, auth_deps)
    register_directory_routes(router, state, agents, auth_deps)
    register_ticketing_routes(router, state, auth_deps)
    return router

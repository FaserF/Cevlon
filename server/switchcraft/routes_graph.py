# SPDX-License-Identifier: GPL-3.0-only
"""Sub-router for Intune App Packaging (zero CUSM Entra/Exchange overlap), CRUD & Windows relay."""

from __future__ import annotations

import asyncio
import json
import logging
import tempfile
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse

from .core_loader import (
    get_max_upload_bytes,
    is_switchcraft_enabled,
    load_packaging_core,
)
from .graph_ops import get_intune_client, resolve_graph_token_async
from .ops import resolve_artifact_path, save_upload_limited
from .routes_crud import register_crud_routes
from .routes_relay import register_windows_relay_routes
from .routes_studio import register_studio_routes
from .storage import SwitchCraftStore
from .windows_relay import WindowsAgentRegistry

_LOGGER = logging.getLogger("switchcraft.routes_graph")


def _disabled() -> JSONResponse:
    return JSONResponse(
        status_code=503,
        content={"error": "switchcraft_disabled", "message": "SwitchCraft is disabled."},
    )


def _normalize_graph_app(item: dict[str, Any]) -> dict[str, Any]:
    out = dict(item)
    out.setdefault("display_name", str(item.get("displayName") or ""))
    out.setdefault("version", str(item.get("displayVersion") or item.get("productVersion") or ""))
    out.setdefault("publisher", str(item.get("publisher") or ""))
    out.setdefault("odata_type", str(item.get("@odata.type") or ""))
    out.setdefault("last_modified", str(item.get("lastModifiedDateTime") or ""))
    return out


def _normalize_graph_script(item: dict[str, Any]) -> dict[str, Any]:
    out = dict(item)
    out.setdefault("display_name", str(item.get("displayName") or ""))
    out.setdefault("description", str(item.get("description") or ""))
    out.setdefault("last_modified", str(item.get("lastModifiedDateTime") or ""))
    return out


def register_graph_crud_and_relay_routes(
    router: APIRouter,
    state: Any,
    store: SwitchCraftStore,
    agents: WindowsAgentRegistry,
    auth_deps: list[Any],
) -> None:
    """Attach Intune App Packaging, History/Library/Stacks CRUD, Studio & Windows relay endpoints."""

    def _gate() -> JSONResponse | None:
        return None if is_switchcraft_enabled(state) else _disabled()

    async def _notify(title: str, body: str) -> None:
        ws_bus = getattr(state, "ws_bus", None)
        if ws_bus is not None and hasattr(ws_bus, "broadcast"):
            try:
                await ws_bus.broadcast(
                    "notification",
                    {"subAppId": "switchcraft", "channelId": "vapp_switchcraft", "title": title, "body": body},
                )
            except Exception:  # noqa: BLE001
                return

    @router.get("/intune/apps", dependencies=auth_deps)
    async def list_intune_apps(request: Request, filter_query: str | None = None) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        client = get_intune_client(state)
        token, err = await resolve_graph_token_async(
            {"token": request.headers.get("X-Graph-Token", "")}, state, client=client
        )
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        try:
            apps = await asyncio.to_thread(client.list_apps, token, filter_query=filter_query)
            return {"ok": True, "apps": [_normalize_graph_app(a) if isinstance(a, dict) else a for a in apps]}
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("SwitchCraft graph error: %s", exc)
            return JSONResponse({"error": "graph_error", "message": "Graph API request failed"}, status_code=502)

    @router.post("/intune/apps", dependencies=auth_deps)
    async def create_intune_app(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        body = await request.json()
        client = get_intune_client(state)
        token, err = await resolve_graph_token_async(body, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        action = str(body.get("action") or "list").strip().lower()
        try:
            if action == "assign":
                res = await asyncio.to_thread(
                    client.assign_to_group,
                    token,
                    str(body["app_id"]),
                    str(body["group_id"]),
                    intent=str(body.get("intent") or "required"),
                )
                return {"ok": True, "assignment": res}
            if action == "search_store":
                apps = await asyncio.to_thread(client.search_store_apps, token, str(body.get("query") or ""))
                return {"ok": True, "apps": [_normalize_graph_app(a) if isinstance(a, dict) else a for a in apps]}
            apps = await asyncio.to_thread(client.list_apps, token, filter_query=body.get("filter_query"))
            return {"ok": True, "apps": [_normalize_graph_app(a) if isinstance(a, dict) else a for a in apps]}
        except KeyError as exc:
            _LOGGER.warning("SwitchCraft missing field: %s", exc)
            return JSONResponse({"error": "missing_field", "message": "Missing required field"}, status_code=400)
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("SwitchCraft graph error: %s", exc)
            return JSONResponse({"error": "graph_error", "message": "Graph API request failed"}, status_code=502)

    @router.post("/intune/apps/upload", dependencies=auth_deps)
    async def upload_intune_app(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.packers.intunewin_packer import inspect_intunewin_metadata

        content_type = request.headers.get("content-type", "").lower()
        client = get_intune_client(state)
        if "multipart/form-data" in content_type:
            form = await request.form()
            token_hint = str(form.get("token") or request.headers.get("X-Graph-Token") or "")
            raw_info = str(form.get("app_info") or "{}")
            try:
                app_info = json.loads(raw_info) if raw_info.strip() else {}
            except ValueError:
                return JSONResponse({"error": "invalid_app_info"}, status_code=400)
            upload = form.get("file")
            if upload is None or not hasattr(upload, "read"):
                return JSONResponse({"error": "missing_file"}, status_code=400)
            token, err = await resolve_graph_token_async({"token": token_hint}, state, client=client)
            if not token:
                return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
            orig_name = Path(getattr(upload, "filename", "app.msi") or "app.msi").name
            with tempfile.TemporaryDirectory(prefix="sc-upload-") as tmp:
                dest = Path(tmp) / orig_name
                await save_upload_limited(upload, dest, get_max_upload_bytes(state))
                try:
                    if orig_name.lower().endswith(".msi"):
                        app_id = await asyncio.to_thread(client.upload_lob_msi, token, dest, app_info)
                        store.add_item(
                            "history", {"kind": "intune_upload", "file_name": orig_name, "app_id": app_id}, state=state
                        )
                        await _notify("Intune MSI Uploaded", orig_name)
                        return {"ok": True, "app_id": app_id, "kind": "lob_msi", "filename": orig_name}
                    pkg_arg: Any = dest
                    if orig_name.lower().endswith(".intunewin"):
                        pkg_arg = await asyncio.to_thread(
                            inspect_intunewin_metadata, dest, setup_file_hint=app_info.get("setup_file")
                        )
                    else:
                        from faserf_packaging.packers.intunewin_packer import build_intunewin

                        src_dir = Path(tmp) / "src"
                        out_dir = Path(tmp) / "out"
                        src_dir.mkdir(exist_ok=True)
                        import shutil

                        staged = src_dir / orig_name
                        await asyncio.to_thread(shutil.copyfile, dest, staged)
                        pkg_arg = await asyncio.to_thread(
                            build_intunewin,
                            src_dir,
                            orig_name,
                            out_dir,
                            package_name=str(app_info.get("displayName") or app_info.get("display_name") or orig_name),
                        )
                    app_id = await asyncio.to_thread(client.create_and_upload_win32_app, token, pkg_arg, app_info)
                    store.add_item(
                        "history", {"kind": "intune_upload", "file_name": orig_name, "app_id": app_id}, state=state
                    )
                    await _notify("Intune Win32 Uploaded", orig_name)
                    return {"ok": True, "app_id": app_id, "kind": "win32", "filename": orig_name}
                except Exception as exc:  # noqa: BLE001
                    _LOGGER.warning("SwitchCraft Intune Win32 upload failed: %s", exc)
                    return JSONResponse({"error": "graph_error", "message": "Graph API request failed"}, status_code=502)

        body = await request.json()
        token, err = await resolve_graph_token_async(body, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        artifact_id = str(body.get("artifact_id") or "").strip()
        app_info = dict(body.get("app_info") or {})
        if artifact_id:
            path = resolve_artifact_path(artifact_id, state)
            if path is None:
                return JSONResponse({"error": "artifact_not_found"}, status_code=404)
            try:
                pkg_meta = await asyncio.to_thread(inspect_intunewin_metadata, path)
                app_id = await asyncio.to_thread(client.create_and_upload_win32_app, token, pkg_meta, app_info)
                store.add_item(
                    "history", {"kind": "intune_upload", "artifact_id": artifact_id, "app_id": app_id}, state=state
                )
                await _notify("Intune Artifact Uploaded", pkg_meta.package_name)
                return {"ok": True, "app_id": app_id, "kind": "win32", "artifact_id": artifact_id}
            except Exception as exc:  # noqa: BLE001
                _LOGGER.warning("SwitchCraft Intune artifact upload failed: %s", exc)
                return JSONResponse({"error": "graph_error", "message": "Graph API request failed"}, status_code=502)
        return JSONResponse({"error": "missing_file_or_artifact"}, status_code=400)

    @router.patch("/intune/apps/{app_id}", dependencies=auth_deps)
    async def update_intune_app(app_id: str, request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        body = await request.json()
        client = get_intune_client(state)
        token, err = await resolve_graph_token_async(body, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        try:
            res = await asyncio.to_thread(client.update_app, token, app_id, dict(body.get("patch") or {}))
            return {"ok": True, "app": res}
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("SwitchCraft graph error: %s", exc)
            return JSONResponse({"error": "graph_error", "message": "Graph API request failed"}, status_code=502)

    @router.delete("/intune/apps/{app_id}", dependencies=auth_deps)
    async def delete_intune_app(app_id: str, request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        client = get_intune_client(state)
        token, err = await resolve_graph_token_async({"token": request.headers.get("X-Graph-Token", "")}, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        try:
            return {"ok": bool(await asyncio.to_thread(client.delete_app, token, app_id))}
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("SwitchCraft graph error: %s", exc)
            return JSONResponse({"error": "graph_error", "message": "Graph API request failed"}, status_code=502)

    @router.get("/intune/apps/{app_id}/assignments", dependencies=auth_deps)
    async def list_intune_assignments(app_id: str, request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        client = get_intune_client(state)
        token, err = await resolve_graph_token_async({"token": request.headers.get("X-Graph-Token", "")}, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        try:
            items = await asyncio.to_thread(client.list_app_assignments, token, app_id)
            return {"ok": True, "assignments": items}
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("SwitchCraft graph error: %s", exc)
            return JSONResponse({"error": "graph_error", "message": "Graph API request failed"}, status_code=502)

    @router.delete("/intune/apps/{app_id}/assignments/{assignment_id}", dependencies=auth_deps)
    async def delete_intune_assignment(app_id: str, assignment_id: str, request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        client = get_intune_client(state)
        token, err = await resolve_graph_token_async({"token": request.headers.get("X-Graph-Token", "")}, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        try:
            return {"ok": bool(await asyncio.to_thread(client.delete_app_assignment, token, app_id, assignment_id))}
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("SwitchCraft graph error: %s", exc)
            return JSONResponse({"error": "graph_error", "message": "Graph API request failed"}, status_code=502)

    @router.post("/intune/apps/{app_id}/supersedence", dependencies=auth_deps)
    async def add_intune_supersedence(app_id: str, request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        body = await request.json()
        client = get_intune_client(state)
        token, err = await resolve_graph_token_async(body, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        try:
            res = await asyncio.to_thread(
                client.add_supersedence,
                token,
                app_id,
                str(body["parent_app_id"]),
                uninstall_previous=bool(body.get("uninstall_previous", True)),
            )
            return {"ok": True, "supersedence": res}
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("SwitchCraft graph error: %s", exc)
            return JSONResponse({"error": "graph_error", "message": "Graph API request failed"}, status_code=502)

    @router.get("/intune/scripts", dependencies=auth_deps)
    async def list_intune_scripts(request: Request, kind: str = "powershell") -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        client = get_intune_client(state)
        token, err = await resolve_graph_token_async(
            {"token": request.headers.get("X-Graph-Token", "")}, state, client=client
        )
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        try:
            scripts = await asyncio.to_thread(client.list_scripts, token, kind=kind)
            return {"ok": True, "scripts": [_normalize_graph_script(s) if isinstance(s, dict) else s for s in scripts]}
        except ValueError as exc:
            _LOGGER.warning("SwitchCraft invalid kind: %s", exc)
            return JSONResponse({"error": "invalid_kind", "message": "Invalid resource kind"}, status_code=400)
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("SwitchCraft graph error: %s", exc)
            return JSONResponse({"error": "graph_error", "message": "Graph API request failed"}, status_code=502)

    @router.post("/intune/scripts", dependencies=auth_deps)
    async def create_intune_script(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        body = await request.json()
        client = get_intune_client(state)
        token, err = await resolve_graph_token_async(body, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        kind = str(body.get("kind") or "powershell").strip().lower()
        name = str(body.get("name") or "").strip()
        desc = str(body.get("description") or "")
        run_as = str(body.get("run_as_account") or "system")
        if not name:
            return JSONResponse({"error": "missing_field", "message": "name is required"}, status_code=400)
        try:
            if kind == "powershell":
                res = await asyncio.to_thread(
                    client.create_powershell_script,
                    token,
                    name,
                    desc,
                    str(body.get("script_content") or ""),
                    run_as_account=run_as,
                )
            elif kind == "remediation":
                res = await asyncio.to_thread(
                    client.create_remediation_script,
                    token,
                    name,
                    desc,
                    str(body.get("detection_content") or ""),
                    str(body.get("remediation_content") or ""),
                    run_as_account=run_as,
                )
            elif kind == "macos":
                res = await asyncio.to_thread(
                    client.create_macos_shell_script,
                    token,
                    name,
                    desc,
                    str(body.get("script_content") or ""),
                    run_as_account=run_as,
                )
            else:
                return JSONResponse({"error": "invalid_kind"}, status_code=400)
            return {"ok": True, "script": res}
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("SwitchCraft graph error: %s", exc)
            return JSONResponse({"error": "graph_error", "message": "Graph API request failed"}, status_code=502)

    @router.delete("/intune/scripts/{script_id}", dependencies=auth_deps)
    async def delete_intune_script(script_id: str, request: Request, kind: str = "powershell") -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        client = get_intune_client(state)
        token, err = await resolve_graph_token_async({"token": request.headers.get("X-Graph-Token", "")}, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        try:
            return {"ok": bool(await asyncio.to_thread(client.delete_script, token, script_id, kind=kind))}
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("SwitchCraft graph error: %s", exc)
            return JSONResponse({"error": "graph_error", "message": "Graph API request failed"}, status_code=502)

    @router.get("/intune/github-scripts", dependencies=auth_deps)
    async def list_github_scripts(repo: str = "FaserF/SwitchCraft", path: str = "scripts") -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        client = get_intune_client(state)
        try:
            return {"ok": True, "scripts": await asyncio.to_thread(client.list_github_scripts, repo, path)}
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("SwitchCraft github error: %s", exc)
            return JSONResponse({"error": "github_error", "message": "GitHub API request failed"}, status_code=502)

    @router.get("/intune/permissions", dependencies=auth_deps)
    async def check_intune_permissions(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        client = get_intune_client(state)
        token, err = await resolve_graph_token_async({"token": request.headers.get("X-Graph-Token", "")}, state, client=client)
        if not token:
            return JSONResponse({"error": "missing_credentials", "message": err}, status_code=400)
        return {"ok": True, **client.verify_token_permissions(token)}

    @router.get("/intune/news", dependencies=auth_deps)
    async def get_intune_news(limit: int = 8) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        client = get_intune_client(state)
        return {"ok": True, "items": await asyncio.to_thread(client.fetch_intune_news, limit=limit)}

    register_crud_routes(router, state, store, auth_deps, _gate)
    register_studio_routes(router, state, store, agents, auth_deps)
    register_windows_relay_routes(router, agents, auth_deps, _gate)

# SPDX-License-Identifier: GPL-3.0-only
"""SwitchCraft Studio routes: dashboard, Winget tools, stacks deploy, CSV, AI chat, Gist & IssueOps."""

from __future__ import annotations

import asyncio
import csv
import io
import logging
import time
from collections import Counter
from typing import Any

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse, Response

from .core_loader import get_switchcraft_secret, is_switchcraft_enabled, load_packaging_core
from .ops import list_artifacts, request_ai_suggestion
from .storage import SwitchCraftStore
from .windows_relay import WindowsAgentRegistry

_LOGGER = logging.getLogger("switchcraft.routes_studio")


def _disabled() -> JSONResponse:
    return JSONResponse(
        status_code=503,
        content={"error": "switchcraft_disabled", "message": "SwitchCraft is disabled."},
    )


def register_studio_routes(
    router: APIRouter,
    state: Any,
    store: SwitchCraftStore,
    agents: WindowsAgentRegistry,
    auth_deps: list[Any],
) -> None:
    """Attach Dashboard, Winget extra, Stack deploy, History CSV, AI Chat, Gist & IssueOps."""

    def _gate() -> JSONResponse | None:
        return None if is_switchcraft_enabled(state) else _disabled()

    @router.get("/dashboard", dependencies=auth_deps)
    async def switchcraft_dashboard() -> Any:
        if (resp := _gate()) is not None:
            return resp
        history = store.list_items("history", state=state)
        library = store.list_items("library", state=state)
        stacks = store.list_items("stacks", state=state)
        artifacts = list_artifacts(state=state)
        type_counts = Counter(str(h.get("installer_type") or h.get("kind") or "other") for h in history)
        day_counts: Counter[str] = Counter()
        now = time.time()
        for entry in history:
            raw_val = entry.get("created_at") or entry.get("timestamp")
            try:
                raw_ts = float(raw_val) if raw_val is not None else now
            except (TypeError, ValueError):
                from datetime import datetime

                try:
                    raw_ts = datetime.fromisoformat(str(raw_val).replace("Z", "+00:00")).timestamp()
                except ValueError:
                    raw_ts = now
            ts_s = raw_ts / 1000.0 if raw_ts > 1e12 else raw_ts
            if now - ts_s <= 30 * 86_400:
                day_key = time.strftime("%Y-%m-%d", time.gmtime(ts_s))
                day_counts[day_key] += 1
        return {
            "ok": True,
            "totals": {
                "history": len(history),
                "library": len(library),
                "stacks": len(stacks),
                "artifacts": len(artifacts),
                "artifact_bytes": sum(int(a.get("size_bytes") or 0) for a in artifacts),
                "windows_agents_online": len(agents.list_online()),
            },
            "installer_breakdown": dict(type_counts.most_common(12)),
            "daily_activity": [{"date": d, "count": c} for d, c in sorted(day_counts.items())],
            "recent_history": history[:10],
            "artifacts": artifacts[:20],
        }

    @router.post("/winget/hash-url", dependencies=auth_deps)
    async def winget_hash_url(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.clients.winget_client import compute_remote_installer_sha256

        body = await request.json()
        url = str(body.get("url") or "").strip()
        if not url:
            return JSONResponse({"error": "url is required"}, status_code=400)
        try:
            data = await asyncio.to_thread(compute_remote_installer_sha256, url)
            return {"ok": True, **data}
        except ValueError as exc:
            _LOGGER.warning("SwitchCraft studio invalid url: %s", exc)
            return JSONResponse({"ok": False, "error": "invalid_url", "message": "Invalid or disallowed URL"}, status_code=400)
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("SwitchCraft studio hash failed: %s", exc)
            return JSONResponse({"ok": False, "error": "hash_failed", "message": "Failed to compute remote hash"}, status_code=502)

    @router.post("/winget/export", dependencies=auth_deps)
    async def winget_export(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.clients.winget_client import build_winget_export_json

        body = await request.json()
        ids = [str(i) for i in (body.get("package_ids") or []) if str(i).strip()]
        if not ids:
            return JSONResponse({"error": "package_ids is required"}, status_code=400)
        return {"ok": True, "export": build_winget_export_json(ids)}

    @router.post("/stacks/{stack_id}/deploy", dependencies=auth_deps)
    async def deploy_stack(stack_id: str, request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        items = await asyncio.to_thread(store.list_items, "stacks", state)
        stack = next((s for s in items if str(s.get("id")) == stack_id), None)
        if stack is None:
            return JSONResponse({"ok": False, "error": "stack_not_found"}, status_code=404)
        body = await request.json()
        mode = str(body.get("mode") or "script").strip().lower()
        packages = [
            str(p).strip()
            for p in (stack.get("packages") or stack.get("app_ids") or stack.get("items") or [])
            if str(p).strip()
        ]
        if mode == "windows_relay":
            results: list[dict[str, Any]] = []
            for pkg_id in packages:
                code, env = await agents.dispatch(
                    "winget_install",
                    {"id": pkg_id, "silent": True},
                    preferred_agent_id=str(body.get("agent_id") or "").strip() or None,
                )
                results.append({"id": pkg_id, "status_code": code, "response": env})
            store.add_item(
                "history",
                {"kind": "stack_deploy", "stack_id": stack_id, "mode": mode, "count": len(packages)},
                state=state,
            )
            return {"ok": all(r["status_code"] == 200 for r in results), "mode": mode, "results": results}

        lines = ["# SwitchCraft Stack Deployment Script", "$ErrorActionPreference = 'Stop'"]
        for pkg_id in packages:
            escaped = pkg_id.replace("'", "''")
            lines.append(
                f"winget install --id '{escaped}' --exact --silent --accept-package-agreements --accept-source-agreements"
            )
        script = "\n".join(lines) + "\n"
        store.add_item(
            "history",
            {"kind": "stack_deploy", "stack_id": stack_id, "mode": "script", "count": len(packages)},
            state=state,
        )
        return {"ok": True, "mode": "script", "filename": f"deploy-{stack_id}.ps1", "script": script}

    @router.get("/history/export.csv", dependencies=auth_deps)
    async def export_history_csv() -> Any:
        if (resp := _gate()) is not None:
            return resp
        rows = await asyncio.to_thread(store.list_items, "history", state)
        buf = io.StringIO()
        cols = ["id", "kind", "file_name", "installer_type", "product_name", "product_version", "sha256", "created_at"]
        writer = csv.DictWriter(buf, fieldnames=cols, extrasaction="ignore")
        writer.writeheader()
        for row in rows:
            writer.writerow(row)
        return Response(
            content=buf.getvalue(),
            media_type="text/csv; charset=utf-8",
            headers={"Content-Disposition": 'attachment; filename="switchcraft-history.csv"'},
        )

    @router.post("/ai/chat", dependencies=auth_deps)
    async def ai_chat(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        body = await request.json()
        messages = list(body.get("messages") or [])
        context = body.get("context") if isinstance(body.get("context"), dict) else {}
        if not messages:
            return JSONResponse({"ok": False, "error": "messages_required"}, status_code=400)
        last_prompt = str(messages[-1].get("content") or "") if isinstance(messages[-1], dict) else ""
        status, res = await request_ai_suggestion(state, {"prompt": last_prompt, "context": context})
        if status == 200 and res.get("ok"):
            return {"ok": True, "reply": res.get("suggestion") or res.get("rationale") or "", "source": "omniroute"}
        if load_packaging_core():
            from faserf_packaging.ai_advisor import advise_packaging

            fallback = advise_packaging(messages, context)
            return {"ok": True, **fallback}
        return JSONResponse(res, status_code=status)

    @router.get("/gist-sync/status", dependencies=auth_deps)
    async def gist_sync_status() -> Any:
        if (resp := _gate()) is not None:
            return resp
        token = get_switchcraft_secret("github_gist_token", state)
        return {"ok": True, "configured": bool(token)}

    @router.post("/gist-sync/push", dependencies=auth_deps)
    async def gist_sync_push(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.clients.gist_sync import GistSyncClient

        body = await request.json()
        token = str(body.get("token") or get_switchcraft_secret("github_gist_token", state)).strip()
        if not token:
            return JSONResponse({"ok": False, "error": "missing_gist_token"}, status_code=400)
        snapshot = {
            "library": store.list_items("library", state=state),
            "stacks": store.list_items("stacks", state=state),
            "history": store.list_items("history", state=state)[:200],
        }
        try:
            res = await asyncio.to_thread(GistSyncClient().push_snapshot, token, snapshot, gist_id=body.get("gist_id"))
            return {"ok": True, **res}
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("SwitchCraft gist push failed: %s", exc)
            return JSONResponse({"ok": False, "error": "gist_push_failed", "message": "Gist push failed"}, status_code=502)

    @router.post("/gist-sync/pull", dependencies=auth_deps)
    async def gist_sync_pull(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.clients.gist_sync import GistSyncClient

        body = await request.json()
        token = str(body.get("token") or get_switchcraft_secret("github_gist_token", state)).strip()
        if not token:
            return JSONResponse({"ok": False, "error": "missing_gist_token"}, status_code=400)
        try:
            res = await asyncio.to_thread(GistSyncClient().pull_snapshot, token, gist_id=body.get("gist_id"))
            if res is None:
                return JSONResponse({"ok": False, "error": "gist_not_found"}, status_code=404)
            snap = res.get("snapshot") or {}
            imported = 0
            for col in ("library", "stacks", "history"):
                if isinstance(snap.get(col), list):
                    existing_ids = {str(x.get("id")) for x in store.list_items(col, state=state) if x.get("id")}
                    for item in snap[col]:
                        if not isinstance(item, dict):
                            continue
                        item_id = str(item.get("id") or "")
                        if item_id and item_id in existing_ids:
                            continue
                        store.add_item(col, item, state=state)
                        if item_id:
                            existing_ids.add(item_id)
                        imported += 1
            return {"ok": True, "imported": imported, **res}
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("SwitchCraft gist pull failed: %s", exc)
            return JSONResponse({"ok": False, "error": "gist_pull_failed", "message": "Gist pull failed"}, status_code=502)

    @router.post("/gist-sync/device-start", dependencies=auth_deps)
    async def gist_device_start(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.clients.gist_sync import GistSyncClient

        body = await request.json()
        client_id = str(body.get("client_id") or "").strip()
        if not client_id:
            return JSONResponse({"ok": False, "error": "client_id_required"}, status_code=400)
        return {"ok": True, **(await asyncio.to_thread(GistSyncClient().start_device_flow, client_id))}

    @router.post("/gist-sync/device-poll", dependencies=auth_deps)
    async def gist_device_poll(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.clients.gist_sync import GistSyncClient

        body = await request.json()
        client_id = str(body.get("client_id") or "").strip()
        device_code = str(body.get("device_code") or "").strip()
        if not client_id or not device_code:
            return JSONResponse({"ok": False, "error": "client_id_and_device_code_required"}, status_code=400)
        return {"ok": True, **(await asyncio.to_thread(GistSyncClient().poll_device_flow, client_id, device_code))}

    @router.post("/community-switches/contribute", dependencies=auth_deps)
    async def community_contribute(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.clients.gist_sync import build_issueops_switch_contribution

        body = await request.json()
        return {"ok": True, **build_issueops_switch_contribution(body)}

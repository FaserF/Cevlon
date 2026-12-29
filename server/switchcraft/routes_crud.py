# SPDX-License-Identifier: GPL-3.0-only
"""Non-blocking SwitchCraft History, Library, and Stacks CRUD routes."""

from __future__ import annotations

import asyncio
from typing import Any

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse

from .storage import SwitchCraftStore


def register_crud_routes(
    router: APIRouter,
    state: Any,
    store: SwitchCraftStore,
    auth_deps: list[Any],
    gate_fn: Any,
) -> None:
    """Attach async-safe CRUD endpoints for ``history``, ``library``, and ``stacks``."""

    def _register_collection(
        name: str,
        *,
        id_param: str = "item_id",
        allow_update: bool = False,
        allow_clear: bool = False,
        max_items: int | None = None,
    ) -> None:
        @router.get(f"/{name}", dependencies=auth_deps, name=f"sc_list_{name}")
        async def _list() -> Any:
            if (resp := gate_fn()) is not None:
                return resp
            items = await asyncio.to_thread(store.list_items, name, state)
            return {"ok": True, "items": items}

        @router.post(f"/{name}", dependencies=auth_deps, name=f"sc_create_{name}")
        async def _create(request: Request) -> Any:
            if (resp := gate_fn()) is not None:
                return resp
            try:
                body = await request.json()
            except ValueError:
                return JSONResponse({"ok": False, "error": "invalid_json"}, status_code=400)
            payload = body if isinstance(body, dict) else {"value": body}
            item = await asyncio.to_thread(
                lambda: store.add_item(name, payload, state=state, max_items=max_items)
            )
            return JSONResponse({"ok": True, "item": item}, status_code=201)

        if allow_update:

            @router.put(f"/{name}/{{{id_param}}}", dependencies=auth_deps, name=f"sc_update_{name}")
            async def _update(request: Request) -> Any:
                if (resp := gate_fn()) is not None:
                    return resp
                item_id = str(request.path_params[id_param])
                try:
                    body = await request.json()
                except ValueError:
                    return JSONResponse({"ok": False, "error": "invalid_json"}, status_code=400)
                updates = body if isinstance(body, dict) else {}
                updated = await asyncio.to_thread(
                    lambda: store.update_item(name, item_id, updates, state=state)
                )
                if updated is None:
                    return JSONResponse({"ok": False, "error": "not_found"}, status_code=404)
                return {"ok": True, "item": updated}

        @router.delete(f"/{name}/{{{id_param}}}", dependencies=auth_deps, name=f"sc_delete_{name}")
        async def _delete(request: Request) -> Any:
            if (resp := gate_fn()) is not None:
                return resp
            item_id = str(request.path_params[id_param])
            deleted = await asyncio.to_thread(lambda: store.delete_item(name, item_id, state=state))
            if not deleted:
                return JSONResponse({"ok": False, "error": "not_found"}, status_code=404)
            return {"ok": True, "deleted": item_id}

        if allow_clear:

            @router.delete(f"/{name}", dependencies=auth_deps, name=f"sc_clear_{name}")
            async def _clear() -> Any:
                if (resp := gate_fn()) is not None:
                    return resp
                removed = await asyncio.to_thread(lambda: store.clear(name, state=state))
                return {"ok": True, "removed": removed}

    _register_collection("history", id_param="item_id", allow_update=False, allow_clear=True, max_items=500)
    _register_collection("library", id_param="item_id", allow_update=True)
    _register_collection("stacks", id_param="stack_id", allow_update=True)

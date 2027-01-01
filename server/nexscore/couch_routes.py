# SPDX-License-Identifier: GPL-3.0-only
"""Jackbox-style Couch Multiplayer routes using room-scoped HMAC-SHA256 guest tokens.

CRITICAL SECURITY INVARIANT:
`guest_token` is accepted ONLY inside `/api/v1/nexscore/couch/{room_code}/*` endpoints
and strictly scoped to that single active room. It never grants access to Smart Home,
Media, Hermes, or other rooms.
"""

from __future__ import annotations

import importlib.util
import logging
import os
import sys
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends, Request
from fastapi.responses import JSONResponse

from .core import is_nexscore_enabled

_LOGGER = logging.getLogger("nexscore.couch")


def _load_couch_sdk() -> Any:
    try:
        from faserf_addon_sdk import couch_multiplayer as mod

        return mod
    except ImportError:
        sdk_file = (
            Path(__file__).resolve().parents[3]
            / "repo-template"
            / "packages"
            / "faserf-addon-sdk"
            / "src"
            / "faserf_addon_sdk"
            / "couch_multiplayer.py"
        )
        spec = importlib.util.spec_from_file_location("_faserf_couch_multiplayer", sdk_file)
        if spec is None or spec.loader is None:
            raise ImportError(f"Unable to locate couch_multiplayer SDK at {sdk_file}") from None
        mod = importlib.util.module_from_spec(spec)
        sys.modules[spec.name] = mod
        spec.loader.exec_module(mod)
        return mod


_COUCH_SDK = _load_couch_sdk()
CouchRoomHub = _COUCH_SDK.CouchRoomHub
ScopedRoomTokenSigner = _COUCH_SDK.ScopedRoomTokenSigner
build_join_bundle = _COUCH_SDK.build_join_bundle

PRIVATE_HAND_GAMES: frozenset[str] = frozenset(
    {
        "wizard_digital",
        "qwixx_digital",
        "kniffel_digital",
        "arschloch_digital",
        "phase10_digital",
        "romme_digital",
        "schafkopf_digital",
        "connect4",
        "checkers",
        "reversi",
        "ultimate_ttt",
        "sudoku",
    }
)


def interaction_mode_for(game_id: str) -> str:
    return "private_hand_or_move" if game_id in PRIVATE_HAND_GAMES else "vip_remote_and_spectator"


def build_couch_router(state: Any = None, auth_deps: list[Any] | None = None) -> APIRouter:
    router = APIRouter(prefix="/couch", tags=["nexscore-couch"])
    host_deps = auth_deps or [Depends(lambda: None)]
    env_secret = os.getenv("NEXSCORE_COUCH_SECRET", "").strip()
    signer = ScopedRoomTokenSigner(env_secret if len(env_secret) >= 16 else None)
    hub: CouchRoomHub = getattr(state, "nexscore_couch_hub", None) or CouchRoomHub(signer=signer)
    if state is not None and not hasattr(state, "nexscore_couch_hub"):
        try:
            state.nexscore_couch_hub = hub
        except (AttributeError, TypeError) as exc:
            _LOGGER.debug("State object does not accept nexscore_couch_hub attribute: %s", exc)

    def _gate() -> JSONResponse | None:
        return None if is_nexscore_enabled(state) else JSONResponse({"error": "nexscore_disabled"}, status_code=503)

    def _extract_guest_token(request: Request) -> str:
        hdr = request.headers.get("X-Couch-Guest-Token", "").strip()
        if hdr:
            return hdr
        return (request.query_params.get("guest_token") or "").strip()

    @router.post("/rooms", dependencies=host_deps)
    async def create_couch_room(request: Request) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        try:
            body = await request.json()
        except ValueError:
            body = {}
        game_id = str(body.get("game_id") or "connect4").strip().lower()
        host_id = str(body.get("host_id") or "host_tv").strip()[:48]
        base_url = str(body.get("hub_base_url") or str(request.base_url)).rstrip("/")
        owner_repo = os.getenv("APP_REPO_SLUG", "FaserF/Cevlon")
        mode = interaction_mode_for(game_id)
        room = hub.create_room(game_id=game_id, host_id=host_id, interaction_mode=mode)
        guest_token = hub.issue_guest_token(room.room_code, role_scope="player_seat")
        bundle = build_join_bundle(base_url, room.room_code, guest_token, room.expires_epoch_sec, owner_repo=owner_repo)
        return {
            "ok": True,
            "roomCode": room.room_code,
            "gameId": room.game_id,
            "interactionMode": room.interaction_mode,
            "joinBundle": bundle,
            "guestToken": guest_token,
            "seats": [s.to_dict() for s in room.seats.values()],
        }

    @router.post("/rooms/{room_code}/rotate-token", dependencies=host_deps)
    async def rotate_token(room_code: str, request: Request) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        try:
            hub.rotate_room_nonce(room_code)
            tok = hub.issue_guest_token(room_code)
            room = hub.get_room(room_code)
            if room is None:
                return JSONResponse({"error": "room_not_found"}, status_code=404)
            base_url = str(request.base_url).rstrip("/")
            owner_repo = os.getenv("APP_REPO_SLUG", "FaserF/Cevlon")
            bundle = build_join_bundle(base_url, room.room_code, tok, room.expires_epoch_sec, owner_repo=owner_repo)
            return {"ok": True, "guestToken": tok, "joinBundle": bundle}
        except KeyError:
            return JSONResponse({"error": "room_not_found"}, status_code=404)

    @router.get("/rooms/{room_code}/guest-info")
    async def guest_info(room_code: str, request: Request, seat_id: str | None = None) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        tok = _extract_guest_token(request)
        if hub.verify_guest_token(room_code, tok) is None:
            return JSONResponse({"error": "invalid_or_expired_guest_token"}, status_code=401)
        view = hub.view_for_seat(room_code, seat_id)
        if view is None:
            return JSONResponse({"error": "room_not_found"}, status_code=404)
        return {"ok": True, **view}

    @router.post("/rooms/{room_code}/seat-claim")
    async def seat_claim(room_code: str, request: Request) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        tok = _extract_guest_token(request)
        claims = hub.verify_guest_token(room_code, tok)
        if claims is None:
            return JSONResponse({"error": "invalid_or_expired_guest_token"}, status_code=401)
        try:
            body = await request.json()
        except ValueError:
            return JSONResponse({"error": "invalid_json"}, status_code=400)
        seat_id = str(body.get("seat_id") or "").strip()[:48]
        display_name = str(body.get("display_name") or "Player").strip()[:48]
        if not seat_id:
            return JSONResponse({"error": "missing_seat_id"}, status_code=400)
        try:
            seat = hub.claim_seat(
                room_code=room_code,
                seat_id=seat_id,
                display_name=display_name,
                avatar_color=str(body.get("avatar_color") or "#7C3AED"),
                emoji=str(body.get("emoji") or "🎮")[:4],
                requested_role=str(body.get("role") or claims.role_scope),
            )
        except KeyError:
            return JSONResponse({"error": "room_not_found"}, status_code=404)
        return {"ok": True, "seat": seat.to_dict()}

    @router.post("/rooms/{room_code}/state", dependencies=host_deps)
    async def push_stage_state(room_code: str, request: Request) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        room = hub.get_room(room_code)
        if room is None:
            return JSONResponse({"error": "room_not_found"}, status_code=404)
        try:
            body = await request.json()
        except ValueError:
            return JSONResponse({"error": "invalid_json"}, status_code=400)
        if isinstance(body.get("game_id"), str) and body["game_id"].strip():
            room.game_id = body["game_id"].strip().lower()
            room.interaction_mode = interaction_mode_for(room.game_id)
        if isinstance(body.get("public_state"), dict):
            room.public_state = body["public_state"]
        if isinstance(body.get("private_seat_states"), dict):
            room.private_seat_states = {
                str(k): v for k, v in body["private_seat_states"].items() if isinstance(v, dict)
            }
        return {"ok": True, "roomCode": room.room_code, "interactionMode": room.interaction_mode}

    @router.post("/rooms/{room_code}/action")
    async def submit_guest_action(room_code: str, request: Request) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        tok = _extract_guest_token(request)
        if hub.verify_guest_token(room_code, tok) is None:
            return JSONResponse({"error": "invalid_or_expired_guest_token"}, status_code=401)
        try:
            body = await request.json()
        except ValueError:
            return JSONResponse({"error": "invalid_json"}, status_code=400)
        seat_id = str(body.get("seat_id") or "").strip()
        action_type = str(body.get("action_type") or "").strip()
        if not seat_id or not action_type:
            return JSONResponse({"error": "missing_seat_or_action"}, status_code=400)
        ok, reason = hub.authorize_action(room_code, seat_id)
        if not ok:
            status = 429 if reason == "rate_limited" else 403 if reason == "spectator_read_only" else 404
            return JSONResponse({"error": reason}, status_code=status)
        room = hub.get_room(room_code)
        assert room is not None
        pending = room.public_state.setdefault("pending_actions", [])
        if isinstance(pending, list):
            pending.append({"seatId": seat_id, "actionType": action_type, "payload": body.get("payload") or {}})
            if len(pending) > 50:
                del pending[:-50]
        return {"ok": True, "accepted": True, "seatId": seat_id, "actionType": action_type}

    @router.delete("/rooms/{room_code}", dependencies=host_deps)
    async def close_couch_room(room_code: str) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        closed = hub.close_room(room_code)
        return {"ok": closed, "roomCode": room_code.strip().upper()}

    return router

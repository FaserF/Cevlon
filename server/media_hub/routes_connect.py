# SPDX-License-Identifier: GPL-3.0-only
"""Spotify-Connect-style Media Hub Connect REST & WebSocket routes."""

from __future__ import annotations

import asyncio
import logging
import os
from typing import Any

from fastapi import APIRouter, Depends, HTTPException, WebSocket, WebSocketDisconnect
from pydantic import BaseModel, Field

from .connect_hub import MediaHubConnectRegistry, SpotifyConnectClient

_LOGGER = logging.getLogger("media_hub.routes_connect")


class ConnectRegisterRequest(BaseModel):
    device_id: str
    name: str
    device_type: str = "speaker"
    protocol: str = "media_hub_connect"
    capabilities: list[str] = Field(default_factory=list)
    supports_audio_only: bool = False
    audio_only: bool = False
    volume: float | None = None
    is_playing: bool = False
    host: str = ""
    port: int | None = None
    playback: dict[str, Any] | None = None


class ConnectTransferRequest(BaseModel):
    target_device_id: str
    source_device_id: str | None = None
    position_ms: int | None = None
    queue: list[dict[str, Any]] | None = None
    track: dict[str, Any] | None = None
    play: bool = True


class ConnectCommandRequest(BaseModel):
    command: str
    target_device_id: str | None = None
    value: Any = None


def get_connect_registry(state: Any) -> MediaHubConnectRegistry:
    reg = getattr(state, "connect_registry", None)
    if isinstance(reg, MediaHubConnectRegistry):
        return reg

    def _spotify_token() -> str:
        sync_store = getattr(state, "account_sync", None)
        if sync_store is not None and hasattr(sync_store, "get_token"):
            return str(sync_store.get_token("spotify") or "")
        return ""

    reg = MediaHubConnectRegistry(spotify_client=SpotifyConnectClient(token_provider=_spotify_token))
    try:
        state.connect_registry = reg
    except Exception:  # noqa: BLE001
        _LOGGER.debug("State object does not allow setting connect_registry attribute")
    return reg


def _collect_cast_targets(state: Any) -> tuple[list[dict[str, Any]], list[dict[str, Any]], list[dict[str, Any]]]:
    chromecasts: list[dict[str, Any]] = []
    airplays: list[dict[str, Any]] = []
    dlnas: list[dict[str, Any]] = []
    hub = getattr(state, "handoff_hub", None)
    if hub is not None:
        ap = getattr(hub, "airplay", None)
        if ap is not None and hasattr(ap, "_devices"):
            airplays = [d.to_target_dict() for d in ap._devices.values()]
        dl = getattr(hub, "dlna", None)
        if dl is not None and hasattr(dl, "list_cached"):
            dlnas = [d.to_target_dict() for d in dl.list_cached()]
    audio = getattr(state, "audio", None)
    if audio is not None and hasattr(audio, "cached_chromecasts"):
        chromecasts = list(audio.cached_chromecasts or [])
    return chromecasts, airplays, dlnas


def _spotify_tier_info(state: Any) -> tuple[str, bool, str]:
    vault = getattr(state, "vault", None)
    meta: dict[str, Any] = {}
    if vault is not None and hasattr(vault, "get_provider"):
        try:
            meta = vault.get_provider("spotify") or {}
        except (KeyError, ValueError, OSError):
            meta = {}
    raw = str(meta.get("account_tier") or meta.get("product") or "free").strip().lower()
    is_prem = raw == "premium"
    return ("premium" if is_prem else "free", is_prem, "hybrid_spotify_and_cevlon" if is_prem else "cevlon_connect")


def _sync_playback_hub_devices(state: Any, reg: MediaHubConnectRegistry) -> None:
    hub = getattr(state, "playback_hub", None)
    devs = getattr(hub, "_devices", None)
    live_by_id: dict[str, dict[str, Any]] = {}
    if hub is not None and hasattr(hub, "list_live_activities"):
        for la in hub.list_live_activities() or []:
            did = str(la.get("device_id") or la.get("source_device_id") or "").strip()
            if did and la.get("active", True):
                live_by_id[did] = la
    seen: set[str] = set()
    if isinstance(devs, dict):
        for dev_id, d in list(devs.items()):
            if not isinstance(d, dict) or not dev_id:
                continue
            seen.add(dev_id)
            la = live_by_id.get(dev_id)
            app = str((la or {}).get("app_label") or (la or {}).get("app_id") or d.get("active_app") or "").strip()
            la_state = str((la or {}).get("state") or "").lower()
            active_state = la_state if la_state in ("playing", "paused") else str(d.get("active_state") or "idle")
            is_playing = bool((la or {}).get("is_playing", d.get("is_playing", False)))
            track = d.get("track")
            if not track and la and la.get("title"):
                track = {
                    "title": str(la.get("title") or ""),
                    "artist": str(la.get("subtitle") or ""),
                    "artwork_url": str(la.get("artwork_url") or ""),
                    "duration_ms": int(la.get("duration_ms") or 0),
                }
            reg.register_device(
                dev_id,
                str(d.get("device_name") or (la or {}).get("device_name") or dev_id),
                device_type=str(d.get("device_type") or (la or {}).get("device_type") or "peer"),
                protocol="media_hub_connect",
                capabilities=list(d.get("capabilities") or ["play", "pause", "next", "previous", "seek", "volume", "transfer"]),
                supports_audio_only=True,
                is_playing=is_playing,
                host=str(d.get("host") or ""),
                playback={
                    "track": track,
                    "position_ms": int((la or {}).get("position_ms") or d.get("position_ms") or 0),
                    "active_app": app,
                    "active_state": active_state,
                },
            )
    for dev_id, la in live_by_id.items():
        if dev_id in seen:
            continue
        app = str(la.get("app_label") or la.get("app_id") or "").strip()
        la_state = str(la.get("state") or ("playing" if la.get("is_playing") else "paused")).lower()
        track = None
        if la.get("title"):
            track = {
                "title": str(la.get("title") or ""),
                "artist": str(la.get("subtitle") or ""),
                "artwork_url": str(la.get("artwork_url") or ""),
                "duration_ms": int(la.get("duration_ms") or 0),
            }
        reg.register_device(
            dev_id,
            str(la.get("device_name") or dev_id),
            device_type=str(la.get("device_type") or "peer"),
            protocol="media_hub_connect",
            capabilities=["play", "pause", "next", "previous", "seek", "volume", "transfer"],
            supports_audio_only=True,
            is_playing=bool(la.get("is_playing", False)),
            host="",
            playback={
                "track": track,
                "position_ms": int(la.get("position_ms") or 0),
                "active_app": app,
                "active_state": la_state,
            },
        )


def build_connect_router(state: Any, get_user: Any) -> APIRouter:
    router = APIRouter()
    user_auth = [Depends(get_user)]

    @router.get("/api/v1/connect/devices", dependencies=user_auth)
    async def list_connect_devices(refresh: bool = False) -> dict[str, Any]:
        reg = get_connect_registry(state)
        _sync_playback_hub_devices(state, reg)
        account_tier, is_premium, connect_mode = _spotify_tier_info(state)
        chromecasts, airplays, dlnas = _collect_cast_targets(state)
        if refresh and hasattr(getattr(state, "audio", None), "discover_chromecasts"):
            chromecasts = await asyncio.to_thread(state.audio.discover_chromecasts, 2.5, force_refresh=True)
        payload = await reg.list_unified_devices(
            chromecasts=chromecasts,
            airplay_devices=airplays,
            dlna_devices=dlnas,
        )
        payload["account_tier"] = account_tier
        payload["is_premium"] = is_premium
        payload["connect_mode"] = connect_mode
        if not is_premium and isinstance(payload.get("devices"), list):
            payload["devices"] = [d for d in payload["devices"] if d.get("protocol") != "spotify_connect"]
        return payload

    @router.post("/api/v1/connect/register", dependencies=user_auth)
    async def register_connect_device(req: ConnectRegisterRequest) -> dict[str, Any]:
        reg = get_connect_registry(state)
        dev = reg.register_device(
            req.device_id,
            req.name,
            device_type=req.device_type,
            protocol=req.protocol,
            capabilities=req.capabilities,
            supports_audio_only=req.supports_audio_only,
            audio_only=req.audio_only,
            volume=req.volume,
            is_playing=req.is_playing,
            host=req.host,
            port=req.port,
            playback=req.playback,
        )
        return {"ok": True, "device": dev.to_dict()}

    @router.post("/api/v1/connect/transfer", dependencies=user_auth)
    async def transfer_connect_playback(req: ConnectTransferRequest) -> dict[str, Any]:
        reg = get_connect_registry(state)
        _sync_playback_hub_devices(state, reg)
        _, is_premium, _ = _spotify_tier_info(state)
        if req.target_device_id.startswith("spotify:") and not is_premium:
            raise HTTPException(
                status_code=403,
                detail="spotify_premium_required: use Cevlon Connect devices instead.",
            )
        hub = getattr(state, "playback_hub", None)
        if hub is not None and not req.target_device_id.startswith("spotify:"):
            import json as _json

            track = dict(req.track or {})
            queue_list = list(req.queue or ([] if not track else [track]))
            payload_obj: dict[str, Any] = {
                "kind": "music_audio",
                "title": str(track.get("title") or "Music"),
                "subtitle": str(track.get("artist") or ""),
                "item_id": str(track.get("id") or ""),
                "stream_url": str(track.get("stream_url") or track.get("uri") or ""),
                "artwork_url": str(track.get("artwork_url") or track.get("artworkUrl") or ""),
                "duration_ms": int(track.get("duration_ms") or track.get("durationMs") or 0),
                "position_ms": max(0, int(req.position_ms or 0)),
                "is_playing": bool(req.play),
                "tracks_meta_json": _json.dumps(queue_list),
            }
            entry = hub.record_handoff(
                target_device=req.target_device_id,
                source_device=str(req.source_device_id or "connect"),
                user_id="owner",
                track=track or None,
                position_ms=payload_obj["position_ms"],
                is_playing=bool(req.play),
                payload=payload_obj,
            )
            await hub.broadcast_event("handoff", {"handoff": entry})
            await reg.transfer_playback(
                req.target_device_id,
                source_device_id=req.source_device_id,
                position_ms=req.position_ms,
                queue=req.queue,
                track=req.track,
                play=req.play,
            )
            return {"ok": True, "protocol": "media_hub_connect", "handoff": entry}
        res = await reg.transfer_playback(
            req.target_device_id,
            source_device_id=req.source_device_id,
            position_ms=req.position_ms,
            queue=req.queue,
            track=req.track,
            play=req.play,
        )
        if not res.get("ok"):
            raise HTTPException(status_code=404 if "not_found" in str(res.get("error")) else 400, detail=res.get("error"))
        return res

    @router.post("/api/v1/connect/command", dependencies=user_auth)
    async def connect_command(req: ConnectCommandRequest) -> dict[str, Any]:
        reg = get_connect_registry(state)
        _sync_playback_hub_devices(state, reg)
        hub = getattr(state, "playback_hub", None)
        target_id = str(req.target_device_id or "").strip()
        if hub is not None and target_id and not target_id.startswith("spotify:"):
            cmd_payload: dict[str, Any] = {"target_device": target_id, "action": req.command.lower()}
            if req.command.lower() == "seek" and isinstance(req.value, (int, float)):
                cmd_payload["position_ms"] = max(0, int(req.value))
            elif req.command.lower() == "volume" and isinstance(req.value, (int, float)):
                cmd_payload["volume"] = req.value
            elif req.value is not None:
                cmd_payload["value"] = req.value
            await hub.broadcast_event("remote_control", cmd_payload)
            return {"ok": True, "protocol": "media_hub_connect", "command": cmd_payload}
        res = await reg.send_command(req.command, target_device_id=req.target_device_id, value=req.value)
        if not res.get("ok"):
            raise HTTPException(status_code=400, detail=res.get("error"))
        return res

    @router.websocket("/api/v1/connect/ws/{device_id}")
    async def connect_ws(ws: WebSocket, device_id: str) -> None:
        auth = getattr(state, "auth", None)
        principal = None
        if auth is not None:
            sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
            principal = auth.resolve_request(ws, supervisor_token=sup_tok)
            if principal is None:
                tok = (ws.query_params.get("token") or "").strip()
                if tok and auth.verify_token(tok):
                    principal = True
        if principal is None:
            await ws.close(code=1008)
            return
        await ws.accept()
        reg = get_connect_registry(state)
        reg.attach_ws(device_id, ws.send_json)
        try:
            await ws.send_json({"type": "connect_hello", "device_id": device_id})
            while True:
                msg = await ws.receive_json()
                if not isinstance(msg, dict):
                    continue
                mtype = str(msg.get("type") or "").lower()
                if mtype == "heartbeat":
                    reg.register_device(
                        device_id,
                        str(msg.get("name") or device_id),
                        device_type=str(msg.get("device_type") or "speaker"),
                        supports_audio_only=bool(msg.get("supports_audio_only", False)),
                        audio_only=bool(msg.get("audio_only", False)),
                        is_playing=bool(msg.get("is_playing", False)),
                        volume=msg.get("volume") if isinstance(msg.get("volume"), (int, float)) else None,
                        playback=msg.get("playback") if isinstance(msg.get("playback"), dict) else None,
                    )
                elif mtype == "command":
                    await reg.send_command(
                        str(msg.get("command") or ""),
                        target_device_id=msg.get("target_device_id"),
                        value=msg.get("value"),
                    )
        except WebSocketDisconnect:
            _LOGGER.debug("Connect WS disconnected: %s", device_id)
        finally:
            reg.detach_ws(device_id)

    return router

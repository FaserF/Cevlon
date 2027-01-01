"""REST & WebSocket routes for WS2-WS4 synthesis features (vault, guest-claim, Together Mode, lyrics, SponsorBlock, catalog)."""

from __future__ import annotations

import io
import logging
import zipfile
from typing import Any

import httpx
from fastapi import APIRouter, Depends, HTTPException, WebSocket, WebSocketDisconnect
from fastapi.responses import StreamingResponse
from pydantic import BaseModel

from .catalog_hybrid import deduplicate_catalog_tracks, export_m3u_playlist
from .outbox import OutboxStore, apply_outbox_batch
from .sponsorblock import ALL_SPONSORBLOCK_CATEGORIES, SponsorSegment, evaluate_sponsor_action

_LOGGER = logging.getLogger("media_hub.routes_synthesis")


class VaultSecretBody(BaseModel):
    provider: str
    value: str
    note: str = ""
    expires_at: float | None = None


class RoomCreateBody(BaseModel):
    name: str = "Listening Room"
    queue_mode: str = "open_guest"


class RoomSyncBody(BaseModel):
    track_id: str = ""
    position_sec: float = 0.0
    playing: bool = False


class RoomReactBody(BaseModel):
    emoji: str


class LyricOffsetBody(BaseModel):
    offset_ms: int


def build_synthesis_router(state: Any, get_user: Any, get_admin: Any) -> APIRouter:
    router = APIRouter(tags=["synthesis"])
    user_auth = [Depends(get_user)]
    admin_auth = [Depends(get_admin)]

    # --- Provider Vault (WS2) ---
    @router.get("/api/v1/vault", dependencies=admin_auth)
    async def list_vault() -> dict[str, Any]:
        return {"entries": state.vault.list_masked()}

    @router.put("/api/v1/vault", dependencies=admin_auth)
    async def put_vault(body: VaultSecretBody) -> dict[str, Any]:
        try:
            saved = state.vault.set_secret(body.provider, body.value, expires_at=body.expires_at, note=body.note)
            return {"ok": True, "entry": saved}
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc

    @router.delete("/api/v1/vault/{provider}", dependencies=admin_auth)
    async def delete_vault(provider: str) -> dict[str, Any]:
        deleted = state.vault.delete_secret(provider)
        return {"ok": deleted}

    @router.get("/api/v1/vault/export", dependencies=admin_auth)
    async def export_vault() -> dict[str, Any]:
        return state.vault.export_encrypted()

    @router.post("/api/v1/vault/import", dependencies=admin_auth)
    async def import_vault(payload: dict[str, Any]) -> dict[str, Any]:
        return state.vault.import_sanitized(payload)

    # --- Guest Data Claim & Merge (WS2) ---
    @router.post("/api/v1/auth/claim-guest", dependencies=user_auth)
    async def claim_guest_data(payload: dict[str, Any], principal: Any = Depends(get_user)) -> dict[str, Any]:
        _ = (payload, principal)
        raise HTTPException(
            status_code=501,
            detail="Guest data claim & merge is not yet implemented; no data was modified.",
        )

    # --- Together Mode Synchronized Listening Rooms (WS4) ---
    @router.get("/api/v1/together/rooms", dependencies=user_auth)
    async def list_rooms() -> dict[str, Any]:
        return {"rooms": state.together_rooms.list_rooms()}

    @router.post("/api/v1/together/rooms", dependencies=user_auth)
    async def create_room(body: RoomCreateBody, principal: Any = Depends(get_user)) -> dict[str, Any]:
        room = state.together_rooms.create_room(principal.user_id, name=body.name, queue_mode=body.queue_mode)
        return {"ok": True, "room": room.to_dict()}

    async def _safe_broadcast(room_key: str, payload: dict[str, Any]) -> None:
        try:
            await state.together_rooms.broadcast(room_key, payload)
        except (RuntimeError, OSError, WebSocketDisconnect) as exc:
            _LOGGER.debug("Together room broadcast skipped for %s: %s", room_key, exc)

    @router.post("/api/v1/together/rooms/{room_id}/join", dependencies=user_auth)
    async def join_room(room_id: str, principal: Any = Depends(get_user)) -> dict[str, Any]:
        room = state.together_rooms.join_room(room_id, principal.user_id)
        if not room:
            raise HTTPException(status_code=404, detail="Room not found")
        payload = room.to_dict()
        await _safe_broadcast(room_id.strip().upper(), {"type": "state", "room": payload})
        return {"ok": True, "room": payload}

    @router.post("/api/v1/together/rooms/{room_id}/sync", dependencies=user_auth)
    async def sync_room(room_id: str, body: RoomSyncBody, principal: Any = Depends(get_user)) -> dict[str, Any]:
        data = state.together_rooms.sync_state(
            room_id, track_id=body.track_id, position_sec=body.position_sec, playing=body.playing
        )
        if not data:
            raise HTTPException(status_code=404, detail="Room not found")
        await _safe_broadcast(room_id.strip().upper(), {"type": "sync", "room": data, "sender": principal.user_id})
        return {"ok": True, "room": data}

    @router.post("/api/v1/together/rooms/{room_id}/react", dependencies=user_auth)
    async def react_room(room_id: str, body: RoomReactBody, principal: Any = Depends(get_user)) -> dict[str, Any]:
        event = state.together_rooms.add_reaction(room_id, principal.user_id, body.emoji)
        if not event:
            raise HTTPException(status_code=404, detail="Room not found")
        await _safe_broadcast(room_id.strip().upper(), {"type": "react", "event": event})
        return {"ok": True, "event": event}

    @router.websocket("/api/ws/together/{room_id}")
    async def together_ws(websocket: WebSocket, room_id: str) -> None:
        await websocket.accept()
        clean_id = room_id.strip().upper()
        peer_label = (websocket.query_params.get("client_id") or "").strip()[:48] or f"guest-{id(websocket) % 10000}"
        state.together_rooms.register_socket(clean_id, websocket)
        room = state.together_rooms.join_room(clean_id, peer_label)
        if room is None:
            room = state.together_rooms.create_room(
                host_user_id=peer_label,
                name=f"Jam {clean_id}",
                queue_mode="open_guest",
                media_kind="music",
                room_id=clean_id,
            )
        await state.together_rooms.broadcast(clean_id, {"type": "state", "room": room.to_dict()})
        try:
            while True:
                msg = await websocket.receive_json()
                if not isinstance(msg, dict):
                    await websocket.send_json({"type": "error", "detail": "message must be a JSON object"})
                    continue
                action = str(msg.get("action") or msg.get("type") or "ping").strip().lower()
                if action == "sync":
                    raw_pos_sec = msg.get("position_sec")
                    raw_pos_ms = msg.get("position_ms")
                    pos_sec = float(raw_pos_sec) if raw_pos_sec is not None else (float(raw_pos_ms or 0) / 1000.0)
                    is_playing = bool(msg.get("playing") if "playing" in msg else msg.get("is_playing", False))
                    r = state.together_rooms.get_room(clean_id)
                    if r is not None:
                        if msg.get("track_title"):
                            r.track_title = str(msg["track_title"])
                        if msg.get("track_artist"):
                            r.track_artist = str(msg["track_artist"])
                        if msg.get("artwork_url"):
                            r.artwork_url = str(msg["artwork_url"])
                        if msg.get("track_uri"):
                            r.track_uri = str(msg["track_uri"])
                        if isinstance(msg.get("queue"), list):
                            r.queue = [q for q in msg["queue"] if isinstance(q, dict)][:100]
                    tid = str(msg["track_id"]) if ("track_id" in msg and msg["track_id"] is not None) else (r.track_id if r is not None else "")
                    data = state.together_rooms.sync_state(
                        clean_id,
                        track_id=tid,
                        position_sec=pos_sec,
                        playing=is_playing,
                    )
                    if data is not None:
                        await state.together_rooms.broadcast(clean_id, {"type": "sync", "room": data, "sender": peer_label})
                elif action in ("queue_add", "queue_sync"):
                    r = state.together_rooms.get_room(clean_id)
                    if r is not None:
                        if action == "queue_add" and isinstance(msg.get("track"), dict):
                            r.queue = (r.queue + [msg["track"]])[-100:]
                        elif isinstance(msg.get("queue"), list):
                            r.queue = [q for q in msg["queue"] if isinstance(q, dict)][:100]
                        await state.together_rooms.broadcast(clean_id, {"type": "sync", "room": r.to_dict(), "sender": peer_label})
                elif action == "react":
                    event = state.together_rooms.add_reaction(
                        clean_id,
                        str(msg.get("user_id") or peer_label),
                        str(msg.get("emoji") or "❤️"),
                    )
                    if event is not None:
                        await state.together_rooms.broadcast(clean_id, {"type": "react", "event": event})
                else:
                    await websocket.send_json({"type": "pong", "room_id": clean_id})
        except (WebSocketDisconnect, RuntimeError):
            return
        finally:
            state.together_rooms.unregister_socket(clean_id, websocket)
            r = state.together_rooms.get_room(clean_id)
            if r is not None:
                r.participants.discard(peer_label)
                if not r.participants:
                    state.together_rooms._rooms.pop(r.room_id, None)
                else:
                    await state.together_rooms.broadcast(clean_id, {"type": "state", "room": r.to_dict()})

    # --- Lyrics Sync Offset (WS4) ---
    @router.get("/api/v1/lyrics/offset/{track_id}", dependencies=user_auth)
    async def get_lyric_offset(track_id: str) -> dict[str, Any]:
        return {"track_id": track_id, "offset_ms": state.lyrics_offsets.get_offset(track_id)}

    @router.put("/api/v1/lyrics/offset/{track_id}", dependencies=user_auth)
    async def put_lyric_offset(track_id: str, body: LyricOffsetBody) -> dict[str, Any]:
        saved = state.lyrics_offsets.set_offset(track_id, body.offset_ms)
        return {"ok": True, "track_id": track_id, "offset_ms": saved}

    # --- SponsorBlock & Hybrid Catalog (WS3) ---
    @router.post("/api/v1/sponsorblock/evaluate", dependencies=user_auth)
    async def eval_sponsorblock(payload: dict[str, Any]) -> dict[str, Any]:
        raw_segs = payload.get("segments") if isinstance(payload.get("segments"), list) else []
        segs = [
            SponsorSegment(
                category=str(s.get("category") or "sponsor"),
                start_sec=float(s.get("start_sec") or 0.0),
                end_sec=float(s.get("end_sec") or 0.0),
                uuid=str(s.get("uuid") or ""),
            )
            for s in raw_segs
            if isinstance(s, dict)
        ]
        pos = float(payload.get("position_sec") or 0.0)
        policy = payload.get("policy") if payload.get("policy") is not None else payload.get("rules")
        return {"action": evaluate_sponsor_action(segs, pos, policy)}

    @router.post("/api/v1/sponsorblock/vote", dependencies=user_auth)
    async def vote_sponsorblock(payload: dict[str, Any]) -> dict[str, Any]:
        seg_uuid = str(payload.get("uuid") or "").strip()
        if not seg_uuid or len(seg_uuid) > 128:
            raise HTTPException(status_code=400, detail="Valid segment uuid required")
        raw_vote = payload.get("vote")
        if raw_vote in (1, "1", "up", True):
            sb_type = 1
        elif raw_vote in (0, "0", "down", False):
            sb_type = 0
        else:
            raise HTTPException(status_code=400, detail="vote must be 1/up or 0/down")
        user_id = str(payload.get("user_id") or "cevlon-web").strip()[:64]
        try:
            async with httpx.AsyncClient(timeout=8.0) as client:
                resp = await client.post(
                    "https://sponsor.ajay.app/api/voteOnSponsorTime",
                    params={"UUID": seg_uuid, "userID": user_id, "type": sb_type},
                )
            if resp.status_code >= 500:
                raise HTTPException(status_code=502, detail="SponsorBlock upstream error")
            if resp.status_code >= 400:
                return {"ok": False, "status": resp.status_code, "error": resp.text[:200]}
            return {"ok": True, "status": resp.status_code}
        except httpx.HTTPError as exc:
            raise HTTPException(status_code=503, detail=f"SponsorBlock unavailable: {type(exc).__name__}") from exc

    @router.post("/api/v1/sponsorblock/submit", dependencies=user_auth)
    async def submit_sponsorblock(payload: dict[str, Any]) -> dict[str, Any]:
        video_id = str(payload.get("video_id") or "").strip()
        category = str(payload.get("category") or "").strip()
        if not video_id or len(video_id) > 64:
            raise HTTPException(status_code=400, detail="Valid video_id required")
        if category not in ALL_SPONSORBLOCK_CATEGORIES:
            raise HTTPException(status_code=400, detail="Invalid SponsorBlock category")
        try:
            start_sec = float(payload["start_sec"])
            end_sec = float(payload["end_sec"])
        except (KeyError, TypeError, ValueError) as exc:
            raise HTTPException(status_code=400, detail="Numeric start_sec and end_sec required") from exc
        if start_sec < 0 or end_sec <= start_sec:
            raise HTTPException(status_code=400, detail="end_sec must be greater than start_sec >= 0")
        user_id = str(payload.get("user_id") or "cevlon-web").strip()[:64]
        try:
            async with httpx.AsyncClient(timeout=8.0) as client:
                resp = await client.post(
                    "https://sponsor.ajay.app/api/skipSegments",
                    params={
                        "videoID": video_id,
                        "startTime": start_sec,
                        "endTime": end_sec,
                        "category": category,
                        "userID": user_id,
                    },
                )
            if resp.status_code >= 500:
                raise HTTPException(status_code=502, detail="SponsorBlock upstream error")
            if resp.status_code >= 400:
                return {"ok": False, "status": resp.status_code, "error": resp.text[:200]}
            return {"ok": True, "status": resp.status_code}
        except httpx.HTTPError as exc:
            raise HTTPException(status_code=503, detail=f"SponsorBlock unavailable: {type(exc).__name__}") from exc

    @router.post("/api/v1/catalog/deduplicate", dependencies=user_auth)
    async def dedup_catalog(payload: dict[str, Any]) -> dict[str, Any]:
        tracks = payload.get("tracks") if isinstance(payload.get("tracks"), list) else []
        return {"tracks": deduplicate_catalog_tracks(tracks)}

    @router.post("/api/v1/catalog/export-m3u", dependencies=user_auth)
    async def export_m3u(payload: dict[str, Any]) -> dict[str, Any]:
        name = str(payload.get("name") or "Media Hub Playlist")
        tracks = payload.get("tracks") if isinstance(payload.get("tracks"), list) else []
        return {"playlist_m3u": export_m3u_playlist(name, tracks)}

    # --- Incremental Outbox & Extension Bundle Manifest (Wave 6A Phase 4.1) ---
    if not hasattr(state, "outbox_store"):
        state.outbox_store = OutboxStore()

    @router.post("/api/v1/sync/outbox", dependencies=user_auth)
    async def sync_outbox(payload: dict[str, Any], principal: Any = Depends(get_user)) -> dict[str, Any]:
        ops = payload.get("ops") if isinstance(payload.get("ops"), list) else []
        return await apply_outbox_batch(state, state.outbox_store, principal, ops)

    @router.get("/api/v1/plugins/bundle-manifest", dependencies=user_auth)
    async def extension_bundle_manifest() -> dict[str, Any]:
        items = state.extensions.list_extensions_summary() if hasattr(state, "extensions") else []
        manifest = []
        for item in items:
            ext_id = str(item.get("id") or "")
            ext_obj = state.extensions.extensions.get(ext_id) if hasattr(state.extensions, "extensions") else None
            manifest.append(
                {
                    "id": ext_id,
                    "version": str(item.get("version") or "0.0.0"),
                    "enabled": bool(item.get("enabled", True)),
                    "sha256": str(getattr(ext_obj, "sha256", "") or ""),
                    "download_url": f"/api/v1/plugins/{ext_id}/bundle" if ext_id else "",
                }
            )
        return {"count": len(manifest), "extensions": manifest}

    @router.get("/api/v1/plugins/{ext_id}/bundle", dependencies=user_auth)
    async def download_extension_bundle(ext_id: str) -> StreamingResponse:
        if "/" in ext_id or "\\" in ext_id or ".." in ext_id:
            raise HTTPException(status_code=400, detail="Invalid extension id")
        ext_obj = state.extensions.extensions.get(ext_id) if hasattr(state, "extensions") else None
        if not ext_obj or not getattr(ext_obj, "directory", None) or not ext_obj.directory.is_dir():
            raise HTTPException(status_code=404, detail="Extension bundle not found")
        base_dir = ext_obj.directory.resolve()
        buf = io.BytesIO()
        with zipfile.ZipFile(buf, mode="w", compression=zipfile.ZIP_DEFLATED) as zf:
            for file_path in sorted(base_dir.rglob("*")):
                if not file_path.is_file():
                    continue
                resolved = file_path.resolve()
                if base_dir not in resolved.parents:
                    continue
                zf.write(resolved, arcname=str(resolved.relative_to(base_dir)))
        buf.seek(0)
        return StreamingResponse(
            buf,
            media_type="application/zip",
            headers={"Content-Disposition": f'attachment; filename="{ext_id}.zip"'},
        )

    return router

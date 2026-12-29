# SPDX-License-Identifier: GPL-3.0-only
"""Home Assistant REST helpers for HandoffHub media_player discovery and remote control."""

from __future__ import annotations

import logging
import os
from typing import Any

import httpx

from .handoff_models import HandoffControlRequest, HandoffProtocol, HandoffTargetInfo

_LOGGER = logging.getLogger("media_hub.handoff_ha")

_HA_MEDIA_SERVICES: dict[str, str] = {
    "play_pause": "media_play_pause",
    "toggle_play": "media_play_pause",
    "play": "media_play",
    "pause": "media_pause",
    "stop": "media_stop",
    "next": "media_next_track",
    "previous": "media_previous_track",
    "prev": "media_previous_track",
    "volume_up": "volume_up",
    "volume_down": "volume_down",
    "mute": "volume_mute",
    "volume_mute": "volume_mute",
}


def resolve_ha_credentials(state: Any) -> tuple[str, str]:
    """Return (base_url, bearer_token) from Supervisor env or standalone Docker HA config."""
    sup_tok = os.getenv("SUPERVISOR_TOKEN", "").strip()
    if sup_tok:
        return "http://supervisor/core", sup_tok
    url = str(getattr(state, "ha_url", "") or os.getenv("HA_URL", "")).strip().rstrip("/")
    token = str(getattr(state, "ha_token", "") or os.getenv("HA_TOKEN", "")).strip()
    return (url, token) if (url and token) else ("", "")


def is_virtual_ha_player(entity_id: str, attrs: dict[str, Any]) -> bool:
    eid = entity_id.lower()
    friendly = str(attrs.get("friendly_name") or "").lower()
    markers = ("jellyha_jellyfin_", "browser_mod_", "library_browser", "_browser")
    return any(m in eid for m in markers) or "library browser" in friendly


async def collect_ha_players(state: Any, *, include_virtual: bool = False) -> list[HandoffTargetInfo]:
    """Query Home Assistant `/api/states` for available `media_player.*` targets."""
    base_url, token = resolve_ha_credentials(state)
    if not base_url or not token:
        return []
    out: list[HandoffTargetInfo] = []
    try:
        async with httpx.AsyncClient(timeout=3.0) as client:
            resp = await client.get(
                f"{base_url}/api/states",
                headers={"Authorization": f"Bearer {token}"},
            )
            if resp.status_code != 200:
                return []
            for st in resp.json():
                eid = str(st.get("entity_id") or "")
                if not eid.startswith("media_player.") or st.get("state") == "unavailable":
                    continue
                attrs = st.get("attributes") or {}
                if is_virtual_ha_player(eid, attrs) and not include_virtual:
                    continue
                out.append(
                    HandoffTargetInfo(
                        target_id=eid,
                        name=str(attrs.get("friendly_name") or eid),
                        protocol=HandoffProtocol.HOME_ASSISTANT,
                        device_type=str(attrs.get("device_class") or "speaker"),
                        model=str(st.get("state") or "ready"),
                        room=str(attrs.get("area_name") or ""),
                        host=str(attrs.get("host") or attrs.get("ip_address") or ""),
                        entity_id=eid,
                        supports_video=bool(attrs.get("supported_features", 0)),
                        supports_audio=True,
                    )
                )
    except (httpx.HTTPError, ValueError) as exc:
        _LOGGER.debug("HA media_player scan skipped: %s", exc)
    return out


async def dispatch_ha_control(state: Any, req: HandoffControlRequest) -> dict[str, Any]:
    """Dispatch media_player or remote.send_command service calls to Home Assistant REST API."""
    base_url, token = resolve_ha_credentials(state)
    if not base_url or not token:
        return {"ok": False, "error": "Home Assistant API unavailable"}

    headers = {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}
    entity_id = req.target_id if req.target_id.startswith("media_player.") else f"media_player.{req.target_id}"
    try:
        async with httpx.AsyncClient(timeout=4.0) as client:
            if req.key:
                slug = entity_id.split(".", 1)[1]
                resp = await client.post(
                    f"{base_url}/api/services/remote/send_command",
                    headers=headers,
                    json={"entity_id": f"remote.{slug}", "command": [req.key]},
                )
                return {
                    "ok": resp.status_code < 400,
                    "protocol": HandoffProtocol.HOME_ASSISTANT.value,
                    "target_id": req.target_id,
                    "key": req.key,
                    "status_code": resp.status_code,
                }

            act = req.action.strip().lower()
            service = _HA_MEDIA_SERVICES.get(act)
            body: dict[str, Any] = {"entity_id": entity_id}
            if act in ("mute", "volume_mute"):
                body["is_volume_muted"] = bool(req.extra.get("muted", True))
            elif act == "volume" and req.volume is not None:
                service = "volume_set"
                body["volume_level"] = req.volume
            elif act == "seek" and req.position_ms is not None:
                service = "media_seek"
                body["seek_position"] = req.position_ms / 1000.0
            elif act == "seek_delta" and req.delta_ms is not None:
                service = "media_seek"
                body["seek_position"] = max(0.0, (req.position_ms or 0) + req.delta_ms) / 1000.0

            if not service:
                return {"ok": False, "error": f"Unsupported HA control action: {act}"}

            resp = await client.post(
                f"{base_url}/api/services/media_player/{service}",
                headers=headers,
                json=body,
            )
            return {
                "ok": resp.status_code < 400,
                "protocol": HandoffProtocol.HOME_ASSISTANT.value,
                "target_id": req.target_id,
                "action": act,
                "status_code": resp.status_code,
            }
    except (httpx.HTTPError, ValueError) as exc:
        _LOGGER.debug("HA control failed for %s: %s", req.target_id, exc)
        return {"ok": False, "error": f"HA control failed: {exc}"}

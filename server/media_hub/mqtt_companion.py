# SPDX-License-Identifier: GPL-3.0-only
"""Mutual MQTT discovery companion for Cevlon Hub using the shared `CevlonMqttBus`."""

from __future__ import annotations

import json
import logging
import os
import socket
import time
from typing import Any

from server.common.mqtt_bus import CevlonMqttBus

_LOGGER = logging.getLogger("media_hub.mqtt")


class MediaHubMqttCompanion:
    """Publishes retained mutual-discovery announcements (zero secrets in MQTT payloads)."""

    def __init__(self, state: Any, *, version: str) -> None:
        self.state = state
        self.version = version
        self.enabled = bool(state.options.get("mqtt_discovery_enabled", True))
        raw_prefix = state.options.get("mqtt_topic_prefix") or os.getenv("MQTT_TOPIC_PREFIX") or "cevlon"
        self.topic_prefix = str(raw_prefix).strip().strip("/") or "cevlon"
        self.instance_id = os.getenv("MEDIA_HUB_INSTANCE_ID", "").strip() or socket.gethostname()
        self.bus = CevlonMqttBus(
            client_id=f"cevlon-media-hub-{self.instance_id}",
            topic_prefix=self.topic_prefix,
            enabled=self.enabled,
        )
        self.bus.on_connect(self._publish_announcement)
        self.bus.subscribe(
            f"{self.topic_prefix}/discovery/media_hub/{self.instance_id}/pair_request",
            self._handle_pair_request,
        )

    @property
    def connected(self) -> bool:
        return self.bus.connected

    def capabilities(self) -> list[str]:
        caps = ["media_hub", "backups"]
        if str(self.state.options.get("jellyfin_url") or "").strip():
            caps.append("jellyfin")
            if bool(self.state.options.get("jellyfin_iptv_enabled", True)):
                caps.append("iptv")
        if str(self.state.options.get("seerr_url") or "").strip():
            caps.append("seerr")
        return caps

    def resolve_base_url(self) -> str:
        if self.state.public_url:
            return str(self.state.public_url).rstrip("/")
        host = socket.gethostname()
        try:
            ip = socket.gethostbyname(host)
        except OSError:
            ip = "127.0.0.1"
        return f"http://{ip}:{self.state.port}"

    def announcement_topic(self) -> str:
        return f"{self.topic_prefix}/discovery/media_hub/{self.instance_id}"

    def build_announcement(self) -> dict[str, Any]:
        base = self.resolve_base_url()
        ws_base = base.replace("https://", "wss://").replace("http://", "ws://")
        return {
            "service": "media_hub",
            "instance_id": self.instance_id,
            "version": self.version,
            "base_url": base,
            "ws_url": f"{ws_base}/api/ws/playback",
            "bootstrap_api": "/api/v1/ecosystem/bootstrap",
            "backup_api": "/api/v1/launcher/backups",
            "capabilities": self.capabilities(),
            "auth_modes": ["tv_qr", "bearer", "oidc_pkce", "tv_qr_pairing", "ha_llat_token"],
            "mqtt_prefix": self.topic_prefix,
            "updated_at": int(time.time()),
        }

    async def _publish_announcement(self) -> None:
        ann_topic = self.announcement_topic()
        if self.bus.publish(ann_topic, self.build_announcement(), qos=1, retain=True):
            _LOGGER.info("Published Media Hub MQTT mutual discovery to %s", ann_topic)

    async def _handle_pair_request(self, _topic: str, payload: str) -> None:
        try:
            body = json.loads(payload)
            cid = str(body.get("client_id") or "").strip()
            if not cid:
                return
            reply_topic = f"{self.topic_prefix}/discovery/{cid}/pair_response"
            self.bus.publish(reply_topic, self.build_announcement(), qos=1, retain=False)
        except ValueError as exc:
            _LOGGER.debug("Ignored malformed MQTT pair request: %s", exc)

    async def start(self) -> None:
        await self.bus.start()

    async def stop(self) -> None:
        await self.bus.stop()

    def status(self) -> dict[str, Any]:
        return {
            **self.bus.status(),
            "announcement_topic": self.announcement_topic(),
        }

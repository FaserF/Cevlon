# SPDX-License-Identifier: GPL-3.0-only
"""Shared async-friendly MQTT bus for Cevlon Hub (`media_hub` & `hermes_hub`).

Auto-discovers HA OS Mosquitto via `SUPERVISOR_TOKEN` (`http://supervisor/services/mqtt`)
or `MQTT_HOST` / `MQTT_PORT` / `MQTT_USERNAME` / `MQTT_PASSWORD` / `MQTT_SSL` env vars.
Tracks device LWT availability on `{topic_prefix}/device/+/availability`.
"""

from __future__ import annotations

import asyncio
import json
import logging
import os
import socket
import threading
from collections.abc import Awaitable, Callable
from typing import Any

import aiohttp

_LOGGER = logging.getLogger("server.mqtt_bus")
MqttCallback = Callable[[str, str], Awaitable[None]]


def topic_matches(topic_filter: str, topic: str) -> bool:
    """Standard MQTT wildcard matcher (`+` single level, `#` multi level)."""
    if topic_filter == topic:
        return True
    f_parts = topic_filter.split("/")
    t_parts = topic.split("/")
    for idx, f_seg in enumerate(f_parts):
        if f_seg == "#":
            return True
        if idx >= len(t_parts):
            return False
        if f_seg not in ("+", t_parts[idx]):
            return False
    return len(f_parts) == len(t_parts)


async def discover_mqtt_broker() -> dict[str, Any] | None:
    """Discover HA Supervisor MQTT service first, falling back to MQTT_* env vars."""
    sup_tok = os.getenv("SUPERVISOR_TOKEN", "").strip()
    if sup_tok:
        try:
            async with aiohttp.ClientSession() as session:
                async with session.get(
                    "http://supervisor/services/mqtt",
                    headers={"Authorization": f"Bearer {sup_tok}"},
                    timeout=aiohttp.ClientTimeout(total=5),
                ) as resp:
                    if resp.status == 200:
                        data = (await resp.json()).get("data") or {}
                        if data.get("host"):
                            return dict(data)
        except (aiohttp.ClientError, TimeoutError, ValueError) as exc:
            _LOGGER.debug("Supervisor MQTT lookup skipped: %s", exc)
    env_host = os.getenv("MQTT_HOST", "").strip()
    if env_host:
        return {
            "host": env_host,
            "port": int(os.getenv("MQTT_PORT", "1883")),
            "username": os.getenv("MQTT_USERNAME", ""),
            "password": os.getenv("MQTT_PASSWORD", ""),
            "ssl": os.getenv("MQTT_SSL", "").lower() in ("1", "true", "yes"),
        }
    return None


class CevlonMqttBus:
    """Persistent paho-mqtt v2 bus dispatching incoming frames onto an asyncio event loop."""

    def __init__(
        self,
        *,
        client_id: str | None = None,
        topic_prefix: str | None = None,
        enabled: bool = True,
    ) -> None:
        raw_prefix = topic_prefix or os.getenv("MQTT_TOPIC_PREFIX") or "cevlon"
        self.topic_prefix = str(raw_prefix).strip().strip("/") or "cevlon"
        self.client_id = client_id or f"cevlon-hub-{socket.gethostname()}"
        self.enabled = enabled
        self._client: Any = None
        self._loop: asyncio.AbstractEventLoop | None = None
        self._connected = False
        self._broker_info: dict[str, Any] = {}
        self._subscriptions: list[tuple[str, MqttCallback]] = []
        self._on_connect_callbacks: list[Callable[[], Awaitable[None]]] = []
        self._device_availability: dict[str, str] = {}
        self._availability_lock = threading.Lock()

    @property
    def connected(self) -> bool:
        return self._connected

    def is_device_online(self, device_id: str) -> bool:
        norm = str(device_id or "").strip().lower()
        with self._availability_lock:
            return self._connected and self._device_availability.get(norm) == "online"

    def online_devices(self) -> list[str]:
        with self._availability_lock:
            return sorted(dev for dev, state in self._device_availability.items() if state == "online")

    def on_connect(self, callback: Callable[[], Awaitable[None]]) -> None:
        self._on_connect_callbacks.append(callback)

    def subscribe(self, topic_filter: str, callback: MqttCallback) -> None:
        self._subscriptions.append((topic_filter, callback))
        if self._client is not None and self._connected:
            try:
                self._client.subscribe(topic_filter, qos=1)
            except OSError as exc:
                _LOGGER.debug("MQTT subscribe error for %s: %s", topic_filter, exc)

    def publish(
        self,
        topic: str,
        payload: dict[str, Any] | str,
        *,
        qos: int = 1,
        retain: bool = False,
    ) -> bool:
        if self._client is None or not self._connected:
            return False
        raw = payload if isinstance(payload, str) else json.dumps(payload, separators=(",", ":"))
        try:
            info = self._client.publish(topic, raw, qos=qos, retain=retain)
            return int(getattr(info, "rc", 0)) == 0
        except OSError as exc:
            _LOGGER.debug("MQTT publish failed for %s: %s", topic, exc)
            return False

    def _record_availability(self, topic: str, payload: str) -> None:
        prefix = f"{self.topic_prefix}/device/"
        if not topic.startswith(prefix) or not topic.endswith("/availability"):
            return
        device_id = topic[len(prefix) : -len("/availability")].strip().lower()
        if device_id:
            with self._availability_lock:
                self._device_availability[device_id] = payload.strip().lower()

    def _dispatch_message(self, topic: str, payload: str) -> None:
        self._record_availability(topic, payload)
        loop = self._loop
        if loop is None or loop.is_closed():
            return
        for topic_filter, cb in list(self._subscriptions):
            if topic_matches(topic_filter, topic):
                asyncio.run_coroutine_threadsafe(cb(topic, payload), loop)

    async def start(self) -> None:
        if not self.enabled or self._client is not None:
            return
        self._loop = asyncio.get_running_loop()
        broker = await discover_mqtt_broker()
        if not broker:
            _LOGGER.info("No MQTT broker discovered for %s; falling back to HTTP/WS/mDNS.", self.client_id)
            return
        self._broker_info = broker
        try:
            import paho.mqtt.client as mqtt
        except ImportError:
            _LOGGER.warning("paho-mqtt not installed; skipping MQTT bus (%s).", self.client_id)
            return

        client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, client_id=self.client_id)
        if broker.get("username"):
            client.username_pw_set(str(broker["username"]), str(broker.get("password") or ""))
        if broker.get("ssl"):
            client.tls_set()

        avail_filter = f"{self.topic_prefix}/device/+/availability"

        def _on_connect(c: Any, _ud: Any, _flags: Any, rc: Any, _props: Any = None) -> None:
            if getattr(rc, "value", rc) != 0:
                return
            self._connected = True
            c.subscribe(avail_filter, qos=1)
            seen = {avail_filter}
            for topic_filter, _ in list(self._subscriptions):
                if topic_filter not in seen:
                    c.subscribe(topic_filter, qos=1)
                    seen.add(topic_filter)
            loop = self._loop
            if loop is not None and not loop.is_closed():
                for cb in list(self._on_connect_callbacks):
                    asyncio.run_coroutine_threadsafe(cb(), loop)

        def _on_disconnect(_c: Any, _ud: Any, _flags: Any, _rc: Any, _props: Any = None) -> None:
            self._connected = False

        def _on_message(_c: Any, _ud: Any, msg: Any) -> None:
            try:
                text = msg.payload.decode("utf-8")
            except UnicodeDecodeError:
                return
            self._dispatch_message(str(msg.topic), text)

        client.on_connect = _on_connect
        client.on_disconnect = _on_disconnect
        client.on_message = _on_message
        self._client = client
        try:
            await asyncio.to_thread(
                client.connect_async,
                str(broker["host"]),
                int(broker.get("port") or 1883),
                60,
            )
            client.loop_start()
        except OSError as exc:
            _LOGGER.warning("MQTT connection error (%s); continuing without MQTT.", exc)

    async def stop(self) -> None:
        if self._client is not None:
            try:
                self._client.loop_stop()
                self._client.disconnect()
            except OSError as exc:
                _LOGGER.debug("MQTT stop error: %s", exc)
            self._client = None
        self._connected = False
        with self._availability_lock:
            self._device_availability.clear()

    def status(self) -> dict[str, Any]:
        return {
            "enabled": self.enabled,
            "connected": self._connected,
            "client_id": self.client_id,
            "topic_prefix": self.topic_prefix,
            "broker_host": str(self._broker_info.get("host") or ""),
            "online_devices": len(self.online_devices()),
        }

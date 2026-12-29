# SPDX-License-Identifier: GPL-3.0-only
"""Persistent MQTT control-plane bridge for Hermes Hub (`mobile_link`, alerts & TV-HUD)."""

from __future__ import annotations

import asyncio
import logging
import os
import socket
from collections.abc import Callable
from typing import Any

from server.common.mqtt_bus import CevlonMqttBus
from server.common.mqtt_crypto import decrypt_envelope, encrypt_envelope

log = logging.getLogger("hub.mqtt_bridge")

_BUS: CevlonMqttBus | None = None
_RPC_RES_CALLBACK: Callable[[dict[str, Any]], None] | None = None
_EVENT_CALLBACK: Callable[[str, str, dict[str, Any]], None] | None = None


def _hub_crypto_token() -> str:
    return (
        os.getenv("HUB_MQTT_ENCRYPTION_TOKEN")
        or os.getenv("MEDIA_HUB_TOKEN")
        or os.getenv("HUB_MOBILE_TOKEN")
        or ""
    ).strip()


def get_hermes_mqtt_bus() -> CevlonMqttBus | None:
    return _BUS


def set_mobile_callbacks(
    *,
    on_rpc_response: Callable[[dict[str, Any]], None] | None = None,
    on_device_event: Callable[[str, str, dict[str, Any]], None] | None = None,
) -> None:
    global _RPC_RES_CALLBACK, _EVENT_CALLBACK
    _RPC_RES_CALLBACK = on_rpc_response
    _EVENT_CALLBACK = on_device_event


def _extract_device_id(topic: str, prefix: str, suffix: str) -> str:
    head = f"{prefix}/device/"
    if not topic.startswith(head) or not topic.endswith(suffix):
        return ""
    return topic[len(head) : -len(suffix)].strip().lower()


async def _handle_rpc_response(topic: str, raw: str) -> None:
    tok = _hub_crypto_token()
    if not tok:
        return
    data = decrypt_envelope(tok, topic, raw)
    if data is None:
        log.debug("Ignored invalid/unencrypted MQTT rpc_res on %s", topic)
        return
    if _RPC_RES_CALLBACK is not None:
        _RPC_RES_CALLBACK(data)


async def _handle_link_event(topic: str, raw: str) -> None:
    bus = _BUS
    if bus is None:
        return
    tok = _hub_crypto_token()
    if not tok:
        return
    data = decrypt_envelope(tok, topic, raw)
    if data is None:
        log.debug("Ignored invalid/unencrypted MQTT link event on %s", topic)
        return
    device_id = _extract_device_id(topic, bus.topic_prefix, "/link/event")
    if device_id and _EVENT_CALLBACK is not None:
        ev_type = str(data.get("type") or "")
        ev_data = data.get("data") if isinstance(data.get("data"), dict) else data
        _EVENT_CALLBACK(device_id, ev_type, ev_data)


async def start_hermes_mqtt_bus() -> CevlonMqttBus:
    global _BUS
    if _BUS is not None:
        return _BUS
    bus = CevlonMqttBus(client_id=f"cevlon-hermes-hub-{socket.gethostname()}")
    bus.subscribe(f"{bus.topic_prefix}/device/+/link/rpc_res", _handle_rpc_response)
    bus.subscribe(f"{bus.topic_prefix}/device/+/link/event", _handle_link_event)
    _BUS = bus
    asyncio.create_task(bus.start())
    return bus


async def stop_hermes_mqtt_bus() -> None:
    global _BUS
    if _BUS is not None:
        await _BUS.stop()
        _BUS = None


def publish_encrypted_rpc_request(device_id: str, frame: dict[str, Any]) -> bool:
    bus = _BUS
    tok = _hub_crypto_token()
    if bus is None or not bus.connected or not tok:
        return False
    topic = f"{bus.topic_prefix}/device/{device_id}/link/rpc_req"
    return bus.publish(topic, encrypt_envelope(tok, topic, frame), qos=1, retain=False)


def publish_encrypted_device_alert(device_id: str, envelope: dict[str, Any]) -> bool:
    bus = _BUS
    tok = _hub_crypto_token()
    if bus is None or not bus.connected or not tok:
        return False
    topic = f"{bus.topic_prefix}/device/{device_id}/hermes/alert"
    return bus.publish(topic, encrypt_envelope(tok, topic, envelope), qos=1, retain=False)


def publish_broadcast_hud(topic: str, payload: dict[str, Any]) -> bool:
    bus = _BUS
    if bus is None or not bus.connected:
        return False
    return bus.publish(topic, payload, qos=1, retain=False)

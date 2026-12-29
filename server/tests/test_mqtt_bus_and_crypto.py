# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for shared CevlonMqttBus and AES-256-GCM mqtt_crypto."""

from __future__ import annotations

import asyncio
import base64
import json
from unittest.mock import MagicMock

import pytest
from server.common.mqtt_bus import CevlonMqttBus, topic_matches
from server.common.mqtt_crypto import (
    decrypt_envelope,
    derive_key,
    encrypt_envelope,
    is_encrypted_envelope,
)


def test_topic_matches_wildcards() -> None:
    assert topic_matches("cevlon/device/+/availability", "cevlon/device/phone1/availability")
    assert topic_matches("cevlon/discovery/#", "cevlon/discovery/media_hub/node1")
    assert not topic_matches("cevlon/device/+/link/rpc_req", "cevlon/device/phone1/link/rpc_res")


def test_mqtt_crypto_round_trip_and_aad_guards() -> None:
    token = "hub-test-token-12345"
    topic = "cevlon/device/phone1/link/rpc_req"
    now_ms = 1_700_000_000_000

    env = encrypt_envelope(token, topic, {"method": "battery", "id": "r1"}, now_ms=now_ms)
    assert is_encrypted_envelope(env)
    parsed = json.loads(env)
    assert parsed["v"] == 1
    assert parsed["alg"] == "AES-256-GCM"
    assert parsed["ts"] == now_ms

    out = decrypt_envelope(token, topic, env, now_ms=now_ms + 5_000)
    assert out == {"method": "battery", "id": "r1"}

    # Wrong topic AAD must fail
    assert decrypt_envelope(token, "cevlon/device/phone2/link/rpc_req", env, now_ms=now_ms) is None
    # Wrong token must fail
    assert decrypt_envelope("wrong-token", topic, env, now_ms=now_ms) is None
    # Replay skew beyond ±300s must fail
    assert decrypt_envelope(token, topic, env, now_ms=now_ms + 301_000) is None
    assert decrypt_envelope(token, topic, env, now_ms=now_ms - 301_000) is None

    # Tampered ciphertext must fail
    ct = bytearray(base64.b64decode(parsed["ct"]))
    ct[0] ^= 0xFF
    parsed["ct"] = base64.b64encode(bytes(ct)).decode("ascii")
    assert decrypt_envelope(token, topic, json.dumps(parsed), now_ms=now_ms) is None

    assert not is_encrypted_envelope('{"plain":true}')


def test_hkdf_key_derivation_deterministic() -> None:
    k1 = derive_key("test-token", "cevlon/device/dev1/clipboard")
    k2 = derive_key("test-token", "cevlon/device/dev1/clipboard")
    assert len(k1) == 32
    assert k1 == k2


@pytest.mark.asyncio
async def test_mqtt_bus_tracks_availability_and_dispatches_messages() -> None:
    bus = CevlonMqttBus(client_id="test-bus", topic_prefix="cevlon")
    bus._loop = asyncio.get_running_loop()
    bus._connected = True
    bus._client = MagicMock()
    bus._client.publish.return_value = MagicMock(rc=0)

    received: list[tuple[str, str]] = []

    async def on_msg(topic: str, payload: str) -> None:
        received.append((topic, payload))

    bus.subscribe("cevlon/device/+/link/rpc_res", on_msg)
    bus._dispatch_message("cevlon/device/phone1/availability", "online")
    assert bus.is_device_online("phone1")
    assert bus.online_devices() == ["phone1"]

    bus._dispatch_message("cevlon/device/phone1/link/rpc_res", '{"ok":true}')
    await asyncio.sleep(0.05)
    assert received == [("cevlon/device/phone1/link/rpc_res", '{"ok":true}')]

    bus._dispatch_message("cevlon/device/phone1/availability", "offline")
    assert not bus.is_device_online("phone1")

    assert bus.publish("cevlon/device/phone1/link/rpc_req", {"id": "1"})
    bus._client.publish.assert_called_once()

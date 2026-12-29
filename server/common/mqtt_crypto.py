# SPDX-License-Identifier: GPL-3.0-only
"""AES-256-GCM + RFC 5869 HKDF-SHA256 payload codec for sensitive MQTT topics.

Wire format matches `de.faserf.common.MqttPayloadCrypto` byte-for-byte:
`{"v": 1, "alg": "AES-256-GCM", "iv": "<b64>", "ct": "<b64>", "ts": <epoch_ms>}`
"""

from __future__ import annotations

import base64
import hashlib
import hmac
import json
import os
import time
from typing import Any

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

ALGORITHM = "AES-256-GCM"
ENVELOPE_VERSION = 1
HKDF_SALT = b"cevlon-mqtt-aead-v1"
KEY_LENGTH_BYTES = 32
GCM_IV_BYTES = 12
DEFAULT_MAX_SKEW_MS = 300_000


def hkdf_sha256(ikm: bytes, salt: bytes, info: bytes, output_length: int = KEY_LENGTH_BYTES) -> bytes:
    """Derive key material using RFC 5869 HKDF-SHA256 (stdlib implementation)."""
    prk = hmac.new(salt, ikm, hashlib.sha256).digest()
    okm = bytearray()
    t = b""
    counter = 1
    while len(okm) < output_length:
        t = hmac.new(prk, t + info + bytes([counter]), hashlib.sha256).digest()
        okm.extend(t)
        counter += 1
    return bytes(okm[:output_length])


def derive_key(token: str, topic: str) -> bytes:
    """Derive a 256-bit AES key scoped to a single MQTT topic."""
    if not token or not token.strip():
        raise ValueError("MQTT encryption token must not be blank")
    if not topic or not topic.strip():
        raise ValueError("MQTT topic must not be blank")
    return hkdf_sha256(token.encode("utf-8"), HKDF_SALT, topic.encode("utf-8"), KEY_LENGTH_BYTES)


def encrypt_envelope(
    token: str,
    topic: str,
    payload: dict[str, Any] | str,
    *,
    now_ms: int | None = None,
) -> str:
    """Encrypt a JSON dict or string bound to `topic` as AAD with replay timestamp."""
    ts = int(now_ms if now_ms is not None else time.time() * 1000)
    plaintext = payload if isinstance(payload, str) else json.dumps(payload, separators=(",", ":"))
    key = derive_key(token, topic)
    iv = os.urandom(GCM_IV_BYTES)
    ct = AESGCM(key).encrypt(iv, plaintext.encode("utf-8"), topic.encode("utf-8"))
    return json.dumps(
        {
            "v": ENVELOPE_VERSION,
            "alg": ALGORITHM,
            "iv": base64.b64encode(iv).decode("ascii"),
            "ct": base64.b64encode(ct).decode("ascii"),
            "ts": ts,
        },
        separators=(",", ":"),
    )


def decrypt_envelope(
    token: str,
    topic: str,
    raw: str,
    *,
    now_ms: int | None = None,
    max_skew_ms: int = DEFAULT_MAX_SKEW_MS,
) -> dict[str, Any] | None:
    """Decrypt and verify an AES-256-GCM MQTT envelope bound to `topic` as AAD.

    Returns parsed JSON dict on success, or `None` on invalid format, auth failure,
    wrong topic AAD, or timestamp skew beyond `max_skew_ms`.
    """
    if not token or not topic or not raw:
        return None
    ts_now = int(now_ms if now_ms is not None else time.time() * 1000)
    try:
        obj = json.loads(raw)
        if not isinstance(obj, dict):
            return None
        if obj.get("v") != ENVELOPE_VERSION or obj.get("alg") != ALGORITHM:
            return None
        ts = int(obj.get("ts") or 0)
        if ts <= 0 or abs(ts_now - ts) > max_skew_ms:
            return None
        iv = base64.b64decode(str(obj["iv"]))
        if len(iv) != GCM_IV_BYTES:
            return None
        ct = base64.b64decode(str(obj["ct"]))
        key = derive_key(token, topic)
        plaintext = AESGCM(key).decrypt(iv, ct, topic.encode("utf-8")).decode("utf-8")
        parsed = json.loads(plaintext)
        return parsed if isinstance(parsed, dict) else {"value": parsed}
    except (ValueError, KeyError, TypeError, InvalidTag, UnicodeDecodeError):
        return None


def is_encrypted_envelope(raw: str) -> bool:
    """Return True if `raw` matches the v1 AES-256-GCM MQTT envelope shape."""
    text = (raw or "").strip()
    if not text.startswith("{"):
        return False
    try:
        obj = json.loads(text)
    except ValueError:
        return False
    return (
        isinstance(obj, dict)
        and obj.get("v") == ENVELOPE_VERSION
        and obj.get("alg") == ALGORITHM
        and "iv" in obj
        and "ct" in obj
    )

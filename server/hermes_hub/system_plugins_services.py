# SPDX-License-Identifier: GPL-3.0-only
"""Live service helpers for Cevlon core_system plugins (PINs, backups, repairs, companion WS)."""

from __future__ import annotations

import hashlib
import hmac
import io
import json
import logging
import os
import re
import secrets
import tarfile
import time
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

log = logging.getLogger("hub.system_plugins_services")

_SENSITIVE_KEY_RE = re.compile(r"(secret|token|password|api_?key|pin|hash|credential|private_?key|auth)", re.IGNORECASE)


def _data_dir() -> Path:
    return Path(os.environ.get("DATA_DIR", "/data"))


def _safe_label(raw: str) -> str:
    cleaned = re.sub(r"[^a-zA-Z0-9._-]+", "-", raw.strip()).strip(".-")
    return cleaned[:48] or "snapshot"


def hash_profile_pin(pin: str, *, salt: str | None = None) -> str:
    """Return salted PBKDF2-SHA256 digest string ``pbkdf2$<salt>$<hex>``."""
    use_salt = salt or secrets.token_hex(16)
    digest = hashlib.pbkdf2_hmac("sha256", pin.encode("utf-8"), use_salt.encode("utf-8"), 100_000).hex()
    return f"pbkdf2${use_salt}${digest}"


def verify_profile_pin_digest(pin: str, stored_hash: str) -> bool:
    """Verify submitted PIN against stored digest using ``hmac.compare_digest``."""
    stored = stored_hash.strip()
    if not stored:
        return False
    if stored.startswith("pbkdf2$"):
        parts = stored.split("$", 2)
        if len(parts) != 3 or not parts[1] or not parts[2]:
            return False
        candidate = hash_profile_pin(pin, salt=parts[1])
        return hmac.compare_digest(candidate, stored)
    if "$" in stored:
        salt, expected = stored.split("$", 1)
        if not salt or not expected:
            return False
        candidate_hex = hashlib.sha256(f"{salt}:{pin}".encode()).hexdigest()
        return hmac.compare_digest(candidate_hex, expected)
    if len(stored) == 64:
        return hmac.compare_digest(hashlib.sha256(pin.encode("utf-8")).hexdigest(), stored.lower())
    return False


def _sanitize_snapshot(obj: Any) -> Any:
    if isinstance(obj, dict):
        return {
            str(k): ("[REDACTED]" if _SENSITIVE_KEY_RE.search(str(k)) else _sanitize_snapshot(v))
            for k, v in obj.items()
        }
    if isinstance(obj, list):
        return [_sanitize_snapshot(item) for item in obj]
    return obj


def read_json_if_exists(path: Path) -> Any:
    if not path.is_file():
        return None
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as exc:
        log.debug("Skipped unreadable JSON %s: %s", path, exc)
        return None


def create_backup_archive(label: str, state_snapshot: dict[str, Any], *, version: str) -> dict[str, Any]:
    """Create a real ``.tar.gz`` backup archive with sanitized JSON snapshots and SHA-256 manifest."""
    data_dir = _data_dir()
    bdir = data_dir / "backups"
    bdir.mkdir(parents=True, exist_ok=True)
    safe_lbl = _safe_label(label)
    stamp = datetime.now(UTC).strftime("%Y%m%dT%H%M%SZ")
    nonce = secrets.token_hex(3)
    archive_name = f"cevlon-backup-{safe_lbl}-{stamp}-{nonce}.tar.gz"
    archive_path = bdir / archive_name

    payload_files: dict[str, Any] = {"system_plugins_state.json": _sanitize_snapshot(state_snapshot)}
    for fname in ("learned_routines.json", "routines.json", "settings.json", "runtime_settings.json"):
        loaded = read_json_if_exists(data_dir / fname)
        if loaded is not None:
            payload_files[fname] = _sanitize_snapshot(loaded)

    manifest_hashes: dict[str, str] = {}
    encoded_files: dict[str, bytes] = {}
    for fname, content in payload_files.items():
        raw = json.dumps(content, ensure_ascii=False, indent=2, sort_keys=True).encode("utf-8")
        encoded_files[fname] = raw
        manifest_hashes[fname] = hashlib.sha256(raw).hexdigest()

    manifest = {
        "backup_id": archive_name,
        "label": safe_lbl,
        "version": version,
        "created_at": datetime.now(UTC).isoformat(),
        "files": manifest_hashes,
    }
    manifest_bytes = json.dumps(manifest, ensure_ascii=False, indent=2, sort_keys=True).encode("utf-8")

    with tarfile.open(archive_path, mode="w:gz") as tar:
        for fname, raw in [*encoded_files.items(), ("manifest.json", manifest_bytes)]:
            info = tarfile.TarInfo(name=fname)
            info.size = len(raw)
            info.mtime = int(time.time())
            tar.addfile(info, io.BytesIO(raw))

    archive_bytes = archive_path.read_bytes()
    return {
        "ok": True,
        "backup_id": archive_name,
        "label": safe_lbl,
        "size_bytes": len(archive_bytes),
        "sha256": hashlib.sha256(archive_bytes).hexdigest(),
        "files": sorted(manifest_hashes.keys()),
    }


def verify_backup_archive(backup_path: Path) -> dict[str, Any]:
    """Validate a ``.tar.gz`` backup archive against its internal SHA-256 ``manifest.json``."""
    if not backup_path.is_file():
        return {"ok": False, "exists": False, "error": "backup_not_found"}
    if not backup_path.name.endswith((".tar.gz", ".tgz")):
        return {"ok": True, "exists": True, "verified": False, "reason": "legacy_format"}
    try:
        with tarfile.open(backup_path, mode="r:gz") as tar:
            members = {m.name: m for m in tar.getmembers() if m.isfile()}
            if "manifest.json" not in members:
                return {"ok": False, "exists": True, "verified": False, "error": "missing_manifest"}
            manifest_raw = tar.extractfile(members["manifest.json"])
            manifest = json.loads((manifest_raw.read() if manifest_raw else b"{}").decode("utf-8"))
            expected = manifest.get("files") if isinstance(manifest.get("files"), dict) else {}
            mismatches: list[str] = []
            for fname, exp_hash in expected.items():
                member = members.get(str(fname))
                if member is None:
                    mismatches.append(f"missing:{fname}")
                    continue
                fh = tar.extractfile(member)
                actual = hashlib.sha256(fh.read() if fh else b"").hexdigest()
                if not hmac.compare_digest(actual, str(exp_hash)):
                    mismatches.append(f"checksum:{fname}")
            if mismatches:
                return {
                    "ok": False,
                    "exists": True,
                    "verified": False,
                    "error": "checksum_mismatch",
                    "details": mismatches,
                }
            return {
                "ok": True,
                "exists": True,
                "verified": True,
                "files": sorted(expected.keys()),
                "created_at": manifest.get("created_at"),
            }
    except (OSError, tarfile.TarError, ValueError) as exc:
        return {"ok": False, "exists": True, "verified": False, "error": f"invalid_archive: {exc}"}


def get_live_companion_ws_ids() -> list[str]:
    """Return active non-closed WebSocket device IDs registered on ``mobile_link``."""
    try:
        from . import mobile_link

        conns = getattr(mobile_link, "_WS_CONNECTIONS", {}) or {}
        return [str(cid) for cid, ws in list(conns.items()) if ws is not None and not getattr(ws, "closed", True)]
    except Exception as exc:  # noqa: BLE001
        log.debug("Could not inspect mobile_link WS registry: %s", exc)
        return []


async def dispatch_companion_ws_frame(
    frame: dict[str, Any], *, target_device_id: str | None = None
) -> tuple[int, list[str]]:
    """Send a JSON frame over connected ``mobile_link`` WebSocket sessions."""
    try:
        from . import mobile_link

        conns = getattr(mobile_link, "_WS_CONNECTIONS", {}) or {}
    except Exception as exc:  # noqa: BLE001
        log.debug("mobile_link WS registry unavailable: %s", exc)
        return 0, []

    sent_to: list[str] = []
    for cid, ws in list(conns.items()):
        if target_device_id and str(cid) != target_device_id:
            continue
        if ws is None or getattr(ws, "closed", True):
            continue
        try:
            await ws.send_json(frame)
            sent_to.append(str(cid))
        except Exception as exc:  # noqa: BLE001
            log.warning("Failed sending command frame to WS peer %s: %s", cid, exc)
    return len(sent_to), sent_to


def collect_live_repairs(
    store: dict[str, Any],
    *,
    plugins_dir: Path,
    backups_dir: Path,
    provider_errors: dict[str, str] | None = None,
) -> tuple[list[dict[str, Any]], list[str]]:
    """Inspect live hub state and return ``(active_repairs, ignored_ids)``."""
    repairs: list[dict[str, Any]] = []
    ha_url = (os.getenv("HA_INTERNAL_URL") or os.getenv("HASS_URL") or "").strip()
    ha_token = (os.getenv("HASS_TOKEN") or os.getenv("HA_TOKEN") or os.getenv("HOME_ASSISTANT_TOKEN") or "").strip()
    if not ha_url or not ha_token:
        repairs.append(
            {
                "id": "missing_ha_config",
                "severity": "warning",
                "domain": "homeassistant",
                "title": "Home Assistant connection incomplete",
                "description": "Set HA_INTERNAL_URL and HA_TOKEN to enable smart-home state and weather sync.",
                "action": "configure_homeassistant",
            }
        )
    if not (os.getenv("JELLYFIN_INTERNAL_URL") or os.getenv("JELLYFIN_EXTERNAL_URL") or "").strip():
        repairs.append(
            {
                "id": "missing_jellyfin_url",
                "severity": "info",
                "domain": "jellyfin",
                "title": "Jellyfin URL not configured",
                "description": "Configure JELLYFIN_INTERNAL_URL or JELLYFIN_EXTERNAL_URL to enable media sync.",
                "action": "configure_jellyfin",
            }
        )
    if not backups_dir.is_dir() or not any(
        f.is_file() and f.suffix in {".gz", ".tgz", ".tar", ".zip", ".json"} for f in backups_dir.iterdir()
    ):
        repairs.append(
            {
                "id": "no_verified_backups",
                "severity": "warning",
                "domain": "backup",
                "title": "No backups found",
                "description": "Create a backup snapshot so configuration and plugin states can be restored.",
                "action": "backup.create",
            }
        )
    if not plugins_dir.is_dir():
        repairs.append(
            {
                "id": "plugins_dir_missing",
                "severity": "error",
                "domain": "plugins",
                "title": "Plugins directory missing",
                "description": f"Configured plugins directory does not exist: {plugins_dir}",
                "action": "check_plugins_dir",
            }
        )
    for provider, err_msg in sorted((provider_errors or {}).items()):
        repairs.append(
            {
                "id": f"plugin_error:{provider}",
                "severity": "error",
                "domain": "updates-hub",
                "title": f"Update provider error: {provider}",
                "description": str(err_msg),
                "action": "update.check",
            }
        )

    live_ids = set(get_live_companion_ws_ids())
    now = time.time()
    for peer in store.get("mesh_peers") or []:
        if not isinstance(peer, dict):
            continue
        pid = str(peer.get("peer_id") or "").strip()
        if pid and pid not in live_ids and (now - float(peer.get("last_seen") or 0.0) > 3600):
            repairs.append(
                {
                    "id": f"stale_peer:{pid}",
                    "severity": "info",
                    "domain": "device-mesh",
                    "title": f"Offline mesh peer: {peer.get('name') or pid}",
                    "description": f"Peer '{pid}' has no active WebSocket session and was last seen over 1 hour ago.",
                    "action": "mesh.heartbeat",
                }
            )
    for dev in store.get("phone_link_paired") or []:
        if not isinstance(dev, dict):
            continue
        did = str(dev.get("device_id") or "").strip()
        if did and did not in live_ids:
            repairs.append(
                {
                    "id": f"offline_phone:{did}",
                    "severity": "info",
                    "domain": "phone-link",
                    "title": f"Paired phone offline: {did}",
                    "description": f"Device '{did}' is paired but not currently connected over WebSocket.",
                    "action": "phone_link.status",
                }
            )

    ignored = sorted({str(x) for x in (store.get("repairs_ignored") or []) if x})
    ignored_set = set(ignored)
    return [r for r in repairs if r["id"] not in ignored_set], ignored

"""Single-latest-per-device automated backup & restore API (JSON + ZIP v2)."""

from __future__ import annotations

import asyncio
import hashlib
import json
import os
import re
import time
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends, File, Form, HTTPException, UploadFile
from fastapi.responses import FileResponse
from server.security_utils import sanitize_filename_segment

_SAFE_ID_RE = re.compile(r"^[a-zA-Z0-9._-]{1,64}$")
_MAX_BACKUP_BYTES = 128 * 1024 * 1024


def _safe_id(raw: str) -> str:
    try:
        clean = sanitize_filename_segment(raw)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail="Invalid backup/device identifier.") from exc
    if ".." in clean or not _SAFE_ID_RE.fullmatch(clean):
        raise HTTPException(status_code=400, detail="Invalid backup/device identifier.")
    return clean


def _detect_format(raw: bytes, filename: str = "", content_type: str = "") -> str:
    if raw.startswith(b"PK\x03\x04"):
        return "zip"
    if filename.lower().endswith(".zip") or "zip" in content_type.lower():
        return "zip"
    if raw.lstrip().startswith(b"{") or filename.lower().endswith(".json") or "json" in content_type.lower():
        return "json"
    return "zip"


def _atomic_write_bytes(target: Path, data: bytes) -> None:
    parent_abs = os.path.normpath(os.path.realpath(os.fspath(target.parent)))
    target_abs = os.path.normpath(os.path.realpath(os.fspath(target)))
    if not target_abs.startswith(parent_abs + os.sep):
        raise ValueError("Path escapes base directory")
    tmp_name = f".{Path(target_abs).name}.{os.getpid()}.tmp"
    tmp_abs = os.path.normpath(os.path.realpath(os.path.join(parent_abs, tmp_name)))
    if not tmp_abs.startswith(parent_abs + os.sep):
        raise ValueError("Path escapes base directory")
    tmp = Path(tmp_abs)
    tmp.write_bytes(data)
    tmp.replace(Path(target_abs))


def _safe_dev_dir(base_dir: Path, device_id: str) -> Path:
    clean_id = _safe_id(device_id)
    base_abs = os.path.normpath(os.path.realpath(os.fspath(base_dir)))
    target = os.path.normpath(os.path.realpath(os.path.join(base_abs, clean_id)))
    if not target.startswith(base_abs + os.sep):
        raise HTTPException(status_code=400, detail="Invalid backup/device path.")
    return Path(target)


def _safe_child(dev_dir: Path, name: str) -> Path:
    try:
        safe_name = sanitize_filename_segment(name)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail="Invalid backup filename.") from exc
    if ".." in safe_name:
        raise HTTPException(status_code=400, detail="Invalid backup filename.")
    base_abs = os.path.normpath(os.path.realpath(os.fspath(dev_dir)))
    target = os.path.normpath(os.path.realpath(os.path.join(base_abs, safe_name)))
    if not target.startswith(base_abs + os.sep):
        raise HTTPException(status_code=400, detail="Invalid backup path.")
    return Path(target)


def _list_device_backups(base_dir: Path, device_id: str) -> list[dict[str, Any]]:
    clean_dev = _safe_id(device_id)
    base_abs = os.path.normpath(os.path.realpath(os.fspath(base_dir)))
    dev_abs = os.path.normpath(os.path.realpath(os.path.join(base_abs, clean_dev)))
    if not dev_abs.startswith(base_abs + os.sep):
        raise HTTPException(status_code=400, detail="Invalid backup/device path.")
    dev_dir = Path(dev_abs)
    if not dev_dir.is_dir():
        return []
    items: list[dict[str, Any]] = []
    seen_ids: set[str] = set()
    for meta_path in sorted(dev_dir.glob("*.meta.json"), reverse=True):
        meta_abs = os.path.normpath(os.path.realpath(os.fspath(meta_path)))
        if not meta_abs.startswith(dev_abs + os.sep):
            continue
        try:
            meta = json.loads(Path(meta_abs).read_text(encoding="utf-8"))
            bid = _safe_id(str(meta["backup_id"]))
            fmt = meta.get("format", "zip")
            ext = "json" if fmt == "json" else "zip"
            cand_abs = os.path.normpath(os.path.realpath(os.path.join(dev_abs, f"{bid}.{ext}")))
            zip_abs = os.path.normpath(os.path.realpath(os.path.join(dev_abs, f"{bid}.zip")))
            if not cand_abs.startswith(dev_abs + os.sep) or not zip_abs.startswith(dev_abs + os.sep):
                continue
            if os.path.isfile(cand_abs) or os.path.isfile(zip_abs):
                items.append(meta)
                seen_ids.add(bid)
        except (OSError, ValueError, KeyError, HTTPException):
            continue
    for meta_path in sorted(dev_dir.glob("*.json"), reverse=True):
        if meta_path.name.endswith(".meta.json"):
            continue
        meta_abs = os.path.normpath(os.path.realpath(os.fspath(meta_path)))
        if not meta_abs.startswith(dev_abs + os.sep):
            continue
        try:
            meta = json.loads(Path(meta_abs).read_text(encoding="utf-8"))
            if not isinstance(meta, dict) or "backup_id" not in meta:
                continue
            bid = _safe_id(str(meta["backup_id"]))
            if bid in seen_ids:
                continue
            zip_abs = os.path.normpath(os.path.realpath(os.path.join(dev_abs, f"{bid}.zip")))
            if zip_abs.startswith(dev_abs + os.sep) and os.path.isfile(zip_abs):
                items.append(meta)
                seen_ids.add(bid)
        except (OSError, ValueError, KeyError, HTTPException):
            continue
    items.sort(key=lambda x: int(x.get("created_at") or 0), reverse=True)
    return items


def _find_archive(base_dir: Path, device_id: str, meta: dict[str, Any]) -> Path | None:
    clean_dev = _safe_id(device_id)
    base_abs = os.path.normpath(os.path.realpath(os.fspath(base_dir)))
    dev_abs = os.path.normpath(os.path.realpath(os.path.join(base_abs, clean_dev)))
    if not dev_abs.startswith(base_abs + os.sep):
        return None
    try:
        bid = _safe_id(str(meta["backup_id"]))
    except (KeyError, HTTPException):
        return None
    ext = "json" if meta.get("format") == "json" else "zip"
    for name in (f"{bid}.{ext}", f"{bid}.zip", f"{bid}.json"):
        cand_abs = os.path.normpath(os.path.realpath(os.path.join(dev_abs, name)))
        if cand_abs.startswith(dev_abs + os.sep) and os.path.isfile(cand_abs):
            return Path(cand_abs)
    return None


def _prune_device(base_dir: Path, device_id: str, max_count: int) -> None:
    clean_dev = _safe_id(device_id)
    base_abs = os.path.normpath(os.path.realpath(os.fspath(base_dir)))
    dev_abs = os.path.normpath(os.path.realpath(os.path.join(base_abs, clean_dev)))
    if not dev_abs.startswith(base_abs + os.sep):
        return
    dev_dir = Path(dev_abs)
    all_items = _list_device_backups(base_dir, clean_dev)
    keep_ids = {item["backup_id"] for item in all_items[:max_count]}
    for path in list(dev_dir.iterdir()):
        path_abs = os.path.normpath(os.path.realpath(os.fspath(path)))
        if not path_abs.startswith(dev_abs + os.sep):
            continue
        if not path.is_file() or path.name.startswith("."):
            continue
        stem = path.name[: -len(".meta.json")] if path.name.endswith(".meta.json") else path.stem
        if stem not in keep_ids:
            Path(path_abs).unlink(missing_ok=True)


def _store_backup_sync(
    base_dir: Path,
    max_count: int,
    dev: str,
    raw: bytes,
    fmt: str,
    effective_content_sha: str,
    sha256: str,
    now: int,
    platform: str,
    app_version: str,
    note: str,
    auto: bool,
) -> dict[str, Any]:
    base_abs = os.path.normpath(os.path.realpath(os.fspath(base_dir)))
    dev_abs = os.path.normpath(os.path.realpath(os.path.join(base_abs, dev)))
    if not dev_abs.startswith(base_abs + os.sep):
        raise HTTPException(status_code=400, detail="Invalid backup/device path.")
    dev_dir = Path(dev_abs)
    dev_dir.mkdir(parents=True, exist_ok=True)

    existing = _list_device_backups(base_dir, dev)
    if existing and (
        existing[0].get("content_sha256") == effective_content_sha
        or existing[0].get("sha256") == sha256
    ):
        meta = dict(existing[0])
        meta["last_checked_at"] = now
        meta_bid = _safe_id(str(meta["backup_id"]))
        meta_abs = os.path.normpath(os.path.realpath(os.path.join(dev_abs, f"{meta_bid}.meta.json")))
        if not meta_abs.startswith(dev_abs + os.sep):
            raise HTTPException(status_code=400, detail="Invalid backup metadata path.")
        _atomic_write_bytes(Path(meta_abs), json.dumps(meta).encode("utf-8"))
        _prune_device(base_dir, dev, max_count)
        return {"ok": True, "unchanged": True, "backup": meta}

    backup_id = "latest" if max_count == 1 else f"{int(time.time() * 1000)}_{sha256[:8]}"
    ext = "json" if fmt == "json" else "zip"
    other_ext = "zip" if ext == "json" else "json"
    arc_abs = os.path.normpath(os.path.realpath(os.path.join(dev_abs, f"{backup_id}.{ext}")))
    other_abs = os.path.normpath(os.path.realpath(os.path.join(dev_abs, f"{backup_id}.{other_ext}")))
    meta_abs = os.path.normpath(os.path.realpath(os.path.join(dev_abs, f"{backup_id}.meta.json")))
    if not arc_abs.startswith(dev_abs + os.sep) or not other_abs.startswith(dev_abs + os.sep) or not meta_abs.startswith(dev_abs + os.sep):
        raise HTTPException(status_code=400, detail="Invalid backup path.")
    _atomic_write_bytes(Path(arc_abs), raw)
    if max_count == 1:
        Path(other_abs).unlink(missing_ok=True)
    meta = {
        "backup_id": backup_id,
        "device_id": dev,
        "platform": platform.strip() or "android_tv",
        "created_at": now,
        "last_checked_at": now,
        "size_bytes": len(raw),
        "sha256": sha256,
        "content_sha256": effective_content_sha,
        "format": fmt,
        "app_version": app_version.strip(),
        "note": note.strip()[:200],
        "auto": bool(auto),
    }
    _atomic_write_bytes(Path(meta_abs), json.dumps(meta).encode("utf-8"))
    _prune_device(base_dir, dev, max_count)
    return {"ok": True, "unchanged": False, "backup": meta}


def _resolve_latest_backup_sync(base_dir: Path, device_id: str) -> tuple[str, dict[str, Any]]:
    items = _list_device_backups(base_dir, device_id)
    if not items:
        raise HTTPException(status_code=404, detail="No backups found for device.")
    latest = items[0]
    path = _find_archive(base_dir, device_id, latest)
    if path is None:
        raise HTTPException(status_code=404, detail="No backups found for device.")
    base_abs = os.path.normpath(os.path.realpath(os.fspath(base_dir)))
    path_abs = os.path.normpath(os.path.realpath(os.fspath(path)))
    if not path_abs.startswith(base_abs + os.sep):
        raise HTTPException(status_code=400, detail="Invalid backup path.")
    return path_abs, latest


def _resolve_backup_by_id_sync(base_dir: Path, bid: str, dev: str) -> tuple[str, str]:
    items = _list_device_backups(base_dir, dev)
    match = next((m for m in items if m.get("backup_id") == bid), None)
    base_abs = os.path.normpath(os.path.realpath(os.fspath(base_dir)))
    if match is not None:
        path = _find_archive(base_dir, dev, match)
        if path is not None:
            path_abs = os.path.normpath(os.path.realpath(os.fspath(path)))
            if not path_abs.startswith(base_abs + os.sep):
                raise HTTPException(status_code=400, detail="Invalid backup path.")
            media_type = "application/json" if match.get("format") == "json" else "application/zip"
            return path_abs, media_type
    dev_abs = os.path.normpath(os.path.realpath(os.path.join(base_abs, dev)))
    if not dev_abs.startswith(base_abs + os.sep):
        raise HTTPException(status_code=400, detail="Invalid backup/device path.")
    zip_abs = os.path.normpath(os.path.realpath(os.path.join(dev_abs, f"{bid}.zip")))
    if not zip_abs.startswith(dev_abs + os.sep) or not os.path.isfile(zip_abs):
        raise HTTPException(status_code=404, detail="Backup not found.")
    return zip_abs, "application/zip"


def _delete_backup_sync(base_dir: Path, bid: str, dev: str) -> dict[str, Any]:
    base_abs = os.path.normpath(os.path.realpath(os.fspath(base_dir)))
    dev_abs = os.path.normpath(os.path.realpath(os.path.join(base_abs, dev)))
    if not dev_abs.startswith(base_abs + os.sep):
        raise HTTPException(status_code=400, detail="Invalid backup/device path.")
    targets: list[Path] = []
    for ext in ("zip", "json", "meta.json"):
        cand_abs = os.path.normpath(os.path.realpath(os.path.join(dev_abs, f"{bid}.{ext}")))
        if not cand_abs.startswith(dev_abs + os.sep):
            raise HTTPException(status_code=400, detail="Invalid backup path.")
        targets.append(Path(cand_abs))
    existed = any(p.is_file() for p in targets)
    for p in targets:
        p.unlink(missing_ok=True)
    if not existed:
        raise HTTPException(status_code=404, detail="Backup not found.")
    return {"ok": True, "deleted": bid}


def build_backups_router(state: Any, get_user: Any, data_dir: Path) -> APIRouter:
    router = APIRouter(prefix="/api/v1/launcher/backups", tags=["launcher-backups"])
    user_auth = [Depends(get_user)]
    base_dir = data_dir / "launcher_backups"
    base_dir.mkdir(parents=True, exist_ok=True)
    raw_max = state.options.get("launcher_backup_max_count")
    max_count = max(1, int(raw_max) if raw_max is not None else 1)

    @router.get("", dependencies=user_auth)
    async def list_backups(device_id: str = "default") -> dict[str, Any]:
        return {"device_id": _safe_id(device_id), "backups": _list_device_backups(base_dir, device_id)}

    @router.get("/devices", dependencies=user_auth)
    async def list_backup_devices() -> dict[str, Any]:
        devices: list[dict[str, Any]] = []
        if base_dir.is_dir():
            for child in sorted(base_dir.iterdir()):
                if not child.is_dir() or not _SAFE_ID_RE.match(child.name):
                    continue
                items = _list_device_backups(base_dir, child.name)
                if items:
                    devices.append(items[0])
        devices.sort(key=lambda x: int(x.get("last_checked_at") or x.get("created_at") or 0), reverse=True)
        return {"devices": devices}

    @router.post("", dependencies=user_auth)
    async def upload_backup(
        device_id: str = Form("default"),
        platform: str = Form("android_tv"),
        app_version: str = Form(""),
        note: str = Form(""),
        content_sha256: str = Form(""),
        auto: bool = Form(False),
        archive: UploadFile = File(...),
    ) -> dict[str, Any]:
        dev = _safe_id(device_id)
        raw = await archive.read(_MAX_BACKUP_BYTES + 1)
        if not raw or len(raw) > _MAX_BACKUP_BYTES:
            raise HTTPException(status_code=413, detail="Backup archive empty or exceeds size limit.")
        now = int(time.time())
        sha256 = hashlib.sha256(raw).hexdigest()
        effective_content_sha = content_sha256.strip().lower() or sha256
        fmt = _detect_format(raw, archive.filename or "", archive.content_type or "")
        return await asyncio.to_thread(
            _store_backup_sync,
            base_dir,
            max_count,
            dev,
            raw,
            fmt,
            effective_content_sha,
            sha256,
            now,
            platform,
            app_version,
            note,
            auto,
        )

    @router.get("/latest/meta", dependencies=user_auth)
    async def get_latest_meta(device_id: str = "default") -> dict[str, Any]:
        items = _list_device_backups(base_dir, device_id)
        if not items:
            raise HTTPException(status_code=404, detail="No backups found for device.")
        return {"ok": True, "backup": items[0]}

    @router.get("/latest", dependencies=user_auth)
    async def download_latest(device_id: str = "default") -> FileResponse:
        path_abs, latest = await asyncio.to_thread(_resolve_latest_backup_sync, base_dir, device_id)
        media_type = "application/json" if latest.get("format") == "json" else "application/zip"
        return FileResponse(
            path_abs,
            media_type=media_type,
            filename=Path(path_abs).name,
            headers={
                "X-Backup-Sha256": str(latest.get("content_sha256") or latest.get("sha256") or ""),
                "X-Backup-Platform": str(latest.get("platform") or "android_tv"),
            },
        )

    @router.get("/{backup_id}", dependencies=user_auth)
    async def download_backup(backup_id: str, device_id: str = "default") -> FileResponse:
        bid = _safe_id(backup_id)
        dev = _safe_id(device_id)
        path_abs, media_type = await asyncio.to_thread(_resolve_backup_by_id_sync, base_dir, bid, dev)
        return FileResponse(path_abs, media_type=media_type, filename=Path(path_abs).name)

    @router.delete("/{backup_id}", dependencies=user_auth)
    async def delete_backup(backup_id: str, device_id: str = "default") -> dict[str, Any]:
        bid = _safe_id(backup_id)
        dev = _safe_id(device_id)
        return await asyncio.to_thread(_delete_backup_sync, base_dir, bid, dev)

    @router.post("/github/device/start", dependencies=user_auth)
    async def github_gist_device_start() -> dict[str, Any]:
        from .github_device_relay import start_gist_device_flow

        return await asyncio.to_thread(start_gist_device_flow, scope="gist")

    @router.post("/github/device/poll", dependencies=user_auth)
    async def github_gist_device_poll(body: dict[str, Any]) -> dict[str, Any]:
        from .github_device_relay import poll_gist_device_flow

        device_code = str(body.get("device_code") or "").strip()
        if not device_code:
            raise HTTPException(status_code=400, detail="device_code is required.")
        return await asyncio.to_thread(poll_gist_device_flow, device_code)

    return router

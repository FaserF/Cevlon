# SPDX-License-Identifier: GPL-3.0-only
"""Tier 3 Home Assistant style internal system plugin handlers with atomic JSON persistence."""

from __future__ import annotations

import secrets
import time
import uuid
from typing import Any

from aiohttp import web

from .system_plugins_services import get_live_companion_ws_ids
from .system_plugins_tier2 import load_system_plugin_store, save_system_plugin_store

TIER3_SLUGS: frozenset[str] = frozenset(
    {
        "scrum-board",
        "timers-alarms",
        "device-mesh",
        "shared-sessions",
        "radio-lyrics",
        "companion-adb",
    }
)


def _list_field(store: dict[str, Any], key: str) -> list[dict[str, Any]]:
    raw = store.get(key)
    return [x for x in raw if isinstance(x, dict)] if isinstance(raw, list) else []


def read_tier3_state(slug: str) -> dict[str, Any] | None:
    store = load_system_plugin_store()
    if slug == "scrum-board":
        tasks = _list_field(store, "scrum_tasks")
        open_tasks = [t for t in tasks if t.get("status") != "done"]
        sprint = str(store.get("scrum_active_sprint") or "default")
        return {
            "slug": slug,
            "entities": {
                "sensor.cevlon_scrum_open_tasks": len(open_tasks),
                "sensor.cevlon_scrum_active_sprint": sprint,
            },
            "active_sprint": sprint,
            "tasks": tasks,
        }
    if slug == "timers-alarms":
        timers = [t for t in _list_field(store, "timers") if t.get("status") == "running"]
        alarms = _list_field(store, "alarms")
        next_alarm = sorted(alarms, key=lambda a: str(a.get("time_hhmm") or "99:99"))[0]["time_hhmm"] if alarms else None
        return {
            "slug": slug,
            "entities": {
                "sensor.cevlon_active_timers": len(timers),
                "sensor.cevlon_next_alarm": next_alarm,
            },
            "timers": timers,
            "alarms": alarms,
        }
    if slug == "device-mesh":
        peers = _list_field(store, "mesh_peers")
        live_ids = get_live_companion_ws_ids()
        return {
            "slug": slug,
            "entities": {
                "sensor.cevlon_mesh_peers": len(peers),
                "binary_sensor.cevlon_mesh_healthy": len(live_ids) > 0,
            },
            "status": "online" if live_ids else "offline",
            "connected_peers": live_ids,
            "peers": peers,
        }
    if slug == "shared-sessions":
        sessions = _list_field(store, "shared_sessions")
        return {
            "slug": slug,
            "entities": {
                "sensor.cevlon_shared_sessions_active": len(sessions),
                "binary_sensor.cevlon_guest_join_enabled": bool(store.get("guest_join_enabled", True)),
            },
            "sessions": sessions,
        }
    if slug == "radio-lyrics":
        favs = _list_field(store, "radio_favorites")
        provider = str(store.get("lyrics_provider") or "lrclib")
        return {
            "slug": slug,
            "entities": {
                "sensor.cevlon_radio_favorites_count": len(favs),
                "sensor.cevlon_lyrics_provider": provider,
            },
            "favorites": favs,
            "lyrics_provider": provider,
        }
    if slug == "companion-adb":
        devices = _list_field(store, "adb_devices")
        live_ids = get_live_companion_ws_ids()
        return {
            "slug": slug,
            "entities": {
                "sensor.cevlon_adb_paired_devices": len(devices),
                "binary_sensor.cevlon_companion_bridge_ready": len(live_ids) > 0,
            },
            "status": "online" if live_ids else "offline",
            "connected_peers": live_ids,
            "devices": devices,
        }
    return None


def _dispatch_scrum(store: dict[str, Any], action: str, body: dict[str, Any]) -> web.Response | None:
    tasks = _list_field(store, "scrum_tasks")
    if action == "scrum.list_tasks":
        status = str(body.get("status") or "").strip()
        filtered = [t for t in tasks if t.get("status") == status] if status else tasks
        return web.json_response({"ok": True, "tasks": filtered})
    if action == "scrum.create_task":
        title = str(body.get("title") or "").strip()
        if not title:
            return web.json_response({"ok": False, "error": "missing title"}, status=400)
        task = {
            "task_id": uuid.uuid4().hex[:10],
            "title": title,
            "status": str(body.get("status") or "todo").strip() or "todo",
            "sprint": str(body.get("sprint") or store.get("scrum_active_sprint") or "default").strip(),
            "created_at": time.time(),
        }
        tasks.append(task)
        store["scrum_tasks"] = tasks
        save_system_plugin_store(store)
        return web.json_response({"ok": True, "task": task})
    if action in {"scrum.move_task", "scrum.complete_task"}:
        task_id = str(body.get("task_id") or "").strip()
        if not task_id:
            return web.json_response({"ok": False, "error": "missing task_id"}, status=400)
        target_status = "done" if action == "scrum.complete_task" else str(body.get("status") or "").strip()
        if not target_status:
            return web.json_response({"ok": False, "error": "missing status"}, status=400)
        for task in tasks:
            if task.get("task_id") == task_id:
                task["status"] = target_status
                task["updated_at"] = time.time()
                store["scrum_tasks"] = tasks
                save_system_plugin_store(store)
                return web.json_response({"ok": True, "task": task})
        return web.json_response({"ok": False, "error": f"task not found: {task_id}"}, status=404)
    return None


def _dispatch_timers_alarms(store: dict[str, Any], action: str, body: dict[str, Any]) -> web.Response | None:
    timers = _list_field(store, "timers")
    alarms = _list_field(store, "alarms")
    if action == "timers.start":
        label = str(body.get("label") or "").strip()
        try:
            dur = int(body.get("duration_seconds") or 0)
        except TypeError, ValueError:
            return web.json_response({"ok": False, "error": "invalid duration_seconds"}, status=400)
        if not label or dur <= 0:
            return web.json_response({"ok": False, "error": "missing label or positive duration_seconds"}, status=400)
        now = time.time()
        timer = {"timer_id": uuid.uuid4().hex[:10], "label": label, "duration_seconds": dur, "ends_at": now + dur, "status": "running"}
        timers.append(timer)
        store["timers"] = timers
        save_system_plugin_store(store)
        return web.json_response({"ok": True, "timer": timer})
    if action == "timers.cancel":
        tid = str(body.get("timer_id") or "").strip()
        remaining = [t for t in timers if t.get("timer_id") != tid]
        if not tid or len(remaining) == len(timers):
            return web.json_response({"ok": False, "error": f"timer not found: {tid}"}, status=404)
        store["timers"] = remaining
        save_system_plugin_store(store)
        return web.json_response({"ok": True, "cancelled": tid})
    if action == "alarms.set":
        label = str(body.get("label") or "").strip()
        hhmm = str(body.get("time_hhmm") or "").strip()
        if not label or len(hhmm) != 5 or hhmm[2] != ":":
            return web.json_response({"ok": False, "error": "invalid label or time_hhmm (expected HH:MM)"}, status=400)
        alarm = {"alarm_id": uuid.uuid4().hex[:10], "label": label, "time_hhmm": hhmm, "days": list(body.get("days") or []), "snooze_minutes": 0}
        alarms.append(alarm)
        store["alarms"] = alarms
        save_system_plugin_store(store)
        return web.json_response({"ok": True, "alarm": alarm})
    if action == "alarms.snooze":
        aid = str(body.get("alarm_id") or "").strip()
        mins = int(body.get("minutes") or 9)
        for alarm in alarms:
            if alarm.get("alarm_id") == aid:
                alarm["snooze_minutes"] = max(1, min(120, mins))
                store["alarms"] = alarms
                save_system_plugin_store(store)
                return web.json_response({"ok": True, "alarm": alarm})
        return web.json_response({"ok": False, "error": f"alarm not found: {aid}"}, status=404)
    return None


def _dispatch_mesh_sessions(store: dict[str, Any], slug: str, action: str, body: dict[str, Any]) -> web.Response | None:
    if slug == "device-mesh":
        peers = _list_field(store, "mesh_peers")
        if action == "mesh.list_peers":
            return web.json_response({"ok": True, "peers": peers})
        if action == "mesh.register_peer":
            pid = str(body.get("peer_id") or "").strip()
            if not pid:
                return web.json_response({"ok": False, "error": "missing peer_id"}, status=400)
            peers = [p for p in peers if p.get("peer_id") != pid]
            peers.append({"peer_id": pid, "name": str(body.get("name") or pid), "platform": str(body.get("platform") or "unknown"), "last_seen": time.time()})
            store["mesh_peers"] = peers
            save_system_plugin_store(store)
            return web.json_response({"ok": True, "peers": peers})
        if action == "mesh.heartbeat":
            pid = str(body.get("peer_id") or "").strip()
            for p in peers:
                if p.get("peer_id") == pid:
                    p["last_seen"] = time.time()
                    store["mesh_peers"] = peers
                    save_system_plugin_store(store)
                    return web.json_response({"ok": True, "peer": p})
            return web.json_response({"ok": False, "error": f"peer not found: {pid}"}, status=404)
        if action == "mesh.remove_peer":
            pid = str(body.get("peer_id") or "").strip()
            remaining = [p for p in peers if p.get("peer_id") != pid]
            if not pid or len(remaining) == len(peers):
                return web.json_response({"ok": False, "error": f"peer not found: {pid}"}, status=404)
            store["mesh_peers"] = remaining
            save_system_plugin_store(store)
            return web.json_response({"ok": True, "removed": pid})
    if slug == "shared-sessions":
        sessions = _list_field(store, "shared_sessions")
        if action == "sessions.list":
            return web.json_response({"ok": True, "sessions": sessions})
        if action == "sessions.create_invite":
            title = str(body.get("title") or "").strip()
            if not title:
                return web.json_response({"ok": False, "error": "missing title"}, status=400)
            ttl = max(5, min(1440, int(body.get("ttl_minutes") or 60)))
            sess = {"session_id": uuid.uuid4().hex[:10], "invite_code": secrets.token_hex(4), "title": title, "expires_at": time.time() + ttl * 60}
            sessions.append(sess)
            store["shared_sessions"] = sessions
            save_system_plugin_store(store)
            return web.json_response({"ok": True, "session": sess})
        if action == "sessions.revoke":
            sid = str(body.get("session_id") or "").strip()
            remaining = [s for s in sessions if s.get("session_id") != sid]
            if not sid or len(remaining) == len(sessions):
                return web.json_response({"ok": False, "error": f"session not found: {sid}"}, status=404)
            store["shared_sessions"] = remaining
            save_system_plugin_store(store)
            return web.json_response({"ok": True, "revoked": sid})
    return None


def _dispatch_radio_adb(store: dict[str, Any], slug: str, action: str, body: dict[str, Any]) -> web.Response | None:
    if slug == "radio-lyrics":
        favs = _list_field(store, "radio_favorites")
        if action == "radio.list_favorites":
            return web.json_response({"ok": True, "favorites": favs})
        if action == "radio.add_favorite":
            sid = str(body.get("station_id") or "").strip()
            name = str(body.get("name") or "").strip()
            if not sid or not name:
                return web.json_response({"ok": False, "error": "missing station_id or name"}, status=400)
            favs = [f for f in favs if f.get("station_id") != sid]
            favs.append({"station_id": sid, "name": name, "stream_url": str(body.get("stream_url") or "")})
            store["radio_favorites"] = favs
            save_system_plugin_store(store)
            return web.json_response({"ok": True, "favorites": favs})
        if action == "radio.remove_favorite":
            sid = str(body.get("station_id") or "").strip()
            remaining = [f for f in favs if f.get("station_id") != sid]
            if not sid or len(remaining) == len(favs):
                return web.json_response({"ok": False, "error": f"station not found: {sid}"}, status=404)
            store["radio_favorites"] = remaining
            save_system_plugin_store(store)
            return web.json_response({"ok": True, "removed": sid})
        if action == "lyrics.set_provider":
            provider = str(body.get("provider") or "").strip().lower()
            if provider not in {"lrclib", "builtin", "none"}:
                return web.json_response({"ok": False, "error": "invalid lyrics provider"}, status=400)
            store["lyrics_provider"] = provider
            save_system_plugin_store(store)
            return web.json_response({"ok": True, "lyrics_provider": provider})
    if slug == "companion-adb":
        devices = _list_field(store, "adb_devices")
        if action == "adb.list_devices":
            return web.json_response({"ok": True, "devices": devices})
        if action == "adb.pair_device":
            did = str(body.get("device_id") or "").strip()
            if not did:
                return web.json_response({"ok": False, "error": "missing device_id"}, status=400)
            devices = [d for d in devices if d.get("device_id") != did]
            devices.append({"device_id": did, "name": str(body.get("name") or did), "paired_at": time.time()})
            store["adb_devices"] = devices
            save_system_plugin_store(store)
            live_ids = get_live_companion_ws_ids()
            return web.json_response(
                {
                    "ok": True,
                    "devices": devices,
                    "status": "online" if live_ids else "offline",
                    "connected_peers": live_ids,
                }
            )
        if action == "adb.unpair_device":
            did = str(body.get("device_id") or "").strip()
            remaining = [d for d in devices if d.get("device_id") != did]
            if not did or len(remaining) == len(devices):
                return web.json_response({"ok": False, "error": f"device not found: {did}"}, status=404)
            store["adb_devices"] = remaining
            save_system_plugin_store(store)
            return web.json_response({"ok": True, "unpaired": did})
        if action == "adb.send_key":
            did = str(body.get("device_id") or "").strip()
            keycode = str(body.get("keycode") or "").strip()
            if not did or not keycode:
                return web.json_response({"ok": False, "error": "missing device_id or keycode"}, status=400)
            if all(d.get("device_id") != did for d in devices):
                return web.json_response({"ok": False, "error": f"device not paired: {did}"}, status=404)
            return web.json_response(
                {
                    "ok": False,
                    "status": "offline",
                    "device_id": did,
                    "keycode": keycode,
                    "queued": False,
                    "dispatched": 0,
                }
            )
    return None


def dispatch_tier3_action(slug: str, action: str, body: dict[str, Any]) -> web.Response:
    store = load_system_plugin_store()
    if slug == "scrum-board":
        res = _dispatch_scrum(store, action, body)
    elif slug == "timers-alarms":
        res = _dispatch_timers_alarms(store, action, body)
    elif slug in {"device-mesh", "shared-sessions"}:
        res = _dispatch_mesh_sessions(store, slug, action, body)
    elif slug in {"radio-lyrics", "companion-adb"}:
        res = _dispatch_radio_adb(store, slug, action, body)
    else:
        res = None
    if res is not None:
        return res
    return web.json_response({"ok": False, "error": f"unknown action '{action}' for '{slug}'"}, status=404)

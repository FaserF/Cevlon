#!/usr/bin/env python3
"""Authenticated read-only health, account-status, and relay-state sidecar for central agx."""

from __future__ import annotations

import hmac
import http.server
import json
import os
import re
import socket
from pathlib import Path
from typing import Any

AGX_HOME = Path(os.environ.get("AGX_HOME", "/data/agx"))
RELAYS_DIR = AGX_HOME / "mcp_relays"
LISTEN_HOST = os.environ.get("AGX_STATUS_HOST", "0.0.0.0")
LISTEN_PORT = int(os.environ.get("AGX_STATUS_PORT", "18089"))
SAFE_KEY_RE = re.compile(r"^[a-zA-Z0-9_-]{1,80}$")

# Fields permitted in /relay/<session_key> responses (never leak raw tokens/cookies).
_RELAY_ALLOWED_KEYS = {
    "relay_enabled",
    "model",
    "model_display",
    "effort",
    "conversation_id",
    "subagent_id",
    "updated_at",
}


def _tcp_open(port: int, timeout: float = 0.8) -> bool:
    try:
        with socket.create_connection(("127.0.0.1", port), timeout=timeout):
            return True
    except OSError:
        return False


def _authorized(header_val: str) -> bool:
    tokens = [
        os.environ.get("AGX_RELAY_TOKEN", "").strip(),
        os.environ.get("AGX_GATEWAY_API_KEY", "").strip(),
    ]
    tokens = [t for t in tokens if t]
    if not tokens:
        return False
    val = (header_val or "").strip()
    if val.lower().startswith("bearer "):
        val = val[7:].strip()
    if not val:
        return False
    return any(hmac.compare_digest(val, tok) for tok in tokens)


def _read_accounts_summary() -> dict[str, Any]:
    pool_file = AGX_HOME / "accounts.json"
    if not pool_file.is_file():
        return {"accounts": [], "count": 0}
    try:
        data = json.loads(pool_file.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError):
        return {"accounts": [], "count": 0, "error": "unreadable"}
    raw_items = data.get("accounts") if isinstance(data, dict) else None
    if not isinstance(raw_items, list):
        return {"accounts": [], "count": 0}
    sanitized = []
    for item in raw_items:
        if not isinstance(item, dict):
            continue
        sanitized.append(
            {
                "name": str(item.get("name") or ""),
                "enabled": bool(item.get("enabled", True)),
                "tier": str(item.get("tier") or item.get("tier_badge") or ""),
                "cooldown_until": item.get("cooldown_until"),
            }
        )
    return {
        "active": data.get("active"),
        "count": len(sanitized),
        "accounts": sanitized,
    }


class RelayStatusHandler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, format: str, *args: Any) -> None:
        return

    def _send_json(self, code: int, payload: dict[str, Any]) -> None:
        raw = (json.dumps(payload, ensure_ascii=False) + "\n").encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self) -> None:
        path = self.path.split("?", 1)[0].rstrip("/") or "/"
        if path == "/health":
            gw_ok = _tcp_open(18080)
            mcp_ok = _tcp_open(18088)
            code = 200 if (gw_ok and mcp_ok) else 503
            self._send_json(
                code,
                {
                    "status": "ok" if code == 200 else "degraded",
                    "gateway": gw_ok,
                    "mcp_http": mcp_ok,
                },
            )
            return

        if not _authorized(self.headers.get("Authorization", "")):
            self._send_json(401, {"error": "unauthorized"})
            return

        if path == "/accounts/status":
            self._send_json(200, _read_accounts_summary())
            return

        if path.startswith("/relay/"):
            key = path[len("/relay/") :]
            if not SAFE_KEY_RE.fullmatch(key) or ".." in key or "/" in key or "\\" in key or "\x00" in key:
                self._send_json(400, {"error": "invalid_session_key"})
                return
            base_abs = os.path.normpath(os.path.realpath(os.fspath(RELAYS_DIR)))
            relay_abs = os.path.normpath(os.path.realpath(os.path.join(base_abs, f"{key.lower()}.json")))
            if not relay_abs.startswith(base_abs + os.sep):
                self._send_json(400, {"error": "invalid_path"})
                return
            if not os.path.isfile(relay_abs):
                self._send_json(200, {"relay_enabled": False})
                return
            try:
                raw_doc = json.loads(Path(relay_abs).read_text(encoding="utf-8"))
                if not isinstance(raw_doc, dict):
                    raw_doc = {}
            except (OSError, json.JSONDecodeError):
                raw_doc = {}
            sanitized = {k: raw_doc[k] for k in _RELAY_ALLOWED_KEYS if k in raw_doc}
            sanitized.setdefault("relay_enabled", False)
            self._send_json(200, sanitized)
            return

        self._send_json(404, {"error": "not_found"})


def main() -> int:
    srv = http.server.ThreadingHTTPServer(
        (LISTEN_HOST, LISTEN_PORT), RelayStatusHandler
    )
    srv.daemon_threads = True
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        return 0
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

#!/usr/bin/env bash
set -euo pipefail

export AGX_HOME="${AGX_HOME:-/data/agx}"
export XDG_CONFIG_HOME="/data"
mkdir -p "${AGX_HOME}" "${AGX_HOME}/mcp_relays"
chmod 700 "${AGX_HOME}" "${AGX_HOME}/mcp_relays"

# Seed mcp_http_config.json and gateway_config.json from env without overwriting account pool cookies
python3 - <<'PY'
import json, os, secrets, time
from pathlib import Path

home = Path(os.environ["AGX_HOME"])

def write_secret(path: Path, data: dict) -> None:
    tmp = path.with_suffix(".json.tmp")
    tmp.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    os.chmod(tmp, 0o600)
    tmp.replace(path)

def read_json(path: Path) -> dict:
    if not path.is_file():
        return {}
    try:
        d = json.loads(path.read_text(encoding="utf-8"))
        return d if isinstance(d, dict) else {}
    except (OSError, json.JSONDecodeError):
        return {}

# 1. mcp_http_config.json
mcp_path = home / "mcp_http_config.json"
mcfg = read_json(mcp_path)
path_secret = os.environ.get("AGX_MCP_PATH_SECRET", "").strip()
master_key = os.environ.get("AGX_MCP_MASTER_KEY", "").strip()
if path_secret:
    mcfg["path_secret"] = path_secret
elif not mcfg.get("path_secret"):
    mcfg["path_secret"] = secrets.token_urlsafe(24)
if master_key:
    mcfg["master_key"] = master_key
elif not mcfg.get("master_key"):
    mcfg["master_key"] = "agk_" + secrets.token_urlsafe(32)
if not mcfg.get("signing_secret"):
    mcfg["signing_secret"] = secrets.token_urlsafe(32)
mcfg["host"] = "0.0.0.0"
mcfg["port"] = int(os.environ.get("AGX_MCP_PORT", "18088"))
mcfg["read_only"] = False
mcfg["allow_query_token"] = False
mcfg["idle_timeout_minutes"] = 0
raw_hosts = [
    "agx",
    "agx:18088",
    "127.0.0.1",
    "127.0.0.1:18088",
    "localhost",
]
extra = [h.strip().lower() for h in os.environ.get("AGX_ALLOWED_HOSTS", "").split(",") if h.strip()]
mcfg["allowed_hosts"] = sorted({*raw_hosts, *extra})
mcfg.setdefault("allowed_origins", [])
mcfg.setdefault("revoked_jtis", [])
mcfg.setdefault("created_at", time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()))
mcfg["updated_at"] = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
write_secret(mcp_path, mcfg)

# 2. gateway_config.json
gw_path = home / "gateway_config.json"
gcfg = read_json(gw_path)
gw_key = os.environ.get("AGX_GATEWAY_API_KEY", "").strip()
gcfg["host"] = "0.0.0.0"
gcfg["port"] = int(os.environ.get("AGX_GATEWAY_PORT", "18080"))
gcfg.setdefault("project", "agx-local")
gcfg.setdefault("location", "global")
gcfg.setdefault("api_version", "v1beta1")
gcfg.setdefault("default_model", "")
gcfg.setdefault("default_effort", "")
gcfg.setdefault("transport", "webchannel")
gcfg.setdefault("feature_mode", "auto")
keys = gcfg.get("keys") if isinstance(gcfg.get("keys"), list) else []
if gw_key:
    found = False
    for rec in keys:
        if isinstance(rec, dict) and rec.get("name") == "default":
            rec["key"] = gw_key
            rec["enabled"] = True
            found = True
    if not found:
        keys.insert(0, {
            "id": "vk_default",
            "name": "default",
            "key": gw_key,
            "style": "custom",
            "enabled": True,
            "created_at": time.strftime("%Y-%m-%d %H:%M:%S"),
        })
elif not keys:
    keys.insert(0, {
        "id": "vk_default",
        "name": "default",
        "key": "AQ." + secrets.token_urlsafe(36),
        "style": "vertex",
        "enabled": True,
        "created_at": time.strftime("%Y-%m-%d %H:%M:%S"),
    })
gcfg["keys"] = keys
gcfg["updated_at"] = time.strftime("%Y-%m-%d %H:%M:%S")
write_secret(gw_path, gcfg)

print(f"[agx-entrypoint] Config ready: mcp=0.0.0.0:{mcfg['port']}, gw=0.0.0.0:{gcfg['port']}, hosts={len(mcfg['allowed_hosts'])}")
PY

# Start periodic CDP cookie-freshness watchdog in background (6h + jitter)
(
  sleep 300
  while true; do
    jitter=$(( RANDOM % 900 ))
    sleep "$jitter"
    agx status >/dev/null 2>&1 || echo "[agx-watchdog] WARN: agx status returned non-zero; check cookies/CDP profile." >&2
    sleep 21600
  done
) &

# Redact secret MCP path prefix and API key values before emitting to container logs
redact_stream() {
  sed -u -E \
    -e 's|(http://0\.0\.0\.0:[0-9]+/)[^/[:space:]]+(/mcp)|\1<REDACTED_PATH>\2|g' \
    -e 's|(https://[^/]+/)[^/[:space:]]+(/mcp)|\1<REDACTED_PATH>\2|g' \
    -e 's|(API Key:[[:space:]]+).*|\1<REDACTED>|g'
}

# Start MCP HTTP server, OpenAI/Anthropic/Vertex Gateway, and relay/health sidecar
ALLOW_HOST_ARGS=(--allow-host agx --allow-host agx:18088 --allow-host 127.0.0.1)
if [[ -n "${AGX_ALLOWED_HOSTS:-}" ]]; then
  IFS=',' read -r -a _extra_hosts <<< "${AGX_ALLOWED_HOSTS}"
  for _h in "${_extra_hosts[@]}"; do
    _h="${_h//[[:space:]]/}"
    [[ -n "${_h}" ]] && ALLOW_HOST_ARGS+=(--allow-host "${_h}")
  done
fi
agx mcp-http start --host 0.0.0.0 --port "${AGX_MCP_PORT:-18088}" --idle-timeout 0 --read-write \
  "${ALLOW_HOST_ARGS[@]}" 2>&1 | redact_stream &
PID_MCP=$!

agx gateway start --host 0.0.0.0 --port "${AGX_GATEWAY_PORT:-18080}" 2>&1 | redact_stream &
PID_GW=$!

python3 /usr/local/bin/relay_status_server.py &
PID_SIDE=$!

cleanup() {
  kill -TERM "$PID_MCP" "$PID_GW" "$PID_SIDE" 2>/dev/null || true
  pkill -TERM -f "agx (mcp-http|gateway) start" 2>/dev/null || true
  wait "$PID_MCP" "$PID_GW" "$PID_SIDE" 2>/dev/null || true
}
trap cleanup SIGTERM SIGINT

wait -n "$PID_MCP" "$PID_GW" "$PID_SIDE"
echo "[agx-entrypoint] One supervised process exited; shutting down container for restart." >&2
cleanup
exit 1

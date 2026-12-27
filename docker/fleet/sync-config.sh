#!/usr/bin/env bash
# Role-aware sync of unified Antigravity/OpenCode/Hermes config from FaserF/Cevlon/docker/fleet/.
set -euo pipefail

CONFIG_SRC="${AGY_CONFIG_SRC:-/opt/antigravity-config}"
ROLE=""
DRY_RUN=0

while [ $# -gt 0 ]; do
  case "$1" in
    --role) ROLE="${2:-}"; shift 2 ;;
    --role=*) ROLE="${1#--role=}"; shift ;;
    --dry-run) DRY_RUN=1; shift ;;
    *) echo "[config-sync] Unknown arg: $1" >&2; exit 2 ;;
  esac
done

if [ -z "$ROLE" ]; then
  ROLE="${AGY_NODE:-primary}"
fi

GEMINI_DIR="${GEMINI_DIR:-${HOME}/.gemini}"
GEMINI_CONFIG_DIR="${GEMINI_CONFIG_DIR:-${GEMINI_DIR}/config}"
MCPHUB_BASE="${MCPHUB_BASE_URL:-https://mcphub.example.com}"
MCPHUB_SMART_URL="${MCPHUB_URL:-${MCPHUB_BASE}/mcp/\$smart}"
MCPHUB_AGX_URL="${MCPHUB_BASE}/mcp/agx"
HA_SKILLS=(ha-automations ha-dashboards ha-device-control ha-diagnostics ha-helpers ha-notifications)
HA_RULES=(ha-harness.md ha-yaml-standards.md)
PRUNE_SKILLS=(git-pr-workflow python-quality quotanap security-and-guardrails multi-agent-orchestration hermes-agent-acp-skill jules-orchestration paseo-orchestration animate)
DESIGN_SKILLS=(apple-design design-taste-frontend emil-design-eng fix-layout-shift frontend-design impeccable)
PRUNE_MCPS=(paseo paseo-oracle ha-paseo dell-worker compute-workers rea home-assistant-custom aegisbot-mcp shielddns-mcp entramirror-mcp home-assistant mcphub-ha)

# renovate: datasource=github-releases depName=obra/superpowers
SUPERPOWERS_PINNED_VERSION="7.1.0"

install_superpowers_agy() {
  [ "$DRY_RUN" -eq 1 ] && { echo "[dry-run] install/update obra/superpowers v${SUPERPOWERS_PINNED_VERSION} (agy)"; return 0; }
  local dst="${GEMINI_CONFIG_DIR}/plugins/superpowers"
  if [ "${AGY_ENABLE_SUPERPOWERS:-true}" != "true" ]; then
    rm -rf "$dst"
    return 0
  fi
  if [ -d /opt/superpowers ]; then
    rm -rf "$dst" && mkdir -p "$dst"
    cp -a /opt/superpowers/. "${dst}/"
    echo "[config-sync] Installed bundled superpowers -> ${dst}"
  elif command -v agy >/dev/null 2>&1; then
    agy plugin install https://github.com/obra/superpowers >/dev/null 2>&1 && echo "[config-sync] Installed superpowers via agy" || true
  fi
}

install_superpowers_hermes() {
  [ "$DRY_RUN" -eq 1 ] && { echo "[dry-run] install/update obra/superpowers v${SUPERPOWERS_PINNED_VERSION} (hermes)"; return 0; }
  local plugins_dir="${HERMES_PLUGINS_DIR:-./data/hermes/plugins}"
  local dst="${plugins_dir}/superpowers"
  if command -v hermes >/dev/null 2>&1; then
    hermes plugins install obra/superpowers --force >/dev/null 2>&1 || true
    hermes plugins enable superpowers >/dev/null 2>&1 || true
  elif [ -d "$plugins_dir" ] && [ -w "$plugins_dir" ] && command -v git >/dev/null 2>&1; then
    if [ -d "${dst}/.git" ]; then
      git -C "$dst" fetch --depth 1 origin "v${SUPERPOWERS_PINNED_VERSION}" >/dev/null 2>&1 && git -C "$dst" checkout -q FETCH_HEAD || true
    else
      git clone --depth 1 --branch "v${SUPERPOWERS_PINNED_VERSION}" https://github.com/obra/superpowers.git "$dst" >/dev/null 2>&1 || true
    fi
  fi
}

run() {
  if [ "$DRY_RUN" -eq 1 ]; then
    echo "[dry-run] $*"
  else
    "$@"
  fi
}

# renovate: datasource=github-releases depName=devxdh/tokrim
TOKRIM_PINNED_VERSION="1.14.1"
install_tokrim() {
  [ "$DRY_RUN" -eq 1 ] && { echo "[dry-run] install/update tokrim (tkr)"; return 0; }
  local arch target archive api_json tag cur tmp_dir base_url expected actual install_dir
  arch="$(uname -m)"
  case "$arch" in
    x86_64|amd64) target="x86_64-unknown-linux-gnu" ;;
    aarch64|arm64) target="aarch64-unknown-linux-gnu" ;;
    *) echo "[config-sync] Unsupported arch for tokrim: $arch" >&2; return 0 ;;
  esac
  archive="tkr-${target}.tar.gz"
  install_dir="${TOKRIM_INSTALL_DIR:-/usr/local/bin}"
  api_json="$(curl -fsSL --max-time 15 -H "Accept: application/vnd.github+json" "https://api.github.com/repos/devxdh/tokrim/releases?per_page=10" 2>/dev/null || true)"
  tag=""
  if [ -n "$api_json" ] && command -v jq >/dev/null 2>&1; then
    tag="$(echo "$api_json" | jq -r --arg archive "$archive" 'map(select(.draft == false and .prerelease == false)) | map(select((.assets | map(.name)) as $a | ($a | index($archive)) and ($a | index("SHA256SUMS.txt")))) | .[0].tag_name // empty' 2>/dev/null || true)"
  fi
  [ -z "$tag" ] && tag="v${TOKRIM_PINNED_VERSION}"
  cur="$(command -v tkr >/dev/null 2>&1 && tkr --version 2>/dev/null | awk '{print $2}' || true)"
  if [ "v${cur}" = "$tag" ]; then
    return 0
  fi
  tmp_dir="$(mktemp -d)"
  base_url="https://github.com/devxdh/tokrim/releases/download/${tag}"
  if curl -fsSL --max-time 60 "${base_url}/${archive}" -o "${tmp_dir}/${archive}" \
     && curl -fsSL --max-time 30 "${base_url}/SHA256SUMS.txt" -o "${tmp_dir}/SHA256SUMS.txt"; then
    expected="$(awk -v f="$archive" '$2 == f { print $1 }' "${tmp_dir}/SHA256SUMS.txt")"
    actual="$(sha256sum "${tmp_dir}/${archive}" | awk '{ print $1 }')"
    if [ -n "$expected" ] && [ "$expected" = "$actual" ]; then
      tar -xzf "${tmp_dir}/${archive}" -C "$tmp_dir"
      mkdir -p "$install_dir"
      install -m 0755 "${tmp_dir}/tkr" "${install_dir}/tkr" 2>/dev/null || { mkdir -p "${HOME}/.local/bin"; install -m 0755 "${tmp_dir}/tkr" "${HOME}/.local/bin/tkr"; }
      echo "[config-sync] Installed tokrim ${tag}"
    else
      echo "[config-sync] Warning: tokrim SHA-256 mismatch; skipping." >&2
    fi
  fi
  rm -rf "$tmp_dir"
}

if [ ! -d "$CONFIG_SRC" ]; then
  echo "[config-sync] Source directory $CONFIG_SRC not found; skipping."
  exit 0
fi

# OpenCode / Paseo role
if [ "$ROLE" = "opencode" ]; then
  OC_DIR="${OPENCODE_CONFIG_DIR:-${HOME}/.config/opencode}"
  run mkdir -p "${OC_DIR}/skills"
  for s in "${PRUNE_SKILLS[@]}"; do run rm -rf "${OC_DIR}/skills/${s}"; done
  if [ -d "${CONFIG_SRC}/skills/core" ]; then
    for s in "${CONFIG_SRC}/skills/core/"*; do
      [ -d "$s" ] || continue
      run rm -rf "${OC_DIR}/skills/$(basename "$s")"
      run cp -r "$s" "${OC_DIR}/skills/"
    done
  fi
  OC_CANONICAL="${CONFIG_SRC}/opencode.canonical.json"
  [ -f "$OC_CANONICAL" ] || OC_CANONICAL="${CONFIG_SRC}/../opencode.canonical.json"
  if [ -f "$OC_CANONICAL" ] && [ "$DRY_RUN" -eq 0 ]; then
    OC_SRC="$OC_CANONICAL" \
    OC_DST="${OC_DIR}/opencode.json" \
    python3 - <<'PY'
import json, os
from pathlib import Path
src = Path(os.environ["OC_SRC"])
dst = Path(os.environ["OC_DST"])
cfg = json.loads(src.read_text(encoding="utf-8"))
old = json.loads(dst.read_text(encoding="utf-8")) if dst.exists() else {}
old_omni_key = (((old.get("provider") or {}).get("omniroute") or {}).get("options") or {}).get("apiKey", "")
old_mcp_auth = (((old.get("mcp") or {}).get("mcphub") or {}).get("headers") or {}).get("Authorization", "")
old_agx_key = (((old.get("provider") or {}).get("agx") or {}).get("options") or {}).get("apiKey", "")
omni_key = os.environ.get("OMNIROUTE_API_KEY", "").strip() or (old_omni_key if old_omni_key and "{env:" not in old_omni_key else "{env:OMNIROUTE_API_KEY}")
agx_key = os.environ.get("AGX_GATEWAY_API_KEY", "").strip() or (old_agx_key if old_agx_key and "{env:" not in old_agx_key else "{env:AGX_GATEWAY_API_KEY}")
mcp_tok = os.environ.get("MCPHUB_TOKEN", "").strip()
mcp_auth = f"Bearer {mcp_tok}" if mcp_tok else (old_mcp_auth if old_mcp_auth and "{env:" not in old_mcp_auth else "Bearer {env:MCPHUB_TOKEN}")
cfg["provider"]["omniroute"]["options"]["apiKey"] = omni_key
cfg["provider"]["agx"]["options"]["apiKey"] = agx_key
cfg["mcp"]["mcphub"]["headers"]["Authorization"] = mcp_auth
if os.environ.get("OMNIROUTE_BASE_URL", "").strip():
    cfg["provider"]["omniroute"]["options"]["baseURL"] = os.environ["OMNIROUTE_BASE_URL"].strip()
if os.environ.get("AGX_BASE_URL", "").strip():
    cfg["provider"]["agx"]["options"]["baseURL"] = os.environ["AGX_BASE_URL"].strip()
if os.environ.get("MCPHUB_URL", "").strip():
    cfg["mcp"]["mcphub"]["url"] = os.environ["MCPHUB_URL"].strip()
if os.environ.get("OPENCODE_INTERNAL_DNS", "0") == "1":
    cfg["provider"]["omniroute"]["options"]["baseURL"] = "http://omniroute:20128/v1"
    cfg["provider"]["agx"]["options"]["baseURL"] = "http://agx:18080/v1"
    cfg["mcp"]["mcphub"]["url"] = "http://mcphub:3000/mcp/$smart"
tmp = dst.with_suffix(".json.tmp")
tmp.write_text(json.dumps(cfg, indent=2) + "\n", encoding="utf-8")
os.chmod(tmp, 0o600)
tmp.replace(dst)
PY
  fi
  install_tokrim
  if [ "$DRY_RUN" -eq 0 ] && command -v tkr >/dev/null 2>&1; then
    tkr init --opencode --hook --yes >/dev/null 2>&1 || true
  fi
  echo "[config-sync] Synced opencode role -> ${OC_DIR}"
  exit 0
fi

# Hermes role
if [ "$ROLE" = "hermes" ]; then
  HERMES_SKILLS="${HERMES_SKILLS_DIR:-./data/hermes/skills}"
  run mkdir -p "${HERMES_SKILLS}"
  for s in "${PRUNE_SKILLS[@]}"; do run rm -rf "${HERMES_SKILLS}/${s}"; done
  for grp in core hermes; do
    [ -d "${CONFIG_SRC}/skills/${grp}" ] || continue
    for s in "${CONFIG_SRC}/skills/${grp}/"*; do
      [ -d "$s" ] || continue
      run rm -rf "${HERMES_SKILLS}/$(basename "$s")"
      run cp -r "$s" "${HERMES_SKILLS}/"
    done
  done
  install_superpowers_hermes
  install_tokrim
  echo "[config-sync] Synced hermes role -> ${HERMES_SKILLS}"
  exit 0
fi

# Antigravity roles: primary | worker | ha
run mkdir -p "${GEMINI_CONFIG_DIR}/rules" "${GEMINI_CONFIG_DIR}/skills" "${GEMINI_CONFIG_DIR}/plugins"

[ -f "${CONFIG_SRC}/GEMINI.md" ] && run cp -f "${CONFIG_SRC}/GEMINI.md" "${GEMINI_DIR}/GEMINI.md"
run rm -f "${GEMINI_CONFIG_DIR}/GEMINI.md"

[ -d "${CONFIG_SRC}/rules/core" ] && run cp -rf "${CONFIG_SRC}/rules/core/." "${GEMINI_CONFIG_DIR}/rules/"
[ -d "${CONFIG_SRC}/rules/container" ] && run cp -rf "${CONFIG_SRC}/rules/container/." "${GEMINI_CONFIG_DIR}/rules/"
[ -f "${CONFIG_SRC}/AGENTS.md" ] && run cp -f "${CONFIG_SRC}/AGENTS.md" "${GEMINI_CONFIG_DIR}/rules/FLEET_AGENTS.md"

if [ "$ROLE" = "ha" ]; then
  [ -d "${CONFIG_SRC}/rules/ha" ] && run cp -rf "${CONFIG_SRC}/rules/ha/." "${GEMINI_CONFIG_DIR}/rules/"
  [ -d "${CONFIG_SRC}/skills/ha" ] && run cp -rf "${CONFIG_SRC}/skills/ha/." "${GEMINI_CONFIG_DIR}/skills/"
else
  for r in "${HA_RULES[@]}"; do run rm -f "${GEMINI_CONFIG_DIR}/rules/${r}"; done
  for s in "${HA_SKILLS[@]}"; do run rm -rf "${GEMINI_CONFIG_DIR}/skills/${s}"; done
fi

for s in "${PRUNE_SKILLS[@]}"; do run rm -rf "${GEMINI_CONFIG_DIR}/skills/${s}"; done
if [ "${INSTALL_DESIGN_SKILLS:-false}" != "true" ]; then
  for s in "${DESIGN_SKILLS[@]}"; do run rm -rf "${GEMINI_CONFIG_DIR}/skills/${s}"; done
fi
[ -d "${CONFIG_SRC}/skills/core" ] && run cp -rf "${CONFIG_SRC}/skills/core/." "${GEMINI_CONFIG_DIR}/skills/"

if [ -d "${CONFIG_SRC}/plugins/agx-relay" ]; then
  run rm -rf "${GEMINI_CONFIG_DIR}/plugins/agx-relay"
  run cp -r "${CONFIG_SRC}/plugins/agx-relay" "${GEMINI_CONFIG_DIR}/plugins/agx-relay"
  [ "$DRY_RUN" -eq 0 ] && chmod +x "${GEMINI_CONFIG_DIR}/plugins/agx-relay/scripts/pre_invocation.py" 2>/dev/null || true
fi

[ -f "${CONFIG_SRC}/settings.json" ] && run cp -f "${CONFIG_SRC}/settings.json" "${GEMINI_CONFIG_DIR}/fleet-settings.json"
[ -f "${CONFIG_SRC}/gitconfig" ] && [ -w "$(dirname "${HOME}")" ] && run cp -f "${CONFIG_SRC}/gitconfig" "${HOME}/.gitconfig"

if [ -d "${CONFIG_SRC}/free-antigravity" ]; then
  if [ -n "${FREE_ANTIGRAVITY_DIR:-}" ]; then
    FA_DIR="${FREE_ANTIGRAVITY_DIR}"
  elif [ -d /data/free-antigravity ] && [ -w /data/free-antigravity ]; then
    FA_DIR="/data/free-antigravity"
  else
    FA_DIR="${HOME}/.free-antigravity"
  fi
  run mkdir -p "$FA_DIR"
  [ "$DRY_RUN" -eq 0 ] && chmod 700 "$FA_DIR" || true
  [ -f "${CONFIG_SRC}/free-antigravity/agent-models.json" ] && run cp -f "${CONFIG_SRC}/free-antigravity/agent-models.json" "${FA_DIR}/agent-models.json"
  if [ -f "${CONFIG_SRC}/free-antigravity/models.json.example" ]; then
    if [ ! -s "${FA_DIR}/models.json" ]; then
      run cp -f "${CONFIG_SRC}/free-antigravity/models.json.example" "${FA_DIR}/models.json"
    elif [ "$DRY_RUN" -eq 0 ] && ! grep -q "agx-gemini" "${FA_DIR}/models.json" 2>/dev/null; then
      run cp -f "${CONFIG_SRC}/free-antigravity/models.json.example" "${FA_DIR}/models.json"
    fi
  fi
fi

run rm -f "${GEMINI_DIR}/mcp_config.json" "${GEMINI_DIR}/antigravity/mcp_config.json"

if [ "$DRY_RUN" -eq 0 ]; then
  MCP_CFG="${GEMINI_CONFIG_DIR}/mcp_config.json" \
  AGY_CFG="${GEMINI_CONFIG_DIR}/config.json" \
  ROLE_VAL="$ROLE" \
  SMART_URL="$MCPHUB_SMART_URL" \
  AGX_MCP_URL="$MCPHUB_AGX_URL" \
  MCPHUB_TOKEN_VAL="${MCPHUB_TOKEN:-${MCPHUB_API_KEY:-}}" \
  PRUNE_LIST="${PRUNE_MCPS[*]}" \
  python3 - <<'PY'
import json, os
from pathlib import Path

def load_json(p: Path) -> dict:
    if not p.is_file():
        return {}
    try:
        d = json.loads(p.read_text(encoding="utf-8"))
        return d if isinstance(d, dict) else {}
    except (OSError, json.JSONDecodeError):
        return {}

def write_json(p: Path, data: dict) -> None:
    p.parent.mkdir(parents=True, exist_ok=True)
    tmp = p.with_suffix(".json.tmp")
    tmp.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
    os.chmod(tmp, 0o600)
    tmp.replace(p)

mcp_path = Path(os.environ["MCP_CFG"])
data = load_json(mcp_path)
srvs = data.get("mcpServers") if isinstance(data.get("mcpServers"), dict) else {}
role = os.environ["ROLE_VAL"]
tok = os.environ.get("MCPHUB_TOKEN_VAL", "").strip()
if not tok:
    existing_hdr = (((srvs.get("mcphub") or {}).get("headers") or {}).get("Authorization") or "").strip()
    if existing_hdr.lower().startswith("bearer "):
        tok = existing_hdr[7:].strip()

for name in os.environ.get("PRUNE_LIST", "").split():
    if name == "home-assistant" and role == "ha":
        continue
    srvs.pop(name, None)

if role != "ha":
    srvs.pop("ha-mcp", None)

hdrs = {"Authorization": f"Bearer {tok}"} if tok else {}
srvs["mcphub"] = {"url": os.environ["SMART_URL"], **({"headers": hdrs} if hdrs else {})}
srvs["agx"] = {"url": os.environ["AGX_MCP_URL"], **({"headers": hdrs} if hdrs else {})}
data["mcpServers"] = srvs
write_json(mcp_path, data)

agy_cfg_path = Path(os.environ["AGY_CFG"])
agy_cfg = load_json(agy_cfg_path)
plugins = agy_cfg.get("plugins") if isinstance(agy_cfg.get("plugins"), dict) else {}
plugins["agx-relay"] = {"enabled": True}
agy_cfg["plugins"] = plugins
write_json(agy_cfg_path, agy_cfg)
PY
fi

if [ "$DRY_RUN" -eq 0 ] && [ -n "${AGX_RELAY_TOKEN:-}" ]; then
  mkdir -p "${HOME}/.config/agx"
  chmod 700 "${HOME}/.config/agx"
  RELAY_CFG="${HOME}/.config/agx/relay_client.json" \
  RELAY_URL="${AGX_RELAY_URL:-https://agx.example.com/relay}" \
  RELAY_TOK="${AGX_RELAY_TOKEN}" \
  python3 - <<'PY'
import json, os
from pathlib import Path
p = Path(os.environ["RELAY_CFG"])
p.write_text(json.dumps({"relay_url": os.environ["RELAY_URL"], "relay_token": os.environ["RELAY_TOK"]}, indent=2) + "\n", encoding="utf-8")
os.chmod(p, 0o600)
PY
fi

# Sync SSH config/keys/known_hosts from read-only host secret mount into writable ~/.ssh
sync_ssh_from_secrets() {
  [ "$DRY_RUN" -eq 0 ] || return 0
  [ "${ENABLE_SSH_CONFIG_MAP:-false}" = "true" ] || return 0
  local src="${SSH_CONFIG_SOURCE_DIR:-/run/secrets/ssh}"
  [ -d "$src" ] || return 0
  local dst="${HOME}/.ssh"
  mkdir -p "$dst"
  chmod 700 "$dst"
  if [ -f "$src/config" ]; then
    cp -f "$src/config" "$dst/config"
    chmod 600 "$dst/config"
  fi
  if [ "${SSH_MAP_KEYS:-false}" = "true" ]; then
    local f base
    for f in "$src"/id_* "$src"/*.pem "$src"/*.key; do
      [ -f "$f" ] || continue
      base="$(basename "$f")"
      cp -f "$f" "$dst/$base"
      case "$base" in
        *.pub) chmod 644 "$dst/$base" ;;
        *) chmod 600 "$dst/$base" ;;
      esac
    done
  fi
  if [ -f "$src/known_hosts" ]; then
    touch "$dst/known_hosts"
    chmod 600 "$dst/known_hosts"
    python3 - "$src/known_hosts" "$dst/known_hosts" <<'PYSSH'
import sys
from pathlib import Path
src_p, dst_p = Path(sys.argv[1]), Path(sys.argv[2])
existing = set(dst_p.read_text(encoding="utf-8", errors="replace").splitlines())
added = [line for line in src_p.read_text(encoding="utf-8", errors="replace").splitlines() if line.strip() and line not in existing]
if added:
    with dst_p.open("a", encoding="utf-8") as fh:
        fh.write("\n" + "\n".join(added) + "\n")
PYSSH
  fi
  echo "[config-sync] Synced SSH config/keys from ${src} -> ${dst}"
}
sync_ssh_from_secrets

install_superpowers_agy
install_tokrim
if [ "$DRY_RUN" -eq 0 ] && command -v tkr >/dev/null 2>&1; then
  tkr init --agy --hook --yes >/dev/null 2>&1 || true
fi

echo "[config-sync] Synced role=${ROLE} from ${CONFIG_SRC} -> ${GEMINI_CONFIG_DIR}"

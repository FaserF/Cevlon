#!/bin/bash
set -euo pipefail

rm -f /var/run/crond.pid /run/crond.pid /var/run/cron.pid /run/cron.pid
touch /var/log/apt-cron.log /var/log/host-exec.log
chmod 0666 /var/log/apt-cron.log

# 1. Seed built-in apt-package-persistence plugin into persistent .gemini config
GEMINI_HOME="${GEMINI_DIR:-${HOME}/.gemini}"
PLUGIN_SRC="/usr/local/share/antigravity/plugins/apt-package-persistence"
PLUGIN_DST="${GEMINI_HOME}/config/plugins/apt-package-persistence"
if [ -d "$PLUGIN_SRC" ]; then
    mkdir -p "${PLUGIN_DST}/rules"
    cp -f "${PLUGIN_SRC}/plugin.json" "${PLUGIN_DST}/plugin.json"
    cp -f "${PLUGIN_SRC}/rules/AGENTS.md" "${PLUGIN_DST}/rules/AGENTS.md"
    [ -f "${PLUGIN_DST}/packages.txt" ] || cp "${PLUGIN_SRC}/packages.txt" "${PLUGIN_DST}/packages.txt"
    if [ ! -f "${PLUGIN_DST}/setup.sh" ]; then
        cp "${PLUGIN_SRC}/setup.sh" "${PLUGIN_DST}/setup.sh"
        chmod +x "${PLUGIN_DST}/setup.sh"
    fi
fi

# 2. Sync unified read-only fleet config (AGENTS.md, settings, skills, rules, bot gitconfig)
if [ -x /opt/antigravity-config/sync-config.sh ]; then
    /opt/antigravity-config/sync-config.sh || echo "[entrypoint] Warning: config sync failed"
fi

# 3. Verify auth token presence (never log contents)
if [ ! -s "${GEMINI_HOME}/antigravity-cli/antigravity-oauth-token" ]; then
    echo "[entrypoint][WARN] No OAuth token at ${GEMINI_HOME}/antigravity-cli/antigravity-oauth-token. Attach with agy-attach to login or sync from your secret manager."
fi

# 4. Start cron daemon
if [ "$(id -u)" -eq 0 ]; then
    cron
else
    sudo cron || sudo service cron start || true
fi

# 5. Start agy --remote-control in persistent tmux session 'agy'
tmux has-session -t agy 2>/dev/null || tmux new-session -d -s agy "agy --remote-control"

echo "===================================================================="
echo "Antigravity Headless (${AGY_NODE:-unknown}) started in tmux session 'agy'"
echo "Container Guardrails: IN_DOCKER=${IN_DOCKER:-1} | /etc/container-guardrails"
echo "Attach via: docker exec -it antigravity-remote agy-attach"
echo "===================================================================="

exec "$@"

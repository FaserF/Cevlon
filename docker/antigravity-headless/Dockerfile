FROM debian:testing

# renovate: datasource=github-releases depName=obra/superpowers
ARG SUPERPOWERS_VERSION=7.1.0

ENV DEBIAN_FRONTEND=noninteractive \
    LANG=C.UTF-8 \
    LC_ALL=C.UTF-8 \
    TERM=xterm-256color \
    IN_DOCKER=1 \
    AGY_RUNTIME=antigravity-headless

# Minimal base tools, cron, tmux, ssh client, docker CLI, python3-minimal
RUN apt-get update && apt-get install -y --no-install-recommends \
    apt-utils \
    ca-certificates \
    curl \
    wget \
    gnupg \
    cron \
    sudo \
    procps \
    git \
    nano \
    vim-tiny \
    jq \
    tar \
    gzip \
    locales \
    tmux \
    openssh-client \
    python3-minimal \
    && rm -rf /var/lib/apt/lists/*

# Non-interactive APT defaults
RUN echo 'Dpkg::Options { "--force-confdef"; "--force-confold"; };' > /etc/apt/apt.conf.d/99noninteractive

# Install Google Antigravity CLI (agy) system-wide and optional Herdr agent multiplexer
RUN curl -fsSL https://antigravity.google/cli/install.sh | bash -s -- --dir /usr/local/bin \
    && chmod +x /usr/local/bin/agy \
    && (curl -fsSL https://herdr.dev/install.sh | sh || true)

# Pre-bake pinned obra/superpowers plugin (opt-out via AGY_ENABLE_SUPERPOWERS=false)
RUN git clone --depth 1 --branch "v${SUPERPOWERS_VERSION}" https://github.com/obra/superpowers.git /opt/superpowers \
    && rm -rf /opt/superpowers/.git

# Non-root user matching upstream yottabit42/antigravity_headless
RUN groupadd -g 1000 antigravity \
    && useradd -u 1000 -g antigravity -m -s /bin/bash antigravity \
    && echo "antigravity ALL=(ALL) NOPASSWD:ALL" > /etc/sudoers.d/antigravity \
    && chmod 0440 /etc/sudoers.d/antigravity

# Container guardrail marker for easy agent detection
RUN cat <<'EOF' > /etc/container-guardrails
RUNTIME=antigravity-headless
IN_DOCKER=1
POLICY=ALL_INSTALLS_AND_SYSTEM_CRITICAL_CHANGES_MUST_STAY_INSIDE_DOCKER
HOST_EXEC_WRAPPER=/usr/local/bin/host-exec
EOF

# Helper to attach cleanly to the persistent tmux session
RUN cat <<'EOF' > /usr/local/bin/agy-attach
#!/usr/bin/env bash
exec tmux attach -d -t agy
EOF
RUN chmod +x /usr/local/bin/agy-attach

# APT maintenance script (persistent package restoration + nightly upgrade)
RUN cat <<'EOF' > /usr/local/bin/apt-maintenance.sh
#!/usr/bin/env bash
set -u
export DEBIAN_FRONTEND=noninteractive
export HOME="${HOME:-/root}"
export PATH="${PATH:+${PATH}:}/usr/local/sbin:/usr/local/bin:/sbin:/bin:/usr/sbin:/usr/bin:${HOME}/.local/bin"

PLUGIN_DIR="${PLUGIN_DIR:-${HOME}/.gemini/config/plugins/apt-package-persistence}"
PACKAGES_FILE="${PLUGIN_DIR}/packages.txt"
SETUP_FILE="${PLUGIN_DIR}/setup.sh"
MAINT_LOCK="${MAINT_LOCK:-/var/run/apt-maintenance.lock}"
SETUP_MARKER="${SETUP_MARKER:-/var/run/antigravity-setup.done}"

log() { echo "[$(date '+%Y-%m-%d %H:%M:%S')] [apt-maintenance] $*"; }

exec 9>"$MAINT_LOCK"
flock -n 9 || { log "Already running; skipping."; exit 0; }

if [ -x "$SETUP_FILE" ] && { [ ! -f "$SETUP_MARKER" ] || [ "$SETUP_FILE" -nt "$SETUP_MARKER" ]; }; then
  if grep -v '^[[:space:]]*#' "$SETUP_FILE" | grep -v '^[[:space:]]*set ' | grep -qv '^[[:space:]]*$'; then
    "$SETUP_FILE" && touch "$SETUP_MARKER" || log "Warning: setup.sh exited $?"
  fi
fi

apt-get update || log "Warning: apt-get update failed"
apt-get dist-upgrade -y || log "Warning: apt-get dist-upgrade failed"

if [ -f "$PACKAGES_FILE" ]; then
  INSTALLED_PKGS="$(dpkg-query -W -f='${Package}\t${Status}\n' 2>/dev/null | awk -F'\t' '$2 ~ /install ok installed/ {print $1}')"
  MISSING_STR="$(grep -v '^[[:space:]]*#' "$PACKAGES_FILE" | sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//' | grep -v '^$' | grep -Fxv -f <(echo "$INSTALLED_PKGS") || true)"
  if [ -n "$MISSING_STR" ]; then
    readarray -t MISSING_PACKAGES <<< "$MISSING_STR"
    log "Restoring persistent packages: ${MISSING_PACKAGES[*]}"
    if ! apt-get install -y --no-install-recommends "${MISSING_PACKAGES[@]}"; then
      for pkg in "${MISSING_PACKAGES[@]}"; do
        apt-get install -y --no-install-recommends "$pkg" || log "Warning: failed to install $pkg"
      done
    fi
  fi
fi

apt-get autoremove -y && apt-get clean
log "Maintenance complete."
EOF
RUN chmod +x /usr/local/bin/apt-maintenance.sh

# Cron jobs: @reboot and 02:00 maintenance + config sync
RUN cat <<'EOF' > /etc/cron.d/apt-auto-upgrade
SHELL=/bin/bash
HOME=/root
PATH=/usr/local/sbin:/usr/local/bin:/sbin:/bin:/usr/sbin:/usr/bin
DEBIAN_FRONTEND=noninteractive

@reboot root /usr/local/bin/apt-maintenance.sh >> /var/log/apt-cron.log 2>&1
0 2 * * * root /usr/local/bin/apt-maintenance.sh >> /var/log/apt-cron.log 2>&1
*/30 * * * * root [ -x /opt/antigravity-config/sync-config.sh ] && /opt/antigravity-config/sync-config.sh >> /var/log/apt-cron.log 2>&1
EOF
RUN chmod 0644 /etc/cron.d/apt-auto-upgrade && touch /var/log/apt-cron.log && chmod 0666 /var/log/apt-cron.log

# Stage built-in apt-package-persistence plugin
RUN mkdir -p /usr/local/share/antigravity/plugins/apt-package-persistence/rules
RUN cat <<'EOF' > /usr/local/share/antigravity/plugins/apt-package-persistence/plugin.json
{
  "name": "apt-package-persistence",
  "displayName": "APT Package Persistence",
  "version": "2.0.0",
  "description": "Tracks installed apt packages in packages.txt and custom setup in setup.sh for automatic restoration via cron."
}
EOF
RUN cat <<'EOF' > /usr/local/share/antigravity/plugins/apt-package-persistence/packages.txt
# Persistent APT package manifest (one package per line)
EOF
RUN cat <<'EOF' > /usr/local/share/antigravity/plugins/apt-package-persistence/setup.sh
#!/usr/bin/env bash
set -euo pipefail
EOF
RUN chmod +x /usr/local/share/antigravity/plugins/apt-package-persistence/setup.sh
RUN cat <<'EOF' > /usr/local/share/antigravity/plugins/apt-package-persistence/rules/AGENTS.md
# Persistent APT Package Management Rules
Whenever installing packages via `apt` / `apt-get` inside this container, append each package name to:
`/root/.gemini/config/plugins/apt-package-persistence/packages.txt`
When uninstalling, remove the line. Add custom repos/PPAs/keys to `setup.sh`.
EOF

COPY host-exec /usr/local/bin/host-exec
COPY entrypoint.sh /usr/local/bin/entrypoint.sh
RUN chmod +x /usr/local/bin/host-exec /usr/local/bin/entrypoint.sh

ENTRYPOINT ["/usr/local/bin/entrypoint.sh"]
CMD ["tail", "-f", "/var/log/apt-cron.log"]

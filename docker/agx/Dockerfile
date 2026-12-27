FROM python:3.13-slim

ENV DEBIAN_FRONTEND=noninteractive \
    AGX_HOME=/data/agx \
    PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1

ARG AGX_REPO=https://github.com/xsser/agx.git
ARG AGX_REF=51f8b9a823f64e67af7345398c587b745d1f6dc0

RUN apt-get update && apt-get install -y --no-install-recommends \
    ca-certificates \
    chromium \
    curl \
    git \
    procps \
    && rm -rf /var/lib/apt/lists/*

RUN git clone "${AGX_REPO}" /opt/agx-src \
    && cd /opt/agx-src \
    && git checkout "${AGX_REF}" \
    && bash ./build.sh \
    && install -m 0755 bin/agx /usr/local/bin/agx \
    && rm -rf /opt/agx-src

COPY relay_status_server.py /usr/local/bin/relay_status_server.py
COPY entrypoint.sh /usr/local/bin/agx-entrypoint.sh
RUN chmod +x /usr/local/bin/relay_status_server.py /usr/local/bin/agx-entrypoint.sh \
    && mkdir -p /data/agx \
    && chmod 700 /data/agx

EXPOSE 18080 18088 18089

HEALTHCHECK --interval=30s --timeout=10s --retries=5 --start-period=20s \
  CMD curl -fsS http://127.0.0.1:18089/health || exit 1

ENTRYPOINT ["/usr/local/bin/agx-entrypoint.sh"]

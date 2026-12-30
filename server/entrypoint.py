# SPDX-License-Identifier: GPL-3.0-only
"""Single-process ASGI entrypoint for Cevlon Super-App Hub (:8198)."""

from __future__ import annotations

import logging
import os

import uvicorn

from server.bootstrap_config import (
    load_server_config_state,
    run_startup_bootstrap_import,
)
from server.common.log_utils import configure_root_logging
from server.config import (
    DEFAULT_HOST,
    DEFAULT_PORT,
    get_app_identity,
    get_feature_flags,
    get_upstream_hub_url,
)

log = logging.getLogger("hub.entrypoint")

_FEATURE_ENV_MAP: tuple[tuple[str, str], ...] = (
    ("media", "HUB_ENABLE_MEDIA"),
    ("hermes", "HUB_ENABLE_HERMES"),
    ("webhooks", "HUB_ENABLE_WEBHOOKS"),
    ("calls", "HUB_ENABLE_CALLS"),
    ("finance", "HUB_ENABLE_FINANCE"),
    ("ocr", "HUB_ENABLE_OCR"),
    ("shop", "HUB_ENABLE_SHOP"),
    ("switchcraft", "SWITCHCRAFT_ENABLED"),
    ("morphe", "MORPHE_ENABLED"),
    ("nexscore", "NEXSCORE_ENABLED"),
)


def main() -> int:
    level_name = os.environ.get("LOG_LEVEL", "INFO").upper()
    configure_root_logging(level_name)
    bootstrap_res = run_startup_bootstrap_import()
    if bootstrap_res.get("imported"):
        log.info("Startup bootstrap config applied (preset=%s)", bootstrap_res.get("preset"))
    state = load_server_config_state()
    state_features = state.get("features") or {}
    for flag_key, env_key in _FEATURE_ENV_MAP:
        if env_key not in os.environ and flag_key in state_features:
            os.environ[env_key] = "true" if state_features[flag_key] else "false"

    identity = get_app_identity()
    flags = get_feature_flags()
    upstream_hub_url = get_upstream_hub_url()
    mode = "thin-proxy" if upstream_hub_url else "full"
    host = os.environ.get("HUB_HOST", DEFAULT_HOST)
    port = int(os.environ.get("HUB_PORT", str(DEFAULT_PORT)))
    enabled_list = ",".join(k for k, v in flags.items() if v) or "none"
    log.info(
        "Starting unified %s (slug=%s, mode=%s, host=%s, port=%s, features=%s%s)",
        identity.display_name,
        identity.slug,
        mode,
        host,
        port,
        enabled_list,
        f", upstream={upstream_hub_url}" if upstream_hub_url else "",
    )
    uvicorn.run(
        "server.app:app",
        host=host,
        port=port,
        log_level=level_name.lower(),
        log_config=None,
        access_log=False,
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

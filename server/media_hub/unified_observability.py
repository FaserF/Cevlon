# SPDX-License-Identifier: GPL-3.0-only
"""Unified Cusm-grade logging and Sentinel-grade GitHub issue reporter wiring for Media Hub."""

from __future__ import annotations

import logging
import os
from typing import Any

from fastapi import FastAPI, Request
from server.common.log_utils import prune_duplicate_stream_handlers, silence_noisy_loggers

from .account_sync import AccountSyncStore

_LOGGER = logging.getLogger("media_hub.observability")


def attach_unified_observability(app: FastAPI, state: Any, get_media_user: Any) -> Any | None:
    """Attach redacting access filter, unified log router/WS stream, and GitHub issue reporter."""
    try:
        from faserf_addon_sdk import (
            AddonIssueReporter,
            IssueReporterSettings,
            LogBroadcaster,
            RedactingAccessLogFilter,
            WebSocketLogHandler,
            create_fastapi_log_middleware,
            install_global_exception_hooks,
            make_fastapi_issue_reporter_router,
            make_fastapi_log_router,
            setup_addon_logging,
        )
    except ImportError:
        _LOGGER.warning("faserf_addon_sdk unified logging extensions unavailable")
        return None

    # Scrub ApiKey/token query parameters from uvicorn access logs (/api/media/stream_redirect).
    access_logger = logging.getLogger("uvicorn.access")
    if not any(isinstance(f, RedactingAccessLogFilter) for f in access_logger.filters):
        access_logger.addFilter(RedactingAccessLogFilter())

    app_logger, log_buf, _cfg = setup_addon_logging("cevlon-media-hub", install_hooks=True)
    prune_duplicate_stream_handlers(logging.getLogger())
    silence_noisy_loggers(logging.getLogger().level)
    broadcaster = LogBroadcaster(max_queue_size=200)
    ws_handler = WebSocketLogHandler(broadcaster)
    root = logging.getLogger()
    if not any(isinstance(h, WebSocketLogHandler) for h in root.handlers):
        root.addHandler(ws_handler)
    install_global_exception_hooks(app_logger)

    opts = getattr(state, "options", {}) or {}
    preset = str(opts.get("active_preset") or os.getenv("CEVLON_ACTIVE_PRESET") or "").strip().lower()
    env_flag = os.getenv("ISSUE_REPORTER_ENABLED", "").strip().lower()
    enabled = env_flag in ("1", "true", "yes", "on") or (not env_flag and preset == "faserf_default")
    repo = str(opts.get("issue_reporter_repo") or os.getenv("ISSUE_REPORTER_REPO") or "FaserF/Cevlon").strip()
    token = str(opts.get("github_token") or os.getenv("GITHUB_TOKEN") or "").strip()
    default_target = "scrum" if preset == "faserf_default" else "github"
    target = (
        str(opts.get("issue_reporter_target") or os.getenv("ISSUE_REPORTER_TARGET") or default_target).strip().lower()
    )
    hermes_port = os.getenv("HERMES_INTERNAL_PORT") or "8091"
    scrum_url = str(opts.get("scrum_url") or os.getenv("CEVLON_SCRUM_URL") or f"http://127.0.0.1:{hermes_port}").strip()
    scrum_token = str(os.getenv("SCRUM_WEBHOOK_TOKEN") or os.getenv("HUB_SHARED_SECRET") or "").strip()

    reporter = AddonIssueReporter(
        IssueReporterSettings(
            enabled=enabled,
            repo=repo,
            token=token,
            app_name="Cevlon",
            app_version=os.getenv("APP_VERSION", "0.9.1"),
            labels=("bug", "area:backend"),
            target=target,
            scrum_url=scrum_url,
            scrum_token=scrum_token,
            scrum_ui_base_url="#/scrum",
        )
    )
    state.issue_reporter = reporter
    state.log_buffer = log_buf
    state.log_broadcaster = broadcaster

    def _resolve_user_github_token(request: Request) -> str | None:
        store = getattr(state, "account_sync", None)
        if not isinstance(store, AccountSyncStore):
            return None
        sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
        principal = state.auth.resolve_request(request, supervisor_token=sup_tok)
        if principal is None or getattr(principal, "role", "guest") == "guest":
            return None
        entry = store.get_account(principal.user_id, "github", include_secrets=True)
        if isinstance(entry, dict):
            creds = entry.get("credentials") or {}
            tok = str(creds.get("access_token") or creds.get("token") or "").strip()
            if tok:
                return tok
        return None

    def _persist_linked_github_token(request: Request, user_info: dict[str, Any], access_token: str) -> None:
        store = getattr(state, "account_sync", None)
        if not isinstance(store, AccountSyncStore):
            return
        sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
        principal = state.auth.resolve_request(request, supervisor_token=sup_tok)
        if principal is None or getattr(principal, "role", "guest") == "guest":
            return
        login = str(user_info.get("login") or "")
        store.upsert_accounts(
            principal.user_id,
            {
                "github": {
                    "enabled": True,
                    "username": login,
                    "display_name": str(user_info.get("name") or login or "GitHub"),
                    "metadata": {"auth_mode": "device_flow", "avatar_url": str(user_info.get("avatar_url") or "")},
                    "credentials": {"access_token": access_token},
                }
            },
            device_id="hub",
        )

    app.middleware("http")(create_fastapi_log_middleware(app_logger, reporter=reporter))
    app.include_router(
        make_fastapi_log_router(
            app_logger,
            log_buf,
            broadcaster=broadcaster,
            auth_dep=get_media_user,
            reporter=reporter,
        )
    )
    app.include_router(
        make_fastapi_issue_reporter_router(
            reporter,
            auth_dep=get_media_user,
            token_resolver=_resolve_user_github_token,
            on_device_linked=_persist_linked_github_token,
        )
    )
    return reporter

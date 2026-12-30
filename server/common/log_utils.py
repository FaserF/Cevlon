# SPDX-License-Identifier: GPL-3.0-only
"""Centralized server logging helpers consuming ``faserf_addon_sdk`` when available."""

from __future__ import annotations

import logging
import re
import sys

_QUERY_SECRET_RE = re.compile(
    r"([?&](?:token|api[_-]?key|apikey|auth|access[_-]?token|password|secret|key|x-emby-token)=)([^&\s'\"]+)",
    re.IGNORECASE,
)

try:
    from faserf_addon_sdk import format_exception_detail, silence_noisy_loggers
except ImportError:
    _NOISY_LOGGERS: tuple[str, ...] = ("httpx", "httpcore", "urllib3.connectionpool")

    def format_exception_detail(exc: BaseException) -> str:
        """Return ``ClassName: message`` when non-empty, else ``ClassName``."""
        msg = str(exc).strip()
        return f"{type(exc).__name__}: {msg}" if msg else type(exc).__name__

    def silence_noisy_loggers(
        level: int = logging.INFO,
        *,
        names: tuple[str, ...] = _NOISY_LOGGERS,
    ) -> None:
        """Raise noisy HTTP client loggers to WARNING unless root level is DEBUG/TRACE."""
        target = logging.WARNING if level > logging.DEBUG else logging.DEBUG
        for name in names:
            logging.getLogger(name).setLevel(target)


def prune_duplicate_stream_handlers(root: logging.Logger | None = None) -> int:
    """Remove bare ``logging.StreamHandler`` duplicates when a formatted stream handler exists."""
    target_root = root or logging.getLogger()
    removed = 0
    has_faserf = any(getattr(h, "_faserf_stream", False) for h in target_root.handlers)
    kept_bare = False
    for handler in list(target_root.handlers):
        if type(handler) is logging.StreamHandler and not getattr(handler, "_faserf_stream", False):
            if has_faserf or kept_bare:
                target_root.removeHandler(handler)
                removed += 1
            else:
                kept_bare = True
    return removed


def redact_query_secrets(value: str) -> str:
    """Scrub sensitive query parameter values (e.g. WS ``?token=``) from log text."""
    return _QUERY_SECRET_RE.sub(r"\1[REDACTED]", value)


class QuerySecretRedactingFilter(logging.Filter):
    """Filter scrubbing query secrets from uvicorn/root log records before formatting."""

    def filter(self, record: logging.LogRecord) -> bool:
        if record.args:
            try:
                formatted = record.getMessage()
            except (TypeError, ValueError):
                formatted = str(record.msg)
            cleaned = redact_query_secrets(formatted)
            if cleaned != formatted:
                record.msg = cleaned
                record.args = ()
            return True
        if isinstance(record.msg, str):
            record.msg = redact_query_secrets(record.msg)
        return True


def _attach_redaction_filter(target: logging.Logger | logging.Handler) -> None:
    if not any(isinstance(f, QuerySecretRedactingFilter) for f in target.filters):
        target.addFilter(QuerySecretRedactingFilter())


def configure_uvicorn_logging(extra_filter: logging.Filter | None = None) -> None:
    """Route uvicorn loggers through root structured formatting with secret redaction."""
    root = logging.getLogger()
    _attach_redaction_filter(root)
    if extra_filter is not None and not any(isinstance(f, type(extra_filter)) for f in root.filters):
        root.addFilter(extra_filter)
    for handler in root.handlers:
        _attach_redaction_filter(handler)
        if extra_filter is not None and not any(isinstance(f, type(extra_filter)) for f in handler.filters):
            handler.addFilter(extra_filter)
    for name in ("uvicorn", "uvicorn.error", "uvicorn.access"):
        uv_logger = logging.getLogger(name)
        uv_logger.handlers.clear()
        uv_logger.propagate = True
        _attach_redaction_filter(uv_logger)
        if extra_filter is not None and not any(isinstance(f, type(extra_filter)) for f in uv_logger.filters):
            uv_logger.addFilter(extra_filter)


def configure_root_logging(level_name: str = "INFO") -> int:
    """Configure single-handler root logging and silence noisy HTTP client INFO logs."""
    normalized = str(level_name or "INFO").strip().upper()
    if normalized == "TRACE":
        normalized = "DEBUG"
    elif normalized == "NOTICE":
        normalized = "INFO"
    elif normalized == "FATAL":
        normalized = "CRITICAL"
    level = getattr(logging, normalized, logging.INFO)
    if not isinstance(level, int):
        level = logging.INFO

    root = logging.getLogger()
    root.setLevel(level)
    prune_duplicate_stream_handlers(root)
    if not any(type(h) is logging.StreamHandler for h in root.handlers):
        stream = logging.StreamHandler(sys.stdout)
        stream.setFormatter(logging.Formatter("%(asctime)s [%(levelname)s] %(name)s: %(message)s"))
        root.addHandler(stream)
    configure_uvicorn_logging()
    silence_noisy_loggers(level)
    return level


__all__ = [
    "QuerySecretRedactingFilter",
    "configure_root_logging",
    "configure_uvicorn_logging",
    "format_exception_detail",
    "prune_duplicate_stream_handlers",
    "redact_query_secrets",
    "silence_noisy_loggers",
]

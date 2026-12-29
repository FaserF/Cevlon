# SPDX-License-Identifier: GPL-3.0-only
"""Centralized server logging helpers consuming ``faserf_addon_sdk`` when available."""

from __future__ import annotations

import logging
import sys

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
    silence_noisy_loggers(level)
    return level


__all__ = [
    "configure_root_logging",
    "format_exception_detail",
    "prune_duplicate_stream_handlers",
    "silence_noisy_loggers",
]

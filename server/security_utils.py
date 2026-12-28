# SPDX-License-Identifier: GPL-3.0-only
"""Shared security helpers for path confinement, XML parsing, URL checks, log redaction, and private file writes."""

from __future__ import annotations

import os
import re
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

try:
    from defusedxml import ElementTree as _DefusedET  # type: ignore[import-untyped]
except ImportError:  # pragma: no cover - optional runtime dependency fallback
    _DefusedET = None

_LOG_SECRET_RE = re.compile(
    r"(?i)(bearer\s+|token=|api[_-]?key=|password=|passwd=|secret=|authorization[:=]\s*)[A-Za-z0-9._~+/=-]{4,}"
)
_XML_DANGEROUS_RE = re.compile(r"<!\s*(?:DOCTYPE|ENTITY)\b", re.IGNORECASE)
_COOKIE_SAFE_RE = re.compile(r"^[A-Za-z0-9._:@~+/\-]+$")
_CRLF_RE = re.compile(r"[\r\n\t]+")


def safe_resolve_under(base: str | Path, user_path: str | Path) -> Path:
    """Resolve ``user_path`` relative to ``base`` and reject any path escaping ``base``."""
    raw = str(user_path)
    if "\x00" in raw:
        raise ValueError("Null byte in path is prohibited")
    base_resolved = Path(base).resolve()
    candidate = Path(raw)
    resolved = candidate.resolve() if candidate.is_absolute() else (base_resolved / candidate).resolve()
    if not resolved.is_relative_to(base_resolved):
        raise ValueError(f"Path escapes allowed root directory: {base_resolved.name}")
    return resolved


def safe_xml_fromstring(data: str | bytes) -> ET.Element:
    """Parse XML safely, preferring defusedxml and rejecting DOCTYPE/ENTITY declarations."""
    if _DefusedET is not None:
        return _DefusedET.fromstring(data)
    text = data.decode("utf-8", errors="replace") if isinstance(data, (bytes, bytearray)) else str(data)
    if "\x00" in text or _XML_DANGEROUS_RE.search(text):
        raise ValueError("DOCTYPE/ENTITY declarations are disallowed in XML input")
    return ET.fromstring(text)


def url_matches_host(
    url: str,
    allowed_hosts: set[str] | tuple[str, ...],
    allowed_suffixes: tuple[str, ...] = (),
    *,
    require_https: bool = False,
) -> bool:
    """Return True iff ``url`` uses an allowed scheme and its parsed hostname matches the allowlist."""
    if not url or not isinstance(url, str):
        return False
    try:
        parsed = urlparse(url.strip())
    except ValueError:
        return False
    scheme = parsed.scheme.lower()
    if require_https and scheme != "https":
        return False
    if scheme not in ("http", "https"):
        return False
    host = (parsed.hostname or "").lower().rstrip(".")
    if not host:
        return False
    if host in {h.lower().rstrip(".") for h in allowed_hosts}:
        return True
    return any(host.endswith(s.lower()) for s in allowed_suffixes)


def is_safe_redirect_url(
    url: str,
    allowed_hosts: set[str] | tuple[str, ...] = (),
    allowed_suffixes: tuple[str, ...] = (),
) -> bool:
    """Allow strictly local relative paths or http(s) URLs targeting allowlisted hosts."""
    if not url or not isinstance(url, str):
        return False
    trimmed = url.strip()
    if "\r" in trimmed or "\n" in trimmed or "\x00" in trimmed:
        return False
    if trimmed.startswith("/") and not trimmed.startswith("//") and not trimmed.startswith("/\\"):
        return True
    if not allowed_hosts and not allowed_suffixes:
        return False
    return url_matches_host(trimmed, allowed_hosts, allowed_suffixes)


def sanitize_cookie_token(value: str) -> str:
    """Validate a cookie token contains only safe header characters (rejects CR/LF/semicolons/spaces)."""
    cleaned = str(value).strip()
    if not cleaned or not _COOKIE_SAFE_RE.fullmatch(cleaned):
        raise ValueError("Invalid characters in cookie value")
    return cleaned


def redact_for_log(value: Any, max_len: int = 240) -> str:
    """Strip log-forging newlines and redact credential-like substrings before logging."""
    text = _CRLF_RE.sub(" ", str(value))
    text = _LOG_SECRET_RE.sub(r"\1[REDACTED]", text)
    return text[:max_len]


def write_private_text(path: str | Path, content: str, *, mode: int = 0o600) -> Path:
    """Write text to ``path`` with restrictive file permissions (default 0o600)."""
    target = Path(path)
    target.parent.mkdir(parents=True, exist_ok=True)
    fd = os.open(str(target), os.O_WRONLY | os.O_CREAT | os.O_TRUNC, mode)
    with os.fdopen(fd, "w", encoding="utf-8") as handle:
        handle.write(content)
    os.chmod(target, mode)
    return target

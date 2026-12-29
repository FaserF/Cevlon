# SPDX-License-Identifier: GPL-3.0-only
"""Shared security helpers for path confinement, XML parsing, URL checks, log redaction, and private file writes."""

from __future__ import annotations

import os
import re
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

try:
    from defusedxml import ElementTree as _DefusedET  # type: ignore[import-untyped]
except ImportError:  # pragma: no cover - runtime dependency listed in requirements.txt
    _DefusedET = None

_LOG_SECRET_RE = re.compile(
    r"(?i)(bearer\s+|token=|api[_-]?key=|password=|passwd=|secret=|authorization[:=]\s*)[A-Za-z0-9._~+/=-]{4,}"
)
_COOKIE_SAFE_RE = re.compile(r"^[A-Za-z0-9._:@~+/\-]+$")
_CRLF_RE = re.compile(r"[\r\n\t]+")


def safe_resolve_under(base: str | Path, user_path: str | Path) -> Path:
    """Resolve ``user_path`` relative to ``base`` and reject any path escaping ``base``."""
    raw = str(user_path)
    if "\x00" in raw:
        raise ValueError("Null byte in path is prohibited")
    base_real = os.path.realpath(str(base))
    target_input = raw if os.path.isabs(raw) else os.path.join(base_real, raw)
    target_real = os.path.normpath(os.path.realpath(target_input))
    if not (target_real == base_real or target_real.startswith(base_real + os.sep)):
        raise ValueError(f"Path escapes allowed root directory: {os.path.basename(base_real)}")
    return Path(target_real)


def safe_xml_fromstring(data: str | bytes) -> Any:
    """Parse XML safely with defusedxml (blocks DOCTYPE/ENTITY expansion attacks)."""
    if _DefusedET is None:
        raise RuntimeError("defusedxml is required for safe XML parsing")
    return _DefusedET.fromstring(data)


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


def is_trusted_proxy_ip(client_host: str | None) -> bool:
    """Return True iff ``client_host`` falls inside ``TRUSTED_PROXY_CIDRS`` (default loopback only)."""
    if not client_host:
        return False
    import ipaddress

    raw_cidrs = os.environ.get("TRUSTED_PROXY_CIDRS", "127.0.0.1/32,::1/128")
    try:
        peer = ipaddress.ip_address(client_host.strip().split("%")[0])
    except ValueError:
        return False
    for part in raw_cidrs.split(","):
        cidr = part.strip()
        if not cidr:
            continue
        try:
            if peer in ipaddress.ip_network(cidr, strict=False):
                return True
        except ValueError:
            continue
    return False


def is_internal_private_ip(client_host: str | None) -> bool:
    """Return True iff ``client_host`` is loopback or internal Docker private subnet."""
    if not client_host:
        return False
    import ipaddress

    try:
        peer = ipaddress.ip_address(client_host.strip().split("%")[0])
    except ValueError:
        return False
    if peer.is_loopback:
        return True
    if peer.version == 4:
        raw = int(peer)
        first = raw >> 24
        second = (raw >> 16) & 0xFF
        return first == 10 or (first == 172 and 16 <= second <= 31)
    return False

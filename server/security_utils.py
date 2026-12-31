# SPDX-License-Identifier: GPL-3.0-only
"""Shared security helpers for path confinement, XML, SSRF, LDAP, redirects, cookies, and logs."""

from __future__ import annotations

import ipaddress
import os
import re
import socket
from collections.abc import Iterable
from pathlib import Path
from typing import Any
from urllib.parse import urlparse, urlsplit, urlunsplit

try:
    from defusedxml import ElementTree as _DefusedET  # type: ignore[import-untyped]
except ImportError:  # pragma: no cover - runtime dependency listed in requirements.txt
    _DefusedET = None

_LOG_SECRET_RE = re.compile(
    r"(?i)(bearer\s+|token=|api[_-]?key=|password=|passwd=|secret=|authorization[:=]\s*)[A-Za-z0-9._~+/=-]{4,}"
)
_COOKIE_SAFE_RE = re.compile(r"^[A-Za-z0-9._:@~+/\-]+$")
_CRLF_RE = re.compile(r"[\r\n\t]+")
_SAFE_SEGMENT_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
_SAFE_COOKIE_RE = re.compile(r"^[A-Za-z0-9._~:/+=%-]{0,2048}$")
_CONTROL_CHARS_RE = re.compile(r"[\x00-\x1f\x7f]")
_BLOCKED_METADATA_HOSTS = frozenset(
    {
        "metadata.google.internal",
        "metadata.goog",
        "169.254.169.254",
    }
)
_BLOCKED_METADATA_IPS = frozenset(
    {
        ipaddress.ip_address("169.254.169.254"),
        ipaddress.ip_address("169.254.170.2"),
        ipaddress.ip_address("fd00:ec2::254"),
    }
)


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


def sanitize_filename_segment(raw: str, *, fallback: str = "") -> str:
    """Return a single safe filename/slug segment free of traversal and separators."""
    value = str(raw or "").strip()
    if not value or value in {".", ".."} or "/" in value or "\\" in value or "\x00" in value:
        if fallback:
            return fallback
        raise ValueError("Invalid path segment")
    if not _SAFE_SEGMENT_RE.fullmatch(value):
        if fallback:
            return fallback
        raise ValueError("Invalid path segment characters")
    return value


def resolve_safe_path(base_dir: str | Path, *parts: str) -> Path:
    """Join ``parts`` under ``base_dir`` and enforce strict directory containment."""
    base_abs = os.path.normpath(os.path.realpath(os.fspath(base_dir)))
    cleaned: list[str] = []
    for part in parts:
        seg = str(part or "")
        if not seg or "\x00" in seg or os.path.isabs(seg):
            raise ValueError("Invalid relative path component")
        norm_seg = seg.replace("\\", "/")
        if any(tok == ".." for tok in norm_seg.split("/")):
            raise ValueError("Path traversal rejected")
        cleaned.append(norm_seg)
    fullpath = os.path.normpath(os.path.realpath(os.path.join(base_abs, *cleaned)))
    if not fullpath.startswith(base_abs + os.sep) and fullpath != base_abs:
        raise ValueError("Resolved path escapes base directory")
    return Path(fullpath)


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
    for suf in allowed_suffixes:
        norm_suf = suf.lower().rstrip(".")
        if not norm_suf:
            continue
        if norm_suf.startswith("."):
            if host.endswith(norm_suf):
                return True
        elif host == norm_suf or host.endswith("." + norm_suf):
            return True
    return False


def is_safe_redirect_url(
    url: str,
    allowed_hosts: set[str] | tuple[str, ...] = (),
    allowed_suffixes: tuple[str, ...] = (),
) -> bool:
    """Allow strictly local relative paths or http(s) URLs targeting allowlisted hosts."""
    if not url or not isinstance(url, str):
        return False
    raw = url.strip()
    if not raw or _CONTROL_CHARS_RE.search(url) or "\\" in raw:
        return False
    if raw.startswith("/") and not raw.startswith("//"):
        return True
    if not allowed_hosts and not allowed_suffixes:
        return False
    return url_matches_host(raw, allowed_hosts, allowed_suffixes)


def _is_disallowed_ip(ip_obj: ipaddress.IPv4Address | ipaddress.IPv6Address, allow_private: bool) -> bool:
    if isinstance(ip_obj, ipaddress.IPv6Address) and ip_obj.ipv4_mapped is not None:
        ip_obj = ip_obj.ipv4_mapped
    if ip_obj in _BLOCKED_METADATA_IPS or ip_obj.is_unspecified or ip_obj.is_multicast:
        return True
    if allow_private:
        return False
    return not ip_obj.is_global


def _normalize_origin(scheme: str, hostname: str, port: int | None) -> str:
    default_port = 443 if scheme == "https" else 80 if scheme == "http" else None
    host_out = f"[{hostname}]" if ":" in hostname else hostname
    if port is None or port == default_port:
        return f"{scheme}://{host_out}"
    return f"{scheme}://{host_out}:{port}"


def validate_outbound_url(
    raw_url: str,
    *,
    allowed_hosts: Iterable[str] | None = None,
    allow_private: bool = False,
    allowed_schemes: tuple[str, ...] = ("http", "https"),
) -> str:
    """Validate and reconstruct an outbound URL to block SSRF targets."""
    value = str(raw_url or "").strip()
    if not value or _CONTROL_CHARS_RE.search(value):
        raise ValueError("Invalid URL")
    parsed = urlsplit(value)
    scheme = parsed.scheme.lower()
    if scheme not in allowed_schemes:
        raise ValueError(f"Unsupported URL scheme: {scheme!r}")
    if parsed.username or parsed.password:
        raise ValueError("URL credentials are not permitted")
    hostname = (parsed.hostname or "").strip().lower().rstrip(".")
    if not hostname:
        raise ValueError("Missing URL hostname")
    if hostname in _BLOCKED_METADATA_HOSTS:
        raise ValueError("Metadata host is blocked")

    if allowed_hosts is not None:
        normalized_allow = {h.strip().lower().rstrip(".") for h in allowed_hosts if h and h.strip()}
        if hostname not in normalized_allow:
            raise ValueError("Host is not in allowlist")

    try:
        ip_literal: ipaddress.IPv4Address | ipaddress.IPv6Address | None = ipaddress.ip_address(hostname)
    except ValueError:
        ip_literal = None
    if ip_literal is not None:
        if _is_disallowed_ip(ip_literal, allow_private=allow_private):
            raise ValueError("Target IP address is blocked")
    else:
        try:
            infos = socket.getaddrinfo(
                hostname, parsed.port or (443 if scheme == "https" else 80), type=socket.SOCK_STREAM
            )
        except socket.gaierror as dns_exc:
            raise ValueError("Host resolution failed") from dns_exc
        for info in infos:
            addr_text = str(info[4][0]).split("%", 1)[0]
            ip_obj = ipaddress.ip_address(addr_text)
            if _is_disallowed_ip(ip_obj, allow_private=allow_private):
                raise ValueError("Resolved IP address is blocked")

    host_out = f"[{hostname}]" if ":" in hostname else hostname
    netloc = f"{host_out}:{parsed.port}" if parsed.port else host_out
    return urlunsplit((scheme, netloc, parsed.path or "/", parsed.query, ""))


def validate_safe_redirect(
    target: str,
    *,
    allowed_origins: Iterable[str] | None = None,
    fallback: str = "/",
) -> str:
    """Allow only safe relative paths or explicitly allowlisted origins."""
    raw = str(target or "").strip()
    if not raw or _CONTROL_CHARS_RE.search(raw) or "\\" in raw:
        return fallback
    parsed = urlsplit(raw)
    if not parsed.scheme and not parsed.netloc:
        path = parsed.path or "/"
        if path.startswith("//") or not path.startswith("/"):
            return fallback
        return urlunsplit(("", "", path, parsed.query, parsed.fragment))

    if allowed_origins:
        scheme = parsed.scheme.lower()
        hostname = (parsed.hostname or "").lower().rstrip(".")
        if scheme in {"http", "https"} and hostname:
            origin = _normalize_origin(scheme, hostname, parsed.port)
            allowed: set[str] = set()
            for entry in allowed_origins:
                e = str(entry or "").strip().rstrip("/")
                if not e:
                    continue
                ep = urlsplit(e)
                eh = (ep.hostname or "").lower().rstrip(".")
                if ep.scheme.lower() in {"http", "https"} and eh:
                    allowed.add(_normalize_origin(ep.scheme.lower(), eh, ep.port))
            if origin in allowed:
                host_out = f"[{hostname}]" if ":" in hostname else hostname
                netloc = f"{host_out}:{parsed.port}" if parsed.port else host_out
                return urlunsplit((scheme, netloc, parsed.path or "/", parsed.query, parsed.fragment))
    return fallback


def escape_ldap_filter(value: str) -> str:
    """Escape a string per RFC 4515 for safe inclusion in LDAP search filters."""
    out: list[str] = []
    for ch in str(value or ""):
        if ch == "\\":
            out.append(r"\5c")
        elif ch == "*":
            out.append(r"\2a")
        elif ch == "(":
            out.append(r"\28")
        elif ch == ")":
            out.append(r"\29")
        elif ch == "\x00":
            out.append(r"\00")
        else:
            out.append(ch)
    return "".join(out)


def escape_ldap_rdn(value: str) -> str:
    """Escape a string per RFC 4514 for safe inclusion in LDAP distinguished names."""
    specials = {",", "+", '"', "\\", "<", ">", ";", "="}
    s = str(value or "")
    out: list[str] = []
    for idx, ch in enumerate(s):
        if ch == "\x00":
            out.append(r"\00")
        elif ch in specials or (idx == 0 and ch in {" ", "#"}) or (idx == len(s) - 1 and ch == " "):
            out.append("\\" + ch)
        else:
            out.append(ch)
    return "".join(out)


def sanitize_cookie_token(value: str) -> str:
    """Validate a cookie token contains only safe header characters (rejects CR/LF/semicolons/spaces)."""
    raw = str(value)
    if not raw or not _COOKIE_SAFE_RE.fullmatch(raw):
        raise ValueError("Invalid characters in cookie value")
    return raw


def sanitize_cookie_value(value: str) -> str:
    """Validate a cookie value, rejecting CRLF, semicolons, and control characters."""
    raw = str(value or "")
    if _CONTROL_CHARS_RE.search(raw) or ";" in raw or not _SAFE_COOKIE_RE.fullmatch(raw):
        raise ValueError("Invalid cookie value")
    return raw


def redact_for_log(value: Any, max_len: int = 240) -> str:
    """Strip log-forging newlines and redact credential-like substrings before logging."""
    text = _CRLF_RE.sub(" ", str(value))
    text = _LOG_SECRET_RE.sub(r"\1[REDACTED]", text)
    return text[:max_len]


def write_private_text(path: str | Path, content: str, *, mode: int = 0o600) -> Path:
    """Write text to ``path`` with restrictive file permissions (default 0o600), refusing symlinks."""
    target = Path(path)
    target.parent.mkdir(parents=True, exist_ok=True)
    flags = os.O_WRONLY | os.O_CREAT | os.O_TRUNC | getattr(os, "O_NOFOLLOW", 0)
    fd = os.open(str(target), flags, mode)
    with os.fdopen(fd, "w", encoding="utf-8") as handle:
        handle.write(content)
        if hasattr(os, "fchmod"):
            os.fchmod(handle.fileno(), mode)
    return target


def is_trusted_proxy_ip(client_host: str | None) -> bool:
    """Return True iff ``client_host`` falls inside ``TRUSTED_PROXY_CIDRS`` (default loopback only)."""
    if not client_host:
        return False
    raw_cidrs = os.environ.get("TRUSTED_PROXY_CIDRS", "127.0.0.1/32,::1/128")
    try:
        peer = ipaddress.ip_address(client_host.strip().split("%")[0])
        if isinstance(peer, ipaddress.IPv6Address) and peer.ipv4_mapped is not None:
            peer = peer.ipv4_mapped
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
    try:
        peer = ipaddress.ip_address(client_host.strip().split("%")[0])
        if isinstance(peer, ipaddress.IPv6Address) and peer.ipv4_mapped is not None:
            peer = peer.ipv4_mapped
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


__all__ = [
    "escape_ldap_filter",
    "escape_ldap_rdn",
    "is_internal_private_ip",
    "is_safe_redirect_url",
    "is_trusted_proxy_ip",
    "redact_for_log",
    "resolve_safe_path",
    "safe_resolve_under",
    "safe_xml_fromstring",
    "sanitize_cookie_token",
    "sanitize_cookie_value",
    "sanitize_filename_segment",
    "url_matches_host",
    "validate_outbound_url",
    "validate_safe_redirect",
    "write_private_text",
]

# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for shared server.security_utils helpers."""

from __future__ import annotations

import os
from pathlib import Path

import pytest

from server.security_utils import (
    is_safe_redirect_url,
    redact_for_log,
    safe_resolve_under,
    safe_xml_fromstring,
    sanitize_cookie_token,
    url_matches_host,
    write_private_text,
)


def test_safe_resolve_under_allows_child_and_blocks_escape(tmp_path: Path) -> None:
    child = safe_resolve_under(tmp_path, "sub/file.json")
    assert child == (tmp_path / "sub" / "file.json").resolve()
    with pytest.raises(ValueError):
        safe_resolve_under(tmp_path, "../../etc/passwd")
    with pytest.raises(ValueError):
        safe_resolve_under(tmp_path, "bad\x00name.json")


def test_safe_xml_fromstring_blocks_doctype_and_entity() -> None:
    elem = safe_xml_fromstring("<root><ok>1</ok></root>")
    assert elem.findtext("ok") == "1"
    with pytest.raises(ValueError):
        safe_xml_fromstring('<!DOCTYPE foo [<!ENTITY xxe "boom">]><foo>&xxe;</foo>')


def test_url_matches_host_and_redirect_validation() -> None:
    assert url_matches_host("https://p.scdn.co/mp3/abc", ("p.scdn.co",), require_https=True)
    assert not url_matches_host("https://evil.example/?u=https://p.scdn.co", ("p.scdn.co",), require_https=True)
    assert not url_matches_host("http://p.scdn.co/mp3/abc", ("p.scdn.co",), require_https=True)
    assert is_safe_redirect_url("/Videos/123/stream.mkv")
    assert not is_safe_redirect_url("//evil.example/steal")
    assert not is_safe_redirect_url("/\\evil.example/steal")
    assert is_safe_redirect_url("https://sub.hub.example.com/ok", ("hub.example.com",), (".hub.example.com",))
    assert not is_safe_redirect_url("https://evilhub.example.com/no", ("hub.example.com",), (".hub.example.com",))


def test_sanitize_cookie_token_and_redact_for_log() -> None:
    assert sanitize_cookie_token("local_abc-123.xyz") == "local_abc-123.xyz"
    with pytest.raises(ValueError):
        sanitize_cookie_token("abc; Set-Cookie=evil\r\n")
    redacted = redact_for_log("line1\nBearer supersecret123 token=abcdef99")
    assert "\n" not in redacted
    assert "supersecret123" not in redacted
    assert "abcdef99" not in redacted


def test_write_private_text_sets_0600_mode(tmp_path: Path) -> None:
    target = tmp_path / "nested" / "creds.env"
    write_private_text(target, 'KEY="val"\n')
    assert target.read_text(encoding="utf-8") == 'KEY="val"\n'
    mode = os.stat(target).st_mode & 0o777
    assert mode == 0o600

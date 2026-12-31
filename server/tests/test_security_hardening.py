# SPDX-License-Identifier: GPL-3.0-only
"""Security hardening regression tests covering path, SSRF, LDAP, redirect, cookie, and ReDoS guards."""

from __future__ import annotations

import time
from pathlib import Path

import pytest
from server.media_hub import title_matcher
from server.security_utils import (
    escape_ldap_filter,
    escape_ldap_rdn,
    resolve_safe_path,
    sanitize_cookie_token,
    sanitize_cookie_value,
    sanitize_filename_segment,
    validate_outbound_url,
    validate_safe_redirect,
)


def test_path_traversal_and_symlink_escape_blocked(tmp_path: Path) -> None:
    root = tmp_path / "root"
    outside = tmp_path / "outside"
    root.mkdir()
    outside.mkdir()
    secret = outside / "secret.txt"
    secret.write_text("nope", encoding="utf-8")

    with pytest.raises(ValueError):
        sanitize_filename_segment("../secret")
    with pytest.raises(ValueError):
        sanitize_filename_segment("a/b")
    with pytest.raises(ValueError):
        sanitize_filename_segment("a\x00b")
    assert sanitize_filename_segment("backup_01.tar") == "backup_01.tar"

    with pytest.raises(ValueError):
        resolve_safe_path(root, "..", "outside", "secret.txt")
    with pytest.raises(ValueError):
        resolve_safe_path(root, "/etc/passwd")

    link = root / "escape"
    link.symlink_to(secret)
    with pytest.raises(ValueError):
        resolve_safe_path(root, "escape")

    ok = resolve_safe_path(root, "nested", "item.json")
    assert ok == (root.resolve() / "nested" / "item.json")


@pytest.mark.parametrize(
    "bad_url",
    [
        "file:///etc/passwd",
        "gopher://127.0.0.1:6379/",
        "http://127.0.0.1:8123/api/",
        "http://169.254.169.254/latest/meta-data/",
        "http://metadata.google.internal/computeMetadata/v1/",
        "http://[::ffff:127.0.0.1]/admin",
        "http://[::ffff:169.254.169.254]/latest/meta-data/",
        "http://" + "100" + ".64.0.1/internal",
        "http://" + "10" + ".0.0.5/internal",
        "https://user:pass@example.com/resource",
        "https://example.com/\r\ninjected",
    ],
)
def test_validate_outbound_url_blocks_ssrf_targets(bad_url: str) -> None:
    with pytest.raises(ValueError):
        validate_outbound_url(bad_url, allow_private=False)


def test_validate_outbound_url_blocks_metadata_even_when_allow_private() -> None:
    for meta in ("http://169.254.169.254/latest/meta-data/", "http://[::ffff:169.254.169.254]/"):
        with pytest.raises(ValueError):
            validate_outbound_url(meta, allow_private=True)


def test_validate_outbound_url_allowlist_and_private_policy() -> None:
    assert (
        validate_outbound_url("http://127.0.0.1:8080/ok", allowed_hosts=["127.0.0.1"], allow_private=True)
        == "http://127.0.0.1:8080/ok"
    )
    with pytest.raises(ValueError):
        validate_outbound_url("http://127.0.0.1:8080/no", allowed_hosts=["other.local"], allow_private=True)


def test_ldap_filter_and_rdn_escaping() -> None:
    payload = r"*)(uid=*))(|(uid=*\test" + "\x00"
    escaped = escape_ldap_filter(payload)
    assert "(" not in escaped and ")" not in escaped and "*" not in escaped and "\x00" not in escaped
    assert r"\5c" in escaped and r"\2a" in escaped and r"\28" in escaped and r"\29" in escaped and r"\00" in escaped

    rdn = escape_ldap_rdn(" #admin,dc=evil+x ")
    assert rdn.startswith(r"\ ") and rdn.endswith(r"\ ")
    assert r"\," in rdn and r"\=" in rdn and r"\+" in rdn
    assert escape_ldap_rdn("#admin").startswith(r"\#")


def test_validate_safe_redirect_blocks_open_redirects_and_normalizes_ports() -> None:
    assert validate_safe_redirect("https://evil.example/phish") == "/"
    assert validate_safe_redirect("//evil.example/phish") == "/"
    assert validate_safe_redirect(r"/\evil.example/phish") == "/"
    assert validate_safe_redirect("/dashboard?tab=1#top") == "/dashboard?tab=1#top"
    assert (
        validate_safe_redirect(
            "https://app.example.com:443/cb?code=1",
            allowed_origins=["https://app.example.com"],
        )
        == "https://app.example.com:443/cb?code=1"
    )
    assert (
        validate_safe_redirect(
            "http://app.example.com:80/cb",
            allowed_origins=["http://app.example.com"],
        )
        == "http://app.example.com:80/cb"
    )


def test_cookie_sanitizers_reject_crlf_and_semicolon() -> None:
    assert sanitize_cookie_value("abc_123-XYZ.sig=") == "abc_123-XYZ.sig="
    assert sanitize_cookie_token("local_abc-123.xyz") == "local_abc-123.xyz"
    for bad in ("a; Path=/", "a\r\nSet-Cookie: evil=1", "a\x00b", "abc\r\n", "\nabc"):
        with pytest.raises(ValueError):
            sanitize_cookie_value(bad)
        with pytest.raises(ValueError):
            sanitize_cookie_token(bad)


def test_redirect_url_host_suffix_symlink_and_ipv4_mapped_helpers(tmp_path: Path) -> None:
    from server.security_utils import (
        is_internal_private_ip,
        is_safe_redirect_url,
        is_trusted_proxy_ip,
        url_matches_host,
        write_private_text,
    )

    assert not is_safe_redirect_url("/\t/evil.example")
    assert not is_safe_redirect_url(r"/\evil.example")
    assert is_safe_redirect_url("/ok/path")
    assert not url_matches_host("https://evilexample.com/x", (), ("example.com",))
    assert url_matches_host("https://sub.example.com/x", (), ("example.com",))
    assert is_trusted_proxy_ip("::ffff:127.0.0.1")
    assert is_internal_private_ip("::ffff:127.0.0.1")

    victim = tmp_path / "victim.txt"
    victim.write_text("keep", encoding="utf-8")
    link = tmp_path / "link.txt"
    link.symlink_to(victim)
    with pytest.raises(OSError):
        write_private_text(link, "overwrite")
    assert victim.read_text(encoding="utf-8") == "keep"


def test_title_matcher_linear_time_and_nested_tags() -> None:
    assert title_matcher.normalize("Song - Radio Edit ") == "song"
    assert title_matcher.normalize("Song (feat. Artist [Official Video])") == "song"
    adversarial = "(feat " + " " * 20000
    t0 = time.perf_counter()
    title_matcher.normalize(adversarial)
    elapsed_ms = (time.perf_counter() - t0) * 1000.0
    assert elapsed_ms < 200.0, f"title_matcher took {elapsed_ms:.1f}ms on adversarial input"

# SPDX-License-Identifier: GPL-3.0-only
"""Pure-HTTP provider session verification and OAuth helpers (CDP-free)."""

from __future__ import annotations

import json
import logging
import os
import re
from pathlib import Path
from typing import Any

import httpx

_LOGGER = logging.getLogger("media_hub.provider_auth_verifier")

_BROWSER_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Safari/537.36"
)
_SPOTIFY_TOKEN_URL = "https://open.spotify.com/get_access_token?reason=transport&productType=web_player"
_SPOTIFY_ME_URL = "https://api.spotify.com/v1/me"
_GOOGLE_USERINFO_URL = "https://www.googleapis.com/oauth2/v2/userinfo"
_GOOGLE_DEVICE_CODE_URL = "https://oauth2.googleapis.com/device/code"
_GOOGLE_TOKEN_URL = "https://oauth2.googleapis.com/token"
_GITHUB_ME_URL = "https://api.github.com/user"
_YT_AUTH_COOKIE_KEYS = ("SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID", "LOGIN_INFO")
_COOKIE_KV_RE = re.compile(r"(?:^|;\s*)([A-Za-z0-9_.-]+)=([^;]+)")
YOUTUBE_DEVICE_SCOPES = (
    "https://www.googleapis.com/auth/youtube.readonly "
    "https://www.googleapis.com/auth/userinfo.profile "
    "https://www.googleapis.com/auth/userinfo.email"
)


def extract_cookie_pair(raw: str, keys: tuple[str, ...]) -> dict[str, str]:
    """Parse matching cookie key/value pairs from either a Cookie header or a raw value."""
    text = raw.strip()
    if not text:
        return {}
    if text.lower().startswith("cookie:"):
        text = text.split(":", 1)[1].strip()
    found: dict[str, str] = {}
    if "=" in text:
        for m in _COOKIE_KV_RE.finditer(text):
            k, v = m.group(1).strip(), m.group(2).strip()
            if k in keys and v:
                found[k] = v
        return found
    if len(keys) == 1:
        found[keys[0]] = text
    return found


def _cookie_header_for_keys(raw: str, keys: tuple[str, ...]) -> str:
    text = raw.strip()
    if text.lower().startswith("cookie:"):
        text = text.split(":", 1)[1].strip()
    if "=" in text:
        return text
    if keys:
        return f"{keys[0]}={text}"
    return text


async def verify_spotify_session(
    raw_cookie: str,
    *,
    allow_unverified_fallback: bool = True,
    client: httpx.AsyncClient | None = None,
) -> dict[str, Any]:
    """Verify a Spotify `sp_dc` cookie via pure HTTP (never requires Chromium CDP)."""
    pairs = extract_cookie_pair(raw_cookie, ("sp_dc",))
    sp_dc = pairs.get("sp_dc", "").strip()
    if not sp_dc or len(sp_dc) < 16:
        raise ValueError("Invalid Spotify session cookie: paste your sp_dc value (minimum 16 characters).")

    owns_client = client is None
    http = client or httpx.AsyncClient(timeout=8.0, follow_redirects=True)
    headers = {"User-Agent": _BROWSER_UA, "Cookie": f"sp_dc={sp_dc}", "Accept": "application/json", "Accept-Language": "en-US,en;q=0.9", "app-platform": "WebPlayer", "Referer": "https://open.spotify.com/"}
    try:
        tok_resp = await http.get(_SPOTIFY_TOKEN_URL, headers=headers)
        if tok_resp.status_code in (401, 403):
            raise ValueError("Spotify rejected this sp_dc session cookie (invalid or expired).")
        if tok_resp.status_code == 200:
            tok_data = tok_resp.json() if tok_resp.content else {}
            access_token = str(tok_data.get("accessToken") or "").strip()
            is_anon = bool(tok_data.get("isAnonymous", False))
            if is_anon or not access_token:
                if is_anon:
                    raise ValueError("Spotify returned an anonymous session. Make sure sp_dc is copied while logged in.")
            else:
                me_resp = await http.get(
                    _SPOTIFY_ME_URL,
                    headers={"Authorization": f"Bearer {access_token}", "Accept": "application/json"},
                )
                if me_resp.status_code in (401, 403):
                    raise ValueError("Spotify rejected this sp_dc session cookie (invalid or expired).")
                if me_resp.status_code == 200:
                    me = me_resp.json()
                    images = me.get("images") or []
                    avatar = str(images[0].get("url") or "") if images and isinstance(images[0], dict) else ""
                    uid = str(me.get("id") or "")
                    display = str(me.get("display_name") or uid or "Spotify Account")
                    raw_prod = str(me.get("product") or "free").strip().lower()
                    is_prem = raw_prod == "premium"
                    return {
                        "ok": True,
                        "verified": True,
                        "sp_dc": sp_dc,
                        "account_id": uid,
                        "username": uid,
                        "display_name": display,
                        "avatar_url": avatar,
                        "product": raw_prod,
                        "account_tier": "premium" if is_prem else "free",
                        "is_premium": is_prem,
                    }
        warning = f"Spotify web-player verification returned HTTP {tok_resp.status_code}; saved session unverified."
    except ValueError:
        raise
    except (httpx.HTTPError, json.JSONDecodeError, TypeError) as exc:
        _LOGGER.debug("Spotify sp_dc verification fallback: %s", exc)
        warning = "Could not reach Spotify to verify session right now; saved sp_dc unverified."
    finally:
        if owns_client:
            await http.aclose()

    if not allow_unverified_fallback:
        raise ValueError(warning)
    return {
        "ok": True,
        "verified": False,
        "sp_dc": sp_dc,
        "account_id": "",
        "username": "",
        "display_name": "Spotify Account",
        "avatar_url": "",
        "warning": warning,
    }


async def verify_youtube_session(
    raw_cookie: str = "",
    token_json: str = "",
    *,
    target: str = "youtube_music",
    client: httpx.AsyncClient | None = None,
) -> dict[str, Any]:
    """Verify a YouTube / YouTube Music cookie header or OAuth JSON via pure HTTP."""
    clean_tok = token_json.strip()
    clean_cookie = raw_cookie.strip()
    if clean_tok.startswith("{"):
        try:
            parsed = json.loads(clean_tok)
        except ValueError as exc:
            raise ValueError("Invalid JSON payload for YouTube OAuth token.") from exc
        if not isinstance(parsed, dict):
            raise ValueError("YouTube OAuth JSON must be a JSON object.")
        access_tok = str(parsed.get("access_token") or "").strip()
        refresh_tok = str(parsed.get("refresh_token") or "").strip()
        embedded_cookie = str(parsed.get("cookie") or "").strip()
        if embedded_cookie and not clean_cookie:
            clean_cookie = embedded_cookie
        if not access_tok and not refresh_tok and not clean_cookie:
            raise ValueError("OAuth JSON must include access_token, refresh_token, or cookie.")
        if access_tok:
            return await _verify_google_access_token(
                access_tok,
                refresh_token=refresh_tok,
                oauth_json=clean_tok,
                cookie=clean_cookie,
                client=client,
            )
        if refresh_tok:
            return {
                "ok": True,
                "verified": False,
                "auth_mode": "oauth",
                "oauth_json": clean_tok,
                "refresh_token": refresh_tok,
                "display_name": str(parsed.get("account_name") or parsed.get("display_name") or "YouTube Account"),
                "username": str(parsed.get("account_email") or parsed.get("email") or ""),
                "avatar_url": str(parsed.get("avatar_url") or ""),
                "warning": "Saved refresh token; will refresh on next playback/sync.",
            }

    if not clean_cookie:
        clean_cookie = clean_tok
    if not clean_cookie:
        raise ValueError("Paste your YouTube / YouTube Music Cookie header or OAuth JSON.")

    pairs = extract_cookie_pair(clean_cookie, _YT_AUTH_COOKIE_KEYS)
    if not pairs:
        raise ValueError(
            "YouTube cookie is missing required auth keys (SAPISID, __Secure-3PAPISID, or LOGIN_INFO)."
        )
    cookie_hdr = _cookie_header_for_keys(clean_cookie, _YT_AUTH_COOKIE_KEYS)
    check_url = "https://music.youtube.com/" if target == "youtube_music" else "https://www.youtube.com/"

    owns_client = client is None
    http = client or httpx.AsyncClient(timeout=8.0, follow_redirects=True)
    verified = False
    warning = ""
    try:
        resp = await http.get(check_url, headers={"User-Agent": _BROWSER_UA, "Cookie": cookie_hdr})
        if resp.status_code >= 400:
            warning = f"YouTube check returned HTTP {resp.status_code}; saved cookie unverified."
        else:
            body = resp.text
            if '"LOGGED_IN":true' in body or '"isSignedIn":true' in body:
                verified = True
            elif '"LOGGED_IN":false' in body and "SAPISID" not in pairs and "__Secure-3PAPISID" not in pairs:
                raise ValueError("YouTube cookie is expired or signed out. Copy a fresh Cookie header.")
            else:
                warning = "Auth cookie keys found; saved session (sign-in marker not confirmed)."
    except ValueError:
        raise
    except httpx.HTTPError as exc:
        _LOGGER.debug("YouTube cookie verification request failed: %s", exc)
        warning = "Could not reach YouTube right now; saved cookie unverified."
    finally:
        if owns_client:
            await http.aclose()

    return {
        "ok": True,
        "verified": verified,
        "auth_mode": "cookie",
        "cookie": cookie_hdr,
        "display_name": "YouTube Music Account" if target == "youtube_music" else "YouTube Account",
        "username": "",
        "avatar_url": "",
        "warning": warning,
    }


async def _verify_google_access_token(
    access_token: str,
    *,
    refresh_token: str = "",
    oauth_json: str = "",
    cookie: str = "",
    client: httpx.AsyncClient | None = None,
) -> dict[str, Any]:
    owns_client = client is None
    http = client or httpx.AsyncClient(timeout=8.0)
    try:
        resp = await http.get(_GOOGLE_USERINFO_URL, headers={"Authorization": f"Bearer {access_token}"})
        if resp.status_code in (401, 403):
            if not refresh_token:
                raise ValueError("Google OAuth access token is invalid or expired.")
            return {
                "ok": True,
                "verified": False,
                "auth_mode": "oauth",
                "access_token": access_token,
                "refresh_token": refresh_token,
                "oauth_json": oauth_json,
                "cookie": cookie,
                "display_name": "YouTube Account",
                "username": "",
                "avatar_url": "",
                "warning": "Access token expired; saved refresh_token for renewal.",
            }
        if resp.status_code == 200:
            info = resp.json()
            return {
                "ok": True,
                "verified": True,
                "auth_mode": "oauth",
                "access_token": access_token,
                "refresh_token": refresh_token,
                "oauth_json": oauth_json,
                "cookie": cookie,
                "account_id": str(info.get("id") or ""),
                "username": str(info.get("email") or ""),
                "display_name": str(info.get("name") or info.get("email") or "YouTube Account"),
                "avatar_url": str(info.get("picture") or ""),
            }
        return {
            "ok": True,
            "verified": False,
            "auth_mode": "oauth",
            "access_token": access_token,
            "refresh_token": refresh_token,
            "oauth_json": oauth_json,
            "cookie": cookie,
            "display_name": "YouTube Account",
            "username": "",
            "avatar_url": "",
            "warning": f"Google userinfo returned HTTP {resp.status_code}; saved token unverified.",
        }
    except ValueError:
        raise
    except httpx.HTTPError as exc:
        _LOGGER.debug("Google userinfo verification failed: %s", exc)
        return {
            "ok": True,
            "verified": False,
            "auth_mode": "oauth",
            "access_token": access_token,
            "refresh_token": refresh_token,
            "oauth_json": oauth_json,
            "cookie": cookie,
            "display_name": "YouTube Account",
            "username": "",
            "avatar_url": "",
            "warning": "Could not reach Google userinfo; saved token unverified.",
        }
    finally:
        if owns_client:
            await http.aclose()


async def verify_github_token(
    token: str,
    *,
    client: httpx.AsyncClient | None = None,
) -> dict[str, Any]:
    """Verify a GitHub Personal Access Token via GET https://api.github.com/user."""
    clean = token.strip()
    if not clean or len(clean) < 10:
        raise ValueError("GitHub token is empty or too short.")
    owns_client = client is None
    http = client or httpx.AsyncClient(timeout=8.0)
    try:
        resp = await http.get(
            _GITHUB_ME_URL,
            headers={
                "Authorization": f"Bearer {clean}",
                "Accept": "application/vnd.github+json",
                "User-Agent": "Cevlon-Hub/1.0",
            },
        )
        if resp.status_code in (401, 403):
            raise ValueError("GitHub rejected this token (invalid, expired, or insufficient scope).")
        if resp.status_code != 200:
            raise ValueError(f"GitHub API returned HTTP {resp.status_code}.")
        me = resp.json()
        login = str(me.get("login") or "").strip()
        if not login:
            raise ValueError("GitHub response did not include a user login.")
        return {
            "ok": True,
            "verified": True,
            "access_token": clean,
            "account_id": str(me.get("id") or login),
            "username": login,
            "display_name": str(me.get("name") or login),
            "avatar_url": str(me.get("avatar_url") or ""),
        }
    finally:
        if owns_client:
            await http.aclose()


async def start_google_device_flow(
    client_id: str,
    scopes: str = YOUTUBE_DEVICE_SCOPES,
    *,
    client: httpx.AsyncClient | None = None,
) -> dict[str, Any]:
    """Initiate a real Google OAuth 2.0 Device Code flow."""
    cid = client_id.strip()
    if not cid:
        raise ValueError("Google OAuth Client ID is not configured.")
    owns_client = client is None
    http = client or httpx.AsyncClient(timeout=10.0)
    try:
        resp = await http.post(_GOOGLE_DEVICE_CODE_URL, data={"client_id": cid, "scope": scopes})
        if resp.status_code >= 400:
            detail = (resp.text or "")[:200]
            raise ValueError(f"Google Device Flow rejected request (HTTP {resp.status_code}): {detail}")
        data = resp.json()
        return {
            "ok": True,
            "device_code": str(data.get("device_code") or ""),
            "user_code": str(data.get("user_code") or ""),
            "verification_url": str(data.get("verification_url") or data.get("verification_uri") or "https://www.google.com/device"),
            "expires_in": int(data.get("expires_in") or 1800),
            "interval": int(data.get("interval") or 5),
        }
    finally:
        if owns_client:
            await http.aclose()


async def poll_google_device_flow(
    client_id: str,
    client_secret: str,
    device_code: str,
    *,
    client: httpx.AsyncClient | None = None,
) -> dict[str, Any]:
    """Poll Google's OAuth 2.0 token endpoint for a pending Device Code."""
    cid = client_id.strip()
    dcode = device_code.strip()
    if not cid or not dcode:
        raise ValueError("client_id and device_code are required.")
    form: dict[str, str] = {
        "client_id": cid,
        "device_code": dcode,
        "grant_type": "urn:ietf:params:oauth:grant-type:device_code",
    }
    if client_secret.strip():
        form["client_secret"] = client_secret.strip()

    owns_client = client is None
    http = client or httpx.AsyncClient(timeout=10.0)
    try:
        resp = await http.post(_GOOGLE_TOKEN_URL, data=form)
        data = resp.json() if resp.content else {}
        if resp.status_code >= 400:
            err = str(data.get("error") or "unknown_error")
            if err in ("authorization_pending", "slow_down", "expired_token", "access_denied"):
                return {"ok": False, "status": err, "error": str(data.get("error_description") or err)}
            return {"ok": False, "status": "error", "error": str(data.get("error_description") or err)}
        access_tok = str(data.get("access_token") or "")
        refresh_tok = str(data.get("refresh_token") or "")
        user_info: dict[str, Any] = {}
        if access_tok:
            try:
                user_info = await _verify_google_access_token(access_tok, refresh_token=refresh_tok, client=http)
            except ValueError:
                user_info = {}
        return {
            "ok": True,
            "status": "authorized",
            "access_token": access_tok,
            "refresh_token": refresh_tok,
            "expires_in": int(data.get("expires_in") or 3600),
            "account_id": str(user_info.get("account_id") or ""),
            "username": str(user_info.get("username") or ""),
            "display_name": str(user_info.get("display_name") or "YouTube Account"),
            "avatar_url": str(user_info.get("avatar_url") or ""),
        }
    finally:
        if owns_client:
            await http.aclose()


class ProviderOAuthConfigStore:
    """Optional env-first + persisted JSON store for Spotify/Google OAuth client credentials."""

    def __init__(self, path: Path | None = None) -> None:
        self.path = path or (Path(os.getenv("DATA_DIR", "/data")) / "provider_oauth_config.json")

    def _read_file(self) -> dict[str, str]:
        if not self.path.is_file():
            return {}
        try:
            raw = json.loads(self.path.read_text(encoding="utf-8"))
            return {str(k): str(v).strip() for k, v in raw.items() if v} if isinstance(raw, dict) else {}
        except (OSError, ValueError) as exc:
            _LOGGER.debug("Failed reading oauth config %s: %s", self.path.name, exc)
            return {}

    def get(self) -> dict[str, str]:
        saved = self._read_file()
        return {
            "spotify_client_id": os.getenv("SPOTIFY_CLIENT_ID", "").strip() or saved.get("spotify_client_id", ""),
            "spotify_client_secret": os.getenv("SPOTIFY_CLIENT_SECRET", "").strip() or saved.get("spotify_client_secret", ""),
            "google_oauth_client_id": (
                os.getenv("YOUTUBE_OAUTH_CLIENT_ID", "").strip()
                or os.getenv("GOOGLE_OAUTH_CLIENT_ID", "").strip()
                or saved.get("google_oauth_client_id", "")
            ),
            "google_oauth_client_secret": (
                os.getenv("YOUTUBE_OAUTH_CLIENT_SECRET", "").strip()
                or os.getenv("GOOGLE_OAUTH_CLIENT_SECRET", "").strip()
                or saved.get("google_oauth_client_secret", "")
            ),
        }

    def update(self, patch: dict[str, str]) -> dict[str, str]:
        cur = self._read_file()
        for key in (
            "spotify_client_id",
            "spotify_client_secret",
            "google_oauth_client_id",
            "google_oauth_client_secret",
        ):
            if key in patch:
                val = str(patch[key] or "").strip()
                if val:
                    cur[key] = val
                else:
                    cur.pop(key, None)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        fd = os.open(self.path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            handle.write(json.dumps(cur, indent=2))
        return self.get()

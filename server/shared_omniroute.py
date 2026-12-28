# SPDX-License-Identifier: GPL-3.0-only
"""Shared OmniRoute adapter delegating directly to ``faserf_ai_core.omniroute``."""

from __future__ import annotations

import hashlib
import json
from collections.abc import Awaitable, Callable, Mapping, Sequence
from typing import Any
from urllib.parse import urlparse

from faserf_ai_core.omniroute import (
    AsyncOmniRouteClient,
    OmniRouteConfig,
    OmniRouteError,
    TTLLRUCache,
    extract_balanced_json,
    extract_choice_content,
    parse_llm_json,
    strip_code_fences,
    strip_think_tags,
)

DEFAULT_OMNIROUTE_MODEL = "auto/fast"
DEFAULT_CACHE_TTL_S = 86_400.0
USING_FASERF_OMNIROUTE = True

MUSIC_RECS_CACHE = TTLLRUCache(max_entries=256, default_ttl_seconds=DEFAULT_CACHE_TTL_S)
LYRICS_TRANSLATION_CACHE = TTLLRUCache(max_entries=512, default_ttl_seconds=DEFAULT_CACHE_TTL_S)


def parse_llm_json_object(text: str) -> dict[str, Any] | None:
    """Parse a JSON object from LLM text, returning ``None`` if absent or non-dict."""
    parsed = parse_llm_json(str(text or ""), default=None)
    return parsed if isinstance(parsed, dict) else None


def make_cache_key(*parts: Any) -> str:
    """Build a deterministic SHA-256 cache key from JSON-serializable parts."""
    encoded = json.dumps(parts, sort_keys=True, ensure_ascii=False, default=str).encode("utf-8")
    return hashlib.sha256(encoded).hexdigest()


def normalize_omniroute_base_url(raw_url: str, *, validate_scheme: bool = False) -> str:
    """Normalize an OmniRoute base URL (strips trailing slash and ``/chat/completions``)."""
    cleaned = str(raw_url or "").strip().rstrip("/")
    if not cleaned:
        return ""
    if cleaned.endswith("/chat/completions"):
        cleaned = cleaned[: -len("/chat/completions")].rstrip("/")
    if validate_scheme:
        parsed = urlparse(cleaned)
        if parsed.scheme not in ("http", "https") or not parsed.netloc:
            raise ValueError("omniroute_url must be a valid http:// or https:// URL")
    return cleaned


def chat_completions_url(base_url: str, *, ensure_v1: bool = False) -> str:
    """Build the full OmniRoute ``/chat/completions`` endpoint URL."""
    cleaned = normalize_omniroute_base_url(base_url)
    if not cleaned:
        return ""
    if ensure_v1 and not cleaned.endswith("/v1"):
        cleaned = f"{cleaned}/v1"
    return f"{cleaned}/chat/completions"


def build_auth_headers(api_key: str = "", *, extra: Mapping[str, str] | None = None) -> dict[str, str]:
    """Build JSON + optional bearer auth headers for OmniRoute requests."""
    headers: dict[str, str] = {"Content-Type": "application/json"}
    if api_key.strip():
        headers["Authorization"] = f"Bearer {api_key.strip()}"
    if extra:
        headers.update(extra)
    return headers


def _build_httpx_transport(
    httpx_client: Any,
    extra_headers: Mapping[str, str] | None,
    timeout_s: float,
) -> Callable[[str, dict[str, str], dict[str, Any], float], Awaitable[tuple[int, Mapping[str, str], str]]]:
    async def _transport(
        url: str, headers: dict[str, str], payload: dict[str, Any], t_s: float
    ) -> tuple[int, Mapping[str, str], str]:
        merged = {**headers, **(dict(extra_headers) if extra_headers else {})}
        if httpx_client is not None:
            resp = await httpx_client.post(url, headers=merged, json=payload)
            return resp.status_code, dict(resp.headers), resp.text
        import httpx

        async with httpx.AsyncClient(timeout=max(1.0, t_s or timeout_s)) as client:
            resp = await client.post(url, headers=merged, json=payload)
            return resp.status_code, dict(resp.headers), resp.text

    return _transport


def _build_aiohttp_transport(
    aiohttp_session: Any,
    extra_headers: Mapping[str, str] | None,
    timeout_s: float,
) -> Callable[[str, dict[str, str], dict[str, Any], float], Awaitable[tuple[int, Mapping[str, str], str]]]:
    async def _transport(
        url: str, headers: dict[str, str], payload: dict[str, Any], t_s: float
    ) -> tuple[int, Mapping[str, str], str]:
        import aiohttp

        merged = {**headers, **(dict(extra_headers) if extra_headers else {})}
        timeout = aiohttp.ClientTimeout(total=max(1.0, t_s or timeout_s))
        if aiohttp_session is not None and not getattr(aiohttp_session, "closed", False):
            async with aiohttp_session.post(url, headers=merged, json=payload, timeout=timeout) as resp:
                return resp.status, dict(resp.headers), await resp.text(encoding="utf-8", errors="replace")
        async with aiohttp.ClientSession(timeout=timeout) as session:
            async with session.post(url, headers=merged, json=payload) as resp:
                return resp.status, dict(resp.headers), await resp.text(encoding="utf-8", errors="replace")

    return _transport


async def omniroute_chat_raw(
    base_url: str,
    messages: Sequence[Mapping[str, Any]],
    *,
    api_key: str = "",
    model: str = DEFAULT_OMNIROUTE_MODEL,
    temperature: float | None = None,
    max_tokens: int | None = None,
    response_format: Mapping[str, Any] | None = None,
    extra_payload: Mapping[str, Any] | None = None,
    extra_headers: Mapping[str, str] | None = None,
    timeout_s: float = 15.0,
    max_retries: int = 2,
    ensure_v1: bool = False,
    httpx_client: Any = None,
    aiohttp_session: Any = None,
    use_aiohttp: bool = False,
) -> dict[str, Any]:
    """Send a chat completion request with retry/backoff via ``AsyncOmniRouteClient``."""
    endpoint_base = normalize_omniroute_base_url(base_url)
    if ensure_v1 and endpoint_base and not endpoint_base.endswith("/v1"):
        endpoint_base = f"{endpoint_base}/v1"
    if not endpoint_base:
        raise RuntimeError("OmniRoute base URL is empty")

    transport = (
        _build_aiohttp_transport(aiohttp_session, extra_headers, timeout_s)
        if (aiohttp_session is not None or use_aiohttp)
        else _build_httpx_transport(httpx_client, extra_headers, timeout_s)
    )
    cfg = OmniRouteConfig(
        base_url=endpoint_base,
        api_key=api_key.strip(),
        session_source="cevlon",
        read_timeout_ms=max(1_000, int(timeout_s * 1000)),
        max_retries_per_model=max(0, int(max_retries)),
        base_backoff_ms=250,
        max_backoff_ms=3_000,
    )
    client = AsyncOmniRouteClient(cfg, transport=transport)
    resp = await client.chat(
        messages,
        models=(model or DEFAULT_OMNIROUTE_MODEL,),
        temperature=temperature,
        max_tokens=max_tokens,
        response_format=response_format,
        extra=extra_payload,
        use_cache=False,
    )
    return resp.raw if isinstance(resp.raw, dict) else {"choices": [{"message": {"content": resp.content}}]}


async def omniroute_chat_text(
    base_url: str,
    messages: Sequence[Mapping[str, Any]],
    *,
    cache: Any = None,
    cache_key: str | None = None,
    cache_ttl_seconds: float | None = None,
    **kwargs: Any,
) -> str:
    """Invoke OmniRoute and return ``strip_think_tags(extract_choice_content(raw))`` with optional TTL cache."""
    eff_key = cache_key or make_cache_key(
        normalize_omniroute_base_url(base_url),
        kwargs.get("model", DEFAULT_OMNIROUTE_MODEL),
        kwargs.get("temperature"),
        kwargs.get("response_format"),
        list(messages),
    )

    async def _run() -> str:
        raw = await omniroute_chat_raw(base_url, messages, **kwargs)
        return strip_think_tags(extract_choice_content(raw))

    if cache is not None:
        return str(await cache.get_or_compute(eff_key, _run, ttl_seconds=cache_ttl_seconds))
    return await _run()


async def omniroute_chat_json(
    base_url: str,
    messages: Sequence[Mapping[str, Any]],
    *,
    cache: Any = None,
    cache_key: str | None = None,
    cache_ttl_seconds: float | None = None,
    default: Any = None,
    **kwargs: Any,
) -> Any:
    """Invoke OmniRoute and parse JSON (stripping ``<think>`` blocks & code fences) with optional caching."""
    text = await omniroute_chat_text(
        base_url,
        messages,
        cache=cache,
        cache_key=cache_key,
        cache_ttl_seconds=cache_ttl_seconds,
        **kwargs,
    )
    return parse_llm_json(text, default=default)


__all__ = [
    "DEFAULT_CACHE_TTL_S",
    "DEFAULT_OMNIROUTE_MODEL",
    "LYRICS_TRANSLATION_CACHE",
    "MUSIC_RECS_CACHE",
    "OmniRouteError",
    "TTLLRUCache",
    "USING_FASERF_OMNIROUTE",
    "build_auth_headers",
    "chat_completions_url",
    "extract_balanced_json",
    "extract_choice_content",
    "make_cache_key",
    "normalize_omniroute_base_url",
    "omniroute_chat_json",
    "omniroute_chat_raw",
    "omniroute_chat_text",
    "parse_llm_json",
    "parse_llm_json_object",
    "strip_code_fences",
    "strip_think_tags",
]

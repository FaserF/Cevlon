# SPDX-License-Identifier: GPL-3.0-only
"""OmniRoute AI suggestion helpers for SwitchCraft."""

from __future__ import annotations

import json
import logging
import os
import re
from typing import Any

from server.shared_omniroute import normalize_omniroute_base_url, omniroute_chat_text

_LOGGER = logging.getLogger("hub.switchcraft.ops_ai")


def resolve_omniroute_settings(state: Any) -> tuple[str, str, str]:
    """Return ``(base_url, api_key, model)`` from prefs/options/env."""
    prefs = getattr(state, "ui_prefs", None) or {}
    opts = getattr(state, "options", None) or {}
    raw_url = str(prefs.get("omniroute_url") or opts.get("omniroute_url") or os.getenv("OMNIROUTE_URL", "")).strip()
    api_key = str(
        prefs.get("omniroute_api_key") or opts.get("omniroute_api_key") or os.getenv("OMNIROUTE_API_KEY", "")
    ).strip()
    model = str(
        prefs.get("omniroute_model") or opts.get("omniroute_model") or os.getenv("OMNIROUTE_MODEL", "auto/fast")
    ).strip()
    return normalize_omniroute_base_url(raw_url), api_key, model or "auto/fast"


def _parse_ai_fields(suggestion: str) -> dict[str, str]:
    parsed = {"silent_install": "", "silent_uninstall": "", "detection_key": "", "rationale": suggestion.strip()}
    match = re.search(r"\{[^{}]*\}", suggestion, re.DOTALL)
    if match:
        try:
            raw = json.loads(match.group(0))
            if isinstance(raw, dict):
                for key in ("silent_install", "silent_uninstall", "detection_key", "rationale"):
                    if raw.get(key):
                        parsed[key] = str(raw[key]).strip()
                return parsed
        except ValueError as exc:
            _LOGGER.debug("Ignoring non-JSON AI suggestion payload: %s", exc)
    for line in suggestion.splitlines():
        low = line.strip().lower()
        if low.startswith("install:") or low.startswith("silent install:"):
            parsed["silent_install"] = line.split(":", 1)[1].strip()
        elif low.startswith("uninstall:") or low.startswith("silent uninstall:"):
            parsed["silent_uninstall"] = line.split(":", 1)[1].strip()
        elif low.startswith("detection:") or low.startswith("detection key:"):
            parsed["detection_key"] = line.split(":", 1)[1].strip()
    return parsed


async def request_ai_suggestion(state: Any, body: dict[str, Any]) -> tuple[int, dict[str, Any]]:
    """Request packaging guidance from OmniRoute with graceful offline handling."""
    base_url, api_key, default_model = resolve_omniroute_settings(state)
    if not base_url:
        return (
            503,
            {
                "ok": False,
                "error": "omniroute_not_configured",
                "message": "OmniRoute URL is not configured on this Hub instance.",
            },
        )
    prompt = str(body.get("prompt") or "").strip()
    context = body.get("context") or {}
    if not prompt and not context:
        return 400, {"ok": False, "error": "empty_prompt", "message": "Provide prompt or context."}

    messages = [
        {
            "role": "system",
            "content": (
                "You are an enterprise software packaging assistant. Provide concise, safe silent "
                "install/uninstall switches, detection rules, and Intune deployment notes. "
                "Prefer JSON with keys: silent_install, silent_uninstall, detection_key, rationale."
            ),
        },
        {
            "role": "user",
            "content": f"{prompt}\n\nContext: {context}" if context else prompt,
        },
    ]
    model = str(body.get("model") or default_model).strip() or default_model
    try:
        suggestion = await omniroute_chat_text(
            base_url,
            messages,
            api_key=api_key,
            model=model,
            ensure_v1=True,
            timeout_s=float(body.get("timeout_s") or 20.0),
            max_retries=1,
        )
        fields = _parse_ai_fields(suggestion)
        return 200, {
            "ok": True,
            "model": model,
            "silent_install": fields["silent_install"],
            "silent_uninstall": fields["silent_uninstall"],
            "detection_key": fields["detection_key"],
            "rationale": fields["rationale"],
            "suggestion": suggestion,
        }
    except Exception as exc:  # noqa: BLE001
        _LOGGER.warning("SwitchCraft AI suggestion failed: %s", exc)
        return (
            502,
            {
                "ok": False,
                "error": "omniroute_unavailable",
                "message": f"OmniRoute request failed: {exc}",
            },
        )

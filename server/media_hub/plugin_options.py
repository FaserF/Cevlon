# SPDX-License-Identifier: GPL-3.0-only
"""Unified schema-aware typed runtime option coercion for all 89 official plugins."""

from __future__ import annotations

import re
from typing import Any

_INT_RANGE_RE = re.compile(r"^int\(\s*(-?\d+)\s*,\s*(-?\d+)\s*\)$")
_LIST_ENUM_RE = re.compile(r"^list\((.+)\)$")


def coerce_typed_options(
    schema: dict[str, Any] | None,
    defaults: dict[str, Any] | None,
    overrides: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Coerce runtime plugin options against a config.yaml schema + defaults.

    Supports all declared schema expressions across the 89 official plugins:
    bool, int, int(min,max), str, url, list, and list(a|b|c).
    """
    sch = schema if isinstance(schema, dict) else {}
    defs = defaults if isinstance(defaults, dict) else {}
    ov = overrides if isinstance(overrides, dict) else {}
    resolved: dict[str, Any] = {}
    keys = list(dict.fromkeys([*defs.keys(), *sch.keys(), *ov.keys()]))
    for key in keys:
        raw = ov[key] if key in ov and ov[key] is not None else defs.get(key)
        spec = str(sch.get(key) or "").strip()
        if not spec:
            resolved[key] = raw
            continue
        if spec == "bool":
            if isinstance(raw, bool):
                resolved[key] = raw
            elif isinstance(raw, (int, float)):
                resolved[key] = bool(raw)
            elif isinstance(raw, str):
                low = raw.strip().lower()
                if low in ("true", "1", "yes", "on"):
                    resolved[key] = True
                elif low in ("false", "0", "no", "off"):
                    resolved[key] = False
                else:
                    resolved[key] = bool(defs.get(key, False))
            else:
                resolved[key] = bool(defs.get(key, False))
            continue
        if spec == "int" or _INT_RANGE_RE.match(spec):
            m = _INT_RANGE_RE.match(spec)
            fallback = defs.get(key, 0)
            try:
                num = int(raw) if raw is not None and str(raw).strip() != "" else int(fallback or 0)
            except (TypeError, ValueError):
                try:
                    num = int(fallback or 0)
                except (TypeError, ValueError):
                    num = 0
            if m:
                lo, hi = int(m.group(1)), int(m.group(2))
                num = max(lo, min(hi, num))
            resolved[key] = num
            continue
        if spec == "url":
            text = str(raw if raw is not None else defs.get(key, "") or "").strip().rstrip("/")
            resolved[key] = text
            continue
        if spec == "list":
            if isinstance(raw, list):
                resolved[key] = [str(item).strip() for item in raw if str(item).strip()]
            elif isinstance(raw, str):
                resolved[key] = [item.strip() for item in raw.split(",") if item.strip()]
            else:
                fb = defs.get(key)
                resolved[key] = list(fb) if isinstance(fb, list) else []
            continue
        lm = _LIST_ENUM_RE.match(spec)
        if lm:
            choices = [c.strip() for c in lm.group(1).split("|") if c.strip()]
            cand = str(raw if raw is not None else "").strip()
            match = next((c for c in choices if c.lower() == cand.lower()), None)
            if match is None:
                fb = str(defs.get(key, "") or "").strip()
                match = next((c for c in choices if c.lower() == fb.lower()), choices[0] if choices else fb)
            resolved[key] = match
            continue
        text = str(raw if raw is not None else defs.get(key, "") or "").strip()
        resolved[key] = text
    return resolved

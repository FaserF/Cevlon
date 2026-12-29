# SPDX-License-Identifier: GPL-3.0-only
"""Shared backend primitives for Cevlon server modules."""

from __future__ import annotations

from .atomic_json import atomic_write_json, atomic_write_text, read_json_list, read_json_safe
from .core_loader import load_optional_core, read_bool, read_plugin_sync_entry
from .http_pool import close_http_client, get_http_client
from .sse import SSE_HEADERS, format_sse, make_sse_response

__all__ = [
    "SSE_HEADERS",
    "atomic_write_json",
    "atomic_write_text",
    "close_http_client",
    "format_sse",
    "get_http_client",
    "load_optional_core",
    "make_sse_response",
    "read_bool",
    "read_json_list",
    "read_json_safe",
    "read_plugin_sync_entry",
]

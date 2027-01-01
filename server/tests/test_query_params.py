# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for server.common.query_params.parse_query_int."""

from __future__ import annotations

import pytest
from server.common.query_params import parse_query_int


@pytest.mark.parametrize(
    ("query", "key", "default", "kwargs", "expected"),
    [
        ({"limit": "25"}, "limit", 50, {"min_value": 1, "max_value": 100}, 25),
        ({"limit": " 42 "}, "limit", 50, {"min_value": 1, "max_value": 100}, 42),
        ({}, "limit", 50, {"min_value": 1, "max_value": 100}, 50),
        ({"limit": ""}, "limit", 50, {"min_value": 1, "max_value": 100}, 50),
        ({"limit": "   "}, "limit", 50, {"min_value": 1, "max_value": 100}, 50),
        ({"limit": None}, "limit", 50, {"min_value": 1, "max_value": 100}, 50),
        ({"limit": "abc"}, "limit", 50, {"min_value": 1, "max_value": 100}, 50),
        ({"limit": "1.5"}, "limit", 50, {"min_value": 1, "max_value": 100}, 50),
        ({"limit": "1e5"}, "limit", 50, {"min_value": 1, "max_value": 100}, 50),
        ({"limit": True}, "limit", 50, {"min_value": 1, "max_value": 100}, 50),
        ({"limit": False}, "limit", 50, {"min_value": 1, "max_value": 100}, 50),
        ({"limit": "-10"}, "limit", 50, {"min_value": 1, "max_value": 100}, 1),
        ({"limit": "999999"}, "limit", 50, {"min_value": 1, "max_value": 100}, 100),
        ({"limit": "1_000"}, "limit", 50, {"min_value": 1, "max_value": 100}, 50),
        ({"limit": "١٢"}, "limit", 50, {"min_value": 1, "max_value": 100}, 50),
        ({"limit": "1" + "0" * 5000}, "limit", 50, {"min_value": 1, "max_value": 100}, 50),
        ({"offset": "-5"}, "offset", 0, {"min_value": 0}, 0),
        ({"offset": "12"}, "offset", 0, {"min_value": 0}, 12),
    ],
)
def test_parse_query_int(query: dict, key: str, default: int, kwargs: dict, expected: int) -> None:
    assert parse_query_int(query, key, default, **kwargs) == expected

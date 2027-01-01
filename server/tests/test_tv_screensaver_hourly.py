"""Tests for dynamic remaining-day hourly weather selection in tv_screensaver_feeds."""

from __future__ import annotations

from datetime import datetime
from zoneinfo import ZoneInfo

from server.hermes_hub.tv_screensaver_feeds import _select_remaining_day_hourly


def _records(date_str: str, hours: range) -> list[dict[str, object]]:
    return [
        {
            "timestamp": f"{date_str}T{h:02d}:00:00+01:00",
            "icon": "partly-cloudy-day",
            "temperature": 8 + (h % 6),
        }
        for h in hours
    ]


TZ = ZoneInfo("Europe/Berlin")


def test_morning_distributes_four_slots_across_rest_of_day() -> None:
    recs = _records("2027-01-01", range(24))
    now = datetime(2027, 1, 1, 8, 15, tzinfo=TZ)
    out = _select_remaining_day_hourly(recs, now, fallback_temp=10.0, max_slots=4)
    assert [it["time"] for it in out] == ["09:00", "14:00", "18:00", "23:00"]


def test_midday_distributes_four_slots_to_end_of_day() -> None:
    recs = _records("2027-01-01", range(24))
    now = datetime(2027, 1, 1, 14, 5, tzinfo=TZ)
    out = _select_remaining_day_hourly(recs, now, fallback_temp=10.0, max_slots=4)
    assert [it["time"] for it in out] == ["15:00", "18:00", "20:00", "23:00"]


def test_evening_returns_three_remaining_slots() -> None:
    recs = _records("2027-01-01", range(24))
    now = datetime(2027, 1, 1, 20, 30, tzinfo=TZ)
    out = _select_remaining_day_hourly(recs, now, fallback_temp=10.0, max_slots=4)
    assert [it["time"] for it in out] == ["21:00", "22:00", "23:00"]


def test_late_night_rolls_over_into_tomorrow() -> None:
    recs = _records("2027-01-01", range(22, 24)) + _records("2027-01-02", range(0, 12))
    now = datetime(2027, 1, 1, 22, 10, tzinfo=TZ)
    out = _select_remaining_day_hourly(recs, now, fallback_temp=10.0, max_slots=4)
    assert [it["time"] for it in out] == ["23:00", "00:00", "06:00", "11:00"]

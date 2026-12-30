"""Tests for generic calendar allowlist filtering in TV screensaver feeds."""

from server.hermes_hub.tv_screensaver_feeds import _calendar_event_allowed, _normalize_calendar_slug


def test_normalize_calendar_slug():
    assert _normalize_calendar_slug("calendar.user_example_com") == "user_example_com"
    assert _normalize_calendar_slug("User@Example.COM") == "user_example_com"


def test_allowlist_filters_strictly():
    allow = "user@example.com"
    assert _calendar_event_allowed(allow, "calendar.user_example_com", "Main")
    assert _calendar_event_allowed(allow, "calendar.other", "user@example.com")
    assert not _calendar_event_allowed(allow, "calendar.birthdays", "Birthdays")
    assert not _calendar_event_allowed(allow, "calendar.holidays", "Holidays")


def test_blank_allowlist_keeps_default_exclusions():
    assert not _calendar_event_allowed("", "calendar.workday_sensor", "Workday")
    assert not _calendar_event_allowed("", "calendar.feiertage", "Feiertage")
    assert _calendar_event_allowed("", "calendar.home", "Home")

"""Tests for `/api/v1/media/backdrop` and rich screensaver insight formatting."""

from __future__ import annotations

import asyncio
from unittest.mock import AsyncMock, patch

from server.hermes_hub import media_backdrop
from server.hermes_hub.tv_screensaver_insights import (
    build_screensaver_insights_and_kpis,
)


def test_media_backdrop_caches_and_resolves_fallback() -> None:
    media_backdrop._CACHE.clear()
    fake_res = {
        "ok": True,
        "backdrop_url": "https://cdn.example/band_fanart.jpg",
        "artwork_url": "https://cdn.example/band_thumb.jpg",
        "source": "theaudiodb",
        "artist_name": "Example Band",
        "is_widescreen": True,
    }
    with patch.object(media_backdrop, "_resolve_theaudiodb", new=AsyncMock(return_value=fake_res)) as mock_tadb:
        first = asyncio.run(media_backdrop.resolve_media_backdrop(artist="Example Band", title="Song"))
        second = asyncio.run(media_backdrop.resolve_media_backdrop(artist="Example Band", title="Song"))
        assert first == fake_res
        assert second == fake_res
        assert mock_tadb.await_count == 1


def test_media_backdrop_direct_fallback_when_providers_empty() -> None:
    media_backdrop._CACHE.clear()
    with (
        patch.object(media_backdrop, "_resolve_theaudiodb", new=AsyncMock(return_value=None)),
        patch.object(media_backdrop, "_resolve_deezer_artist", new=AsyncMock(return_value=None)),
        patch.object(media_backdrop, "_resolve_itunes_artwork", new=AsyncMock(return_value=None)),
    ):
        res = asyncio.run(
            media_backdrop.resolve_media_backdrop(
                artist="Unknown Artist",
                artwork_url="https://cdn.example/cover.jpg",
            )
        )
        assert res["ok"] is True
        assert res["backdrop_url"] == "https://cdn.example/cover.jpg"
        assert res["source"] == "direct_fallback"


def test_screensaver_insights_rich_warning_and_calendar_no_hardcoded_city() -> None:
    insights, _kpis, _counts = build_screensaver_insights_and_kpis(
        ai_briefing={"greeting": "Hello", "narrative": "All good"},
        weather={
            "location": "Sample City",
            "dwd_warning": "DAUERREGEN",
            "dwd_warning_headline": "Amtliche WARNUNG vor DAUERREGEN",
            "dwd_warning_detail": "Es tritt ergiebiger Dauerregen mit 45 l/m2 auf.",
            "dwd_warning_instruction": "Überflutete Unterführungen meiden.",
            "dwd_warning_timeframe": "14:00–22:00",
            "dwd_warning_level": 2,
            "dwd_warning_region": "Sample District",
            "next_calendar_event": "Dentist (24.12.2026 · 15:00–16:00 Uhr)",
            "next_calendar_detail": "Main Street 4 · Annual checkup · Danach: Dinner",
        },
        news_items=[],
        open_loops=[{"title": "Check backups"}],
        media_recs=[],
        s6_data={},
        headline="Fleet OK",
        summary_bullets=[],
        stats={"containers": 10, "containers_down": 0},
        power_str="120 W",
        lights_on=[],
        appliances=[],
        media_playing=[],
        pc_on=False,
    )
    warn_card = next(c for c in insights if c["category"] == "WETTERWARNUNG")
    assert "Stufe 2" in warn_card["title"]
    assert "14:00–22:00" in warn_card["title"]
    assert "45 l/m2" in warn_card["subtitle"]
    assert "Hinweis:" in warn_card["subtitle"]
    assert "Zorneding" not in warn_card["subtitle"]

    cal_card = next(c for c in insights if c["category"] == "TERMINE & AUFGABEN")
    assert "15:00–16:00" in cal_card["title"]
    assert "Main Street 4" in cal_card["subtitle"]
    assert "Danach: Dinner" in cal_card["subtitle"]


def test_tv_screensaver_spatial_depth_setting(monkeypatch) -> None:
    from server.hermes_hub import tv_screensaver

    async def _noop_async(*_args, **_kwargs):
        return {}

    async def _noop_list(*_args, **_kwargs):
        return []

    monkeypatch.setenv("TV_SCREENSAVER_SPATIAL_DEPTH", "CINEMATIC")
    with (
        patch.object(
            tv_screensaver,
            "_fetch_dwd_weather",
            new=AsyncMock(return_value={"location": "Test", "formatted": "", "subtitle": ""}),
        ),
        patch.object(tv_screensaver, "query_ha_lifestyle_snapshot", new=AsyncMock(return_value={})),
        patch.object(tv_screensaver, "query_live_ha_context", new=AsyncMock(return_value={})),
        patch.object(tv_screensaver, "get_summary", new=AsyncMock(return_value={})),
        patch.object(tv_screensaver, "_fetch_s6_departures", new=AsyncMock(return_value={})),
        patch.object(tv_screensaver, "fetch_personalized_google_news", new=AsyncMock(return_value=[])),
        patch.object(tv_screensaver, "get_launcher_wallpaper_items", new=AsyncMock(return_value=[])),
        patch.object(
            tv_screensaver,
            "harvest_wallpapers",
            new=AsyncMock(return_value=[{"url": "https://example.com/1.jpg", "title": "T", "source": "S"}]),
        ),
        patch.object(
            tv_screensaver,
            "_synthesize_gemini_ambient_briefing",
            new=AsyncMock(return_value={"greeting": "", "narrative": ""}),
        ),
    ):
        payload = asyncio.run(tv_screensaver._compute_tv_screensaver_payload())
    assert payload["settings"]["spatial_depth_mode"] == "cinema"


def test_extract_ha_problem_alerts_filters_hidden_and_restored() -> None:
    from server.hermes_hub.ha_alert_enricher import extract_ha_problem_alerts

    states = [
        {
            "entity_id": "binary_sensor.visible_smoke",
            "state": "on",
            "attributes": {"friendly_name": "Smoke Alarm", "device_class": "smoke"},
        },
        {
            "entity_id": "binary_sensor.hidden_member_smoke",
            "state": "on",
            "attributes": {"friendly_name": "Hidden Smoke", "device_class": "smoke"},
        },
        {
            "entity_id": "binary_sensor.restored_smoke",
            "state": "on",
            "attributes": {"friendly_name": "Restored Smoke", "device_class": "smoke", "restored": True},
        },
    ]
    alerts = extract_ha_problem_alerts(states, hidden_entity_ids={"binary_sensor.hidden_member_smoke"})
    assert [a["entity_id"] for a in alerts] == ["binary_sensor.visible_smoke"]


def test_sync_ha_entities_prefers_template_filtering() -> None:
    from server.hermes_hub import smart_home

    rendered = "light.floor_lamp|||Floor Lamp|||on\n"
    with patch.object(smart_home, "render_ha_template", new=AsyncMock(return_value=rendered)) as mock_tpl:
        aliases = asyncio.run(smart_home.sync_ha_entities_from_mcp())
    mock_tpl.assert_awaited_once()
    assert aliases.get("floor lamp") == "light.floor_lamp"


def test_launcher_wallpapers_prefer_streamhub_and_fallback_cleanly() -> None:
    from server.hermes_hub import tv_launcher_wallpaper

    tv_launcher_wallpaper._ITEMS_CACHE["ts"] = 0.0
    tv_launcher_wallpaper._ITEMS_CACHE["items"] = {}
    sh_jf = [
        {
            "id": "jf_sh_1",
            "source": "jellyfin",
            "badge": "FÜR DICH • 95%",
            "title": "Frieren",
            "backdrop_url": "http://jf/Items/1/Images/Backdrop/0",
            "needs_jf_auth": True,
        }
    ]
    sh_seerr = [
        {
            "id": "seerr_sh_tv_99",
            "source": "seerr",
            "badge": "SEERR FÜR DICH • 88%",
            "title": "Andor",
            "backdrop_url": "https://img.example/andor.jpg",
            "needs_jf_auth": False,
        }
    ]
    with (
        patch.object(
            tv_launcher_wallpaper,
            "fetch_streamhub_wallpaper_items",
            new=AsyncMock(return_value=(sh_jf, sh_seerr)),
        ),
        patch.object(tv_launcher_wallpaper, "_fetch_jellyfin_items", new=AsyncMock(return_value=[])) as mock_raw_jf,
        patch.object(tv_launcher_wallpaper, "_fetch_seerr_items", new=AsyncMock(return_value=[])) as mock_raw_seerr,
    ):
        items = asyncio.run(tv_launcher_wallpaper.get_launcher_wallpaper_items(force=True))
    assert [it["title"] for it in items] == ["Frieren", "Andor"]
    mock_raw_jf.assert_not_awaited()
    mock_raw_seerr.assert_not_awaited()

    tv_launcher_wallpaper._ITEMS_CACHE["ts"] = 0.0
    tv_launcher_wallpaper._ITEMS_CACHE["items"] = {}
    raw_jf = [{"id": "jf_raw", "source": "jellyfin", "title": "Raw Movie"}]
    with (
        patch.object(
            tv_launcher_wallpaper,
            "fetch_streamhub_wallpaper_items",
            new=AsyncMock(return_value=([], [])),
        ),
        patch.object(tv_launcher_wallpaper, "_fetch_jellyfin_items", new=AsyncMock(return_value=raw_jf)) as fb_jf,
        patch.object(tv_launcher_wallpaper, "_fetch_seerr_items", new=AsyncMock(return_value=[])) as fb_seerr,
    ):
        fallback_items = asyncio.run(tv_launcher_wallpaper.get_launcher_wallpaper_items(force=True))
    assert [it["title"] for it in fallback_items] == ["Raw Movie"]
    fb_jf.assert_awaited_once()
    fb_seerr.assert_awaited_once()

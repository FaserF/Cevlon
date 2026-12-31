"""Unit tests for WhatsApp DM fast-path router and reply/session helpers."""

from __future__ import annotations

import asyncio
from unittest.mock import AsyncMock, patch

import pytest
from server.hermes_hub import webhooks_whatsapp_bot as wa_bot


def test_normalize_whatsapp_command() -> None:
    assert wa_bot.normalize_whatsapp_command("Help") == "help"
    assert wa_bot.normalize_whatsapp_command("!Hilfe bitte") == "hilfe"
    assert wa_bot.normalize_whatsapp_command("/Phoenix") == "phoenix"
    assert wa_bot.normalize_whatsapp_command("  #bw  ") == "bw"
    assert wa_bot.normalize_whatsapp_command("   ") == ""


def test_build_hermes_whatsapp_prompt_uses_valid_service() -> None:
    prompt = wa_bot.build_hermes_whatsapp_prompt("User", "490000000000", "Hallo")
    assert "notify.whatsapp_" not in prompt
    assert "whatsapp.send_message" in prompt
    assert "notify.whatsapp" in prompt
    assert "490000000000" in prompt


def test_resolve_fast_path_help_and_status() -> None:
    res_help = asyncio.run(wa_bot.resolve_fast_path_command("Help"))
    assert res_help is not None
    assert res_help[0] == "help"
    assert "phoenix" in res_help[1]
    assert "boulderwelt" in res_help[1]
    assert "witz" in res_help[1]
    assert "ha-app-help" in res_help[1]

    res_status = asyncio.run(wa_bot.resolve_fast_path_command("!ping"))
    assert res_status is not None
    assert res_status[0] == "status"

    assert asyncio.run(wa_bot.resolve_fast_path_command("Kannst du mir eine Mail schreiben?")) is None


def test_resolve_fast_path_weather_boulderwelt_phoenix_joke() -> None:
    async def fake_ha_get(path: str, *, timeout_s: float = 5.0):  # noqa: ARG001
        if path == "/api/states/weather.home":
            return {"state": "cloudy"}
        if path == "/api/states/sensor.home_temp":
            return {"state": "4.2"}
        if path == "/api/states/sensor.home_rain":
            return {"state": "20"}
        if path == "/api/states/sensor.boulder_east_occupancy":
            return {"state": "55"}
        if path == "/api/states/sensor.boulder_south_occupancy":
            return {"state": "40"}
        if path == "/api/states":
            return [
                {
                    "entity_id": "sensor.city_pool_occupancy",
                    "state": "32",
                    "attributes": {"friendly_name": "City Pool", "unit_of_measurement": "%"},
                }
            ]
        return None

    with (
        patch.object(wa_bot, "WEATHER_ENTITY", "weather.home"),
        patch.object(wa_bot, "TEMP_ENTITY", "sensor.home_temp"),
        patch.object(wa_bot, "RAIN_ENTITY", "sensor.home_rain"),
        patch.object(wa_bot, "BOULDERWELT_OST_ENTITY", "sensor.boulder_east_occupancy"),
        patch.object(wa_bot, "BOULDERWELT_SUED_ENTITY", "sensor.boulder_south_occupancy"),
        patch.object(wa_bot, "POOL_KEYWORD", "pool"),
        patch.object(wa_bot, "ha_get_json", side_effect=fake_ha_get),
    ):
        w = asyncio.run(wa_bot.resolve_fast_path_command("Wetter"))
        assert w is not None and w[0] == "weather" and "4.2 °C" in w[1]

        b = asyncio.run(wa_bot.resolve_fast_path_command("Boulderwelt"))
        assert b is not None and b[0] == "boulderwelt" and "55 %" in b[1] and "40 %" in b[1]

        p = asyncio.run(wa_bot.resolve_fast_path_command("Phoenix"))
        assert p is not None and p[0] == "phoenix" and "32 %" in p[1]

    with patch.dict("os.environ", {"OMNIROUTE_URL": "", "OMNIROUTE_API_KEY": ""}, clear=False):
        j = asyncio.run(wa_bot.resolve_fast_path_command("Witz"))
        assert j is not None and j[0] == "joke" and j[1].startswith("😄 ")


def test_send_whatsapp_reply_fallback_to_notify() -> None:
    calls: list[tuple[str, dict]] = []

    async def fake_post(path: str, payload: dict, *, timeout_s: float = 6.0):  # noqa: ARG001
        calls.append((path, payload))
        if path.endswith("whatsapp/send_message"):
            return {"ok": False, "error": "ha_http_400"}
        return {"ok": True, "status": 200}

    with patch.object(wa_bot, "ha_post_json", side_effect=fake_post):
        res = asyncio.run(wa_bot.send_whatsapp_reply("490000000000", "Hi", account="490000000001"))

    assert res["ok"] is True
    assert res["service"] == "notify.whatsapp"
    assert calls[0][0] == "/api/services/whatsapp/send_message"
    assert calls[0][1]["account"] == "490000000001"
    assert calls[1][0] == "/api/services/notify/whatsapp"


def test_forward_whatsapp_uses_dedicated_session_and_recreates_on_error() -> None:
    import sys
    import types

    wa_bot._WHATSAPP_SESSION_CACHE.clear()

    class _FakeUpstreamError(RuntimeError):
        pass

    mock_hermes = AsyncMock(
        side_effect=[
            {"data": []},
            {"id": "wa_sess_1"},
            _FakeUpstreamError("session gone"),
            {"data": []},
            {"id": "wa_sess_2"},
            {"ok": True},
        ]
    )
    fake_mod = types.ModuleType("server.hermes_hub.upstream")
    fake_mod.UpstreamError = _FakeUpstreamError
    fake_mod.upstream = types.SimpleNamespace(hermes=mock_hermes)

    with patch.dict(sys.modules, {"server.hermes_hub.upstream": fake_mod}):
        res = asyncio.run(wa_bot.forward_whatsapp_to_hermes("hello", "User", "490000000000"))

    assert res == {"ok": True}
    assert wa_bot._WHATSAPP_SESSION_CACHE["490000000000"] == "wa_sess_2"
    post_chat_paths = [c.args[1] for c in mock_hermes.call_args_list if c.args[0] == "POST" and c.args[1].endswith("/chat")]
    assert post_chat_paths == ["/api/sessions/wa_sess_1/chat", "/api/sessions/wa_sess_2/chat"]
    assert all("default" not in p for p in post_chat_paths)


@pytest.mark.parametrize("bad_svc", ["notify.whatsapp_490000000001"])
def test_no_stale_account_notify_in_prompt(bad_svc: str) -> None:
    assert bad_svc not in wa_bot.build_hermes_whatsapp_prompt("A", "123", "hi")

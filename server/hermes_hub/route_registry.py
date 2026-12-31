# SPDX-License-Identifier: GPL-3.0-only
"""Centralized route-table registry for Hermes Hub (shared by aiohttp and FastAPI ASGI bridge)."""

from __future__ import annotations

from typing import Any

from aiohttp import web

from .a2a_bridge import a2a_routes
from .account_links import account_routes
from .action_receipts import receipt_routes
from .agora_routes import agora_routes
from .agy_routes import agy_routes
from .agy_sessions_routes import agy_sessions_routes
from .api_v1_bridge import api_v1_routes
from .app_categories_routes import app_categories_routes
from .assistant_context import assistant_context_routes
from .athena_governance import governance_routes
from .automation_engine import automation_routes
from .autopilot import autopilot_routes
from .bot_templates import template_routes
from .calls import voice_routes
from .company import company_routes
from .conductor import conductor_routes
from .connectors.registry import connector_routes
from .device_settings import device_settings_routes
from .devices import update_routes
from .dnd_routes import dnd_routes
from .endpoints import endpoints_routes
from .finance_engine import finance_routes
from .finance_market import finance_market_routes
from .ha_exec import ha_exec_routes
from .hermes_mcp_api import hermes_mcp_routes
from .hmas.routes import hmas_routes
from .instance_config import instance_routes
from .interactive_chat_routes import interactive_routes
from .jobs_routes import jobs_routes
from .launcher_insights_routes import launcher_insights_routes
from .live_sync import live_sync_routes
from .media_backdrop import media_backdrop_routes
from .media_converter import media_converter_routes
from .media_gateway import media_gateway_routes
from .media_sync import media_sync_routes
from .memory_routes import memory_routes
from .mobile_link import mobile_routes
from .mobile_link_media_routes import mobile_media_routes
from .news_engine import news_routes
from .news_reader import news_reader_routes
from .newsletter import newsletter_routes
from .notification_mesh import notification_mesh_routes
from .notification_router import notification_router_routes
from .notification_source_registry import notification_source_routes
from .notifications import notification_routes
from .omni_hud import omni_hud_routes
from .openwiki_routes import openwiki_routes
from .pages_routes import pages_routes
from .pairing import pairing_routes
from .paseo_routes import routes as paseo_routes
from .persona_card import persona_routes
from .personalization import personalization_routes
from .pwa_registry import pwa_routes
from .routes import routes
from .routes_relay import relay_routes
from .routes_routines import routine_studio_routes
from .routines_routes import routine_routes
from .runner_routes import runner_routes
from .savings_and_boundary import savings_boundary_routes
from .scrum_routes import scrum_routes
from .scrum_webhooks import scrum_webhook_routes
from .search_vector_routes import search_vector_routes
from .security_guard import guard_routes
from .seerr_interceptor import seerr_routes
from .self_test import self_test_routes
from .shorts_vector_routes import shorts_vector_routes
from .smarthome_routes import smarthome_routes
from .surface_deliver import surface_deliver_routes
from .sync_commands_routes import sync_commands_routes
from .taste_vector_routes import taste_vector_routes
from .teams import teams_routes
from .telegram_sync import telegram_sync_routes
from .telegram_sync_actions import telegram_sync_action_routes
from .telegram_sync_sse import telegram_sync_sse_routes
from .telegram_sync_stream import telegram_sync_stream_routes
from .telemetry_routes import telemetry_routes
from .timers import timer_routes
from .topology import topology_routes
from .trading_webhooks import trading_routes
from .tv_launcher_wallpaper import tv_launcher_wallpaper_routes
from .tv_remote_v1_routes import tv_remote_v1_routes
from .tv_screensaver import tv_screensaver_routes
from .update_engine_api import update_engine_routes
from .voice_gateway import voice_gateway_routes
from .voice_oversight import oversight_routes
from .voice_talker import talker_routes
from .voice_talker_v1 import voice_talker_v1_routes
from .webhooks import webhook_routes
from .webhooks_extra import extra_webhook_routes
from .webrtc_remote import webrtc_remote_routes
from .webrtc_signaling import webrtc_routes
from .wellbeing_routes import wellbeing_routes
from .workflows.scheduler import workflow_scheduler_routes
from .workflows.store import workflow_store_routes

HERMES_WS_PATHS: frozenset[str] = frozenset(
    {
        "/api/v1/sync/ws",
        "/api/v1/mobile/link",
        "/api/v1/relay/ws",
        "/api/voice/live",
        "/api/ws/updates",
    }
)

HERMES_ROUTE_TABLES: tuple[web.RouteTableDef, ...] = (
    routes,
    jobs_routes,
    scrum_routes,
    scrum_webhook_routes,
    runner_routes,
    paseo_routes,
    company_routes,
    conductor_routes,
    mobile_routes,
    mobile_media_routes,
    update_routes,
    update_engine_routes,
    notification_router_routes,
    notification_routes,
    notification_mesh_routes,
    notification_source_routes,
    app_categories_routes,
    wellbeing_routes,
    surface_deliver_routes,
    device_settings_routes,
    dnd_routes,
    telegram_sync_sse_routes,
    telegram_sync_action_routes,
    telegram_sync_routes,
    telegram_sync_stream_routes,
    automation_routes,
    connector_routes,
    workflow_store_routes,
    workflow_scheduler_routes,
    webrtc_remote_routes,
    timer_routes,
    assistant_context_routes,
    smarthome_routes,
    tv_screensaver_routes,
    tv_launcher_wallpaper_routes,
    teams_routes,
    voice_routes,
    voice_gateway_routes,
    oversight_routes,
    talker_routes,
    savings_boundary_routes,
    persona_routes,
    personalization_routes,
    newsletter_routes,
    news_routes,
    news_reader_routes,
    webhook_routes,
    extra_webhook_routes,
    seerr_routes,
    receipt_routes,
    governance_routes,
    memory_routes,
    launcher_insights_routes,
    shorts_vector_routes,
    taste_vector_routes,
    search_vector_routes,
    guard_routes,
    webrtc_routes,
    trading_routes,
    topology_routes,
    omni_hud_routes,
    endpoints_routes,
    instance_routes,
    pairing_routes,
    live_sync_routes,
    pwa_routes,
    interactive_routes,
    hmas_routes,
    agora_routes,
    a2a_routes,
    agy_routes,
    agy_sessions_routes,
    relay_routes,
    autopilot_routes,
    self_test_routes,
    telemetry_routes,
    pages_routes,
    template_routes,
    routine_routes,
    routine_studio_routes,
    api_v1_routes,
    openwiki_routes,
    sync_commands_routes,
    tv_remote_v1_routes,
    voice_talker_v1_routes,
    ha_exec_routes,
    hermes_mcp_routes,
    finance_routes,
    finance_market_routes,
    media_backdrop_routes,
    media_converter_routes,
    media_gateway_routes,
    media_sync_routes,
    account_routes,
)


CORE_PLATFORM_ROUTE_TABLES: frozenset[web.RouteTableDef] = frozenset(
    {
        instance_routes,
        update_routes,
        update_engine_routes,
        wellbeing_routes,
        smarthome_routes,
        routine_routes,
        routine_studio_routes,
        device_settings_routes,
        dnd_routes,
        app_categories_routes,
        pairing_routes,
        tv_remote_v1_routes,
        tv_screensaver_routes,
        tv_launcher_wallpaper_routes,
        shorts_vector_routes,
        taste_vector_routes,
        search_vector_routes,
        media_backdrop_routes,
        media_converter_routes,
        media_gateway_routes,
        media_sync_routes,
        account_routes,
    }
)

FINANCE_ROUTE_TABLES: frozenset[web.RouteTableDef] = frozenset(
    {
        finance_routes,
        finance_market_routes,
        trading_routes,
    }
)

WEBHOOK_ROUTE_TABLES: frozenset[web.RouteTableDef] = frozenset(
    {
        webhook_routes,
        extra_webhook_routes,
    }
)

CALLS_ROUTE_TABLES: frozenset[web.RouteTableDef] = frozenset(
    {
        webrtc_routes,
    }
)


def _subflag_guard(flag: str, base_guard: Any) -> Any:
    def _guard() -> dict[str, Any] | tuple[dict[str, Any], int] | None:
        from server.config import get_feature_flags

        if not get_feature_flags().get(flag, False):
            return {"ok": False, "enabled": False, "error": f"{flag} disabled", "feature": flag}, 503
        return base_guard() if base_guard is not None else None

    return _guard


def register_hermes_routes_on_fastapi(
    router: Any,
    *,
    explicit_routes: tuple[tuple[str, str, Any], ...],
    middlewares: tuple[Any, ...],
    app_state: dict[str, Any],
    feature_guard: Any = None,
) -> None:
    """Mount all Hermes Hub API/WS routes directly onto a FastAPI APIRouter via ASGI bridge."""
    from server.common.aiohttp_bridge import mount_aiohttp_handler, mount_route_table

    from .exclusive_apps_mesh import handle_list_exclusive_apps, handle_register_exclusive_apps

    for method, path, handler in explicit_routes:
        mount_aiohttp_handler(
            router,
            method,
            path,
            handler,
            app_state=app_state,
            middlewares=middlewares,
            is_ws=path in HERMES_WS_PATHS,
            feature_guard=feature_guard,
        )
    finance_guard = _subflag_guard("finance", feature_guard)
    webhook_guard = _subflag_guard("webhooks", feature_guard)
    calls_guard = _subflag_guard("calls", feature_guard)
    for table in HERMES_ROUTE_TABLES:
        if table in CORE_PLATFORM_ROUTE_TABLES:
            table_guard = None
        elif table in FINANCE_ROUTE_TABLES:
            table_guard = finance_guard
        elif table in WEBHOOK_ROUTE_TABLES:
            table_guard = webhook_guard
        elif table in CALLS_ROUTE_TABLES:
            table_guard = calls_guard
        else:
            table_guard = feature_guard
        if table is voice_routes or table is api_v1_routes:
            prefix = "/api/calls/" if table is voice_routes else "/api/v1/finance/"
            sub_guard = calls_guard if table is voice_routes else finance_guard
            for item in table:
                if not isinstance(item, web.RouteDef):
                    continue
                route_guard = sub_guard if item.path.startswith(prefix) else table_guard
                mount_aiohttp_handler(
                    router,
                    item.method.upper(),
                    item.path,
                    item.handler,
                    app_state=app_state,
                    middlewares=middlewares,
                    is_ws=item.path in HERMES_WS_PATHS,
                    feature_guard=route_guard,
                )
            continue
        mount_route_table(
            router,
            table,
            app_state=app_state,
            middlewares=middlewares,
            ws_paths=HERMES_WS_PATHS,
            feature_guard=table_guard,
        )
    mount_aiohttp_handler(
        router,
        "POST",
        "/api/v1/mesh/exclusive-apps",
        handle_register_exclusive_apps,
        app_state=app_state,
        middlewares=middlewares,
        feature_guard=feature_guard,
    )
    mount_aiohttp_handler(
        router,
        "GET",
        "/api/v1/mesh/exclusive-apps",
        handle_list_exclusive_apps,
        app_state=app_state,
        middlewares=middlewares,
        feature_guard=feature_guard,
    )

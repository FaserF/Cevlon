"""Seed preferences, SQLite/PostgreSQL schema setup, and synergy rules for HMAS memory engine."""

from __future__ import annotations

from typing import Any

DEFAULT_SEED_PREFERENCES: tuple[tuple[str, str, str, str, float], ...] = (
    (
        "finance_trading",
        "portfolio_mentor_signals",
        "Correlate configured portfolio watchlist and market signals with risk guardrails before trade recommendations.",
        "system_seed",
        0.98,
    ),
    (
        "mobility_commute",
        "transit_commute_buffer",
        "Correlate configured public transit delays with weather rain probability and calendar appointments; alert 15m earlier on delay/rain.",
        "system_seed",
        0.95,
    ),
    (
        "lifestyle_culinary",
        "chefkoch_grocery_deal_match",
        "Cross-match ha-chefkoch daily recipes (including vegan options) with active offers from ha-aldi, ha-edeka, ha-lidl, ha-grocery-deals, and ha-foodsharing.",
        "system_seed",
        0.92,
    ),
    (
        "compute_devices",
        "gaming_pc_selective_wake",
        "Keep desktop-node (RTX 3060) powered off by default; use Dell Worker (auto-WoL) or Oracle VM / AGY Fleet first, and require Telegram confirmation before waking desktop-node.",
        "system_seed",
        0.99,
    ),
    (
        "comms_mail",
        "autonomous_draft_confirm_send",
        "Autonomously triage M365, Gmail, and Yahoo inboxes, archive noise, and prepare context-aware reply drafts, but always require 1-tap Telegram confirmation before sending.",
        "system_seed",
        0.99,
    ),
)

CORE_CONSTITUTION = (
    "CORE CONSTITUTION:\n"
    "1. Owner & Chairman of the Board is Cevlon Contributors (@FaserF).\n"
    "2. Never commit secrets, passwords, or tokens to repository code.\n"
    "3. Production deployments and destructive commands require explicit HITL authorization.\n"
    "4. Language default is strictly English (EN).\n"
    "5. Respect strict budget limits and out-of-band Watchdog audits at all times."
)

PG_SCHEMA_SQL = """
CREATE EXTENSION IF NOT EXISTS vector;
CREATE TABLE IF NOT EXISTS semantic_preferences (
    id SERIAL PRIMARY KEY,
    category TEXT,
    key TEXT UNIQUE,
    value TEXT,
    source TEXT,
    confidence DOUBLE PRECISION,
    updated_at DOUBLE PRECISION,
    valid_from TIMESTAMPTZ DEFAULT NOW(),
    valid_until TIMESTAMPTZ
);
ALTER TABLE semantic_preferences ADD COLUMN IF NOT EXISTS valid_from TIMESTAMPTZ DEFAULT NOW();
ALTER TABLE semantic_preferences ADD COLUMN IF NOT EXISTS valid_until TIMESTAMPTZ;
CREATE TABLE IF NOT EXISTS rag_chunks (
    chunk_id TEXT PRIMARY KEY,
    source_type TEXT NOT NULL DEFAULT 'general',
    source_id TEXT NOT NULL DEFAULT '',
    title TEXT NOT NULL DEFAULT '',
    content TEXT NOT NULL DEFAULT '',
    metadata_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    embedding vector(384),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    valid_from TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    valid_until TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS idx_rag_chunks_hnsw ON rag_chunks USING hnsw (embedding vector_cosine_ops);
CREATE TABLE IF NOT EXISTS telegram_messages_log (
    message_id TEXT PRIMARY KEY,
    thread_id TEXT NOT NULL DEFAULT '',
    sender TEXT NOT NULL DEFAULT '',
    text TEXT NOT NULL DEFAULT '',
    date_iso TEXT NOT NULL DEFAULT '',
    epoch DOUBLE PRECISION NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_telegram_messages_log_thread_epoch ON telegram_messages_log (thread_id, epoch DESC);
CREATE TABLE IF NOT EXISTS episodic_logs (
    id SERIAL PRIMARY KEY,
    task_id TEXT,
    approach TEXT,
    outcome TEXT,
    human_feedback TEXT,
    lessons_learned TEXT,
    timestamp DOUBLE PRECISION
);
CREATE TABLE IF NOT EXISTS habit_patterns (
    id SERIAL PRIMARY KEY,
    domain TEXT,
    action TEXT,
    hour INTEGER,
    weekday INTEGER,
    occurrences INTEGER DEFAULT 1,
    metadata_json TEXT,
    last_seen DOUBLE PRECISION,
    UNIQUE(domain, action, hour, weekday)
);
"""

SQLITE_SCHEMA_STATEMENTS = (
    """
    CREATE TABLE IF NOT EXISTS semantic_preferences (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        category TEXT,
        key TEXT UNIQUE,
        value TEXT,
        source TEXT,
        confidence REAL,
        updated_at REAL
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS episodic_logs (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        task_id TEXT,
        approach TEXT,
        outcome TEXT,
        human_feedback TEXT,
        lessons_learned TEXT,
        timestamp REAL
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS habit_patterns (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        domain TEXT,
        action TEXT,
        hour INTEGER,
        weekday INTEGER,
        occurrences INTEGER DEFAULT 1,
        metadata_json TEXT,
        last_seen REAL,
        UNIQUE(domain, action, hour, weekday)
    )
    """,
)


def default_time_habit_predictions(h: int, w: int) -> list[dict[str, Any]]:
    """Return baseline time-of-day habit predictions for Owner."""
    if 6 <= h <= 9 and w < 5:
        return [
            {
                "domain": "mobility_commute",
                "action": "Morning Commute Check + Weather Forecast + Calendar Briefing",
                "hour": h,
                "weekday": w,
                "occurrences": 20,
                "confidence": 0.94,
            }
        ]
    if 16 <= h <= 19:
        return [
            {
                "domain": "lifestyle_evening",
                "action": "Return Commute + Recipe Ideas matched with Local Grocery Deals + Kitchen Prep",
                "hour": h,
                "weekday": w,
                "occurrences": 15,
                "confidence": 0.91,
            }
        ]
    if 20 <= h <= 23:
        return [
            {
                "domain": "leisure_and_wealth",
                "action": "Evening Media / Workstation Session + Market Close & Portfolio Sync",
                "hour": h,
                "weekday": w,
                "occurrences": 18,
                "confidence": 0.92,
            }
        ]
    return []


def build_cross_domain_synergies(live_context: dict[str, Any] | None = None) -> list[dict[str, Any]]:
    """Correlate events across multiple interfaces (HA, FinTS/ING, Mail, Calendar, GitHub)."""
    ctx = live_context or {}
    synergies: list[dict[str, Any]] = [
        {
            "id": "synergy_fints_mentor_quant",
            "domains": [
                "ha-finanzfluss (FinTS ING)",
                "pgvector (trading_vector_memory)",
                "SentinelTrader (Alpaca/T212)",
            ],
            "mechanism": "Father's ING Direkt-Depot trades & holdings are vectorized (1.35x weight) and automatically boost/dampen FinRobot & SentinelTrader signals.",
            "active": True,
        },
        {
            "id": "synergy_commute_calendar_weather",
            "domains": [
                "transit_sensor",
                "weather",
                "calendar",
                "notifications",
            ],
            "mechanism": "Correlates first calendar appointment with live transit delay and weather forecast to dynamically shift departure alerts.",
            "active": True,
        },
        {
            "id": "synergy_culinary_deals_appliances",
            "domains": ["ha-chefkoch", "ha-aldi / ha-edeka / ha-lidl / ha-foodsharing", "Airfryer & Rice Cooker"],
            "mechanism": "Matches daily Chefkoch recipes with discounted supermarket ingredients and monitors smart kitchen appliance timers.",
            "active": True,
        },
        {
            "id": "synergy_energy_appliances_presence",
            "domains": ["power_meter", "appliance_sensors", "parcel_tracker", "presence"],
            "mechanism": "Tracks real-time house wattage, appliance completion times, and parcel arrivals relative to home presence.",
            "active": True,
        },
        {
            "id": "synergy_mail_paperless_finance",
            "domains": ["M365 / Gmail / Yahoo", "Paperless-ngx", "Financial Context Engine"],
            "mechanism": "Extracts invoices, tax documents, and broker statements from mail/Paperless and updates liquidity guardrails and reply drafts.",
            "active": True,
        },
    ]
    if ctx.get("pc_power"):
        synergies.append(
            {
                "id": "synergy_rtx3060_active_offload",
                "domains": ["desktop-node (RTX 3060)", "Windows-MCP", "Vector / QLoRA Trainer"],
                "mechanism": "While desktop-node is online, background BelowNormal GPU tasks and local UIA automation are available.",
                "active": True,
            }
        )
    return synergies

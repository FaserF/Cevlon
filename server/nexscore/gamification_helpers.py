# SPDX-License-Identifier: GPL-3.0-only
"""Pure helper calculations for NexScore gamification (XP breakdown, daily quests)."""

from __future__ import annotations

import hashlib
from datetime import datetime
from typing import Any

from .gamification_catalog import (
    BOARD_GAME_IDS,
    DAILY_QUEST_TEMPLATES,
    DIGITAL_GAME_IDS,
    PARTY_GAME_IDS,
    SCOREBOARD_GAME_IDS,
    SUDOKU_GAME_IDS,
)
from .gamification_views import now_utc

SUDOKU_BASE_XP: dict[str, int] = {
    "easy": 35,
    "mini": 35,
    "medium": 60,
    "hard": 95,
    "killer": 120,
    "expert": 150,
}
PLACEMENT_BONUS: dict[int, int] = {1: 60, 2: 30, 3: 15}


def game_category(game_id: str) -> str:
    """Map a NexScore game identifier to its gamification category."""
    gid = game_id.strip().lower()
    if gid in PARTY_GAME_IDS:
        return "party"
    if gid in SUDOKU_GAME_IDS or gid.startswith("sudoku"):
        return "sudoku"
    if gid in BOARD_GAME_IDS:
        return "board"
    if gid in DIGITAL_GAME_IDS:
        return "digital"
    if gid in SCOREBOARD_GAME_IDS:
        return "scoreboard"
    return "generic"


def compute_session_xp_breakdown(
    *,
    game_id: str,
    rank: int | None,
    won: bool,
    player_count: int,
    play_streak: int,
    win_streak: int,
    difficulty: str | None = None,
) -> dict[str, Any]:
    """Compute deterministic XP breakdown for a single participant."""
    category = game_category(game_id)
    if category == "party":
        base_xp = 30
    elif category == "sudoku":
        base_xp = SUDOKU_BASE_XP.get(str(difficulty or "medium").strip().lower(), 60)
    else:
        base_xp = 40

    resolved_rank = 1 if (rank is None and won) else rank
    placement_bonus = PLACEMENT_BONUS.get(resolved_rank, 0) if resolved_rank else 0
    multiplayer_scale = 1.30 if player_count >= 4 else (1.15 if player_count >= 2 else 1.0)
    streak_mult = 1.0 + min(0.5, max(0, play_streak - 1) * 0.05)
    win_streak_bonus = 10 * min(5, max(0, win_streak - 1)) if won and win_streak >= 2 else 0
    total = round((base_xp + placement_bonus) * multiplayer_scale * streak_mult) + win_streak_bonus
    return {
        "category": category,
        "base_xp": base_xp,
        "placement_bonus": placement_bonus,
        "multiplayer_scale": multiplayer_scale,
        "play_streak_multiplier": round(streak_mult, 2),
        "win_streak_bonus": win_streak_bonus,
        "total_xp": total,
    }


def generate_daily_quests(
    player_id: str,
    profile: dict[str, Any],
    *,
    now: datetime | None = None,
) -> list[dict[str, Any]]:
    """Generate 2 deterministic MD5-seeded daily quests avoiding yesterday's IDs."""
    today_str = now_utc(now).strftime("%Y-%m-%d")
    dq = dict(profile.get("daily_quests") or {})
    by_id = {q["id"]: q for q in DAILY_QUEST_TEMPLATES}
    if dq.get("date") == today_str and isinstance(dq.get("ids"), list) and len(dq["ids"]) == 2:
        existing = [by_id[qid] for qid in dq["ids"] if qid in by_id]
        if len(existing) == 2:
            return existing

    previous_ids = set(dq.get("ids") or dq.get("previous_ids") or [])
    candidates = [q for q in DAILY_QUEST_TEMPLATES if q["id"] not in previous_ids]
    if len(candidates) < 2:
        candidates = list(DAILY_QUEST_TEMPLATES)

    seed = int(hashlib.md5(f"{player_id}:{today_str}".encode(), usedforsecurity=False).hexdigest(), 16)
    q1 = candidates[seed % len(candidates)]
    remaining = [q for q in candidates if q["id"] != q1["id"]]
    q2 = remaining[(seed // len(candidates)) % len(remaining)]
    dq.update(
        {
            "previous_ids": list(previous_ids),
            "date": today_str,
            "ids": [q1["id"], q2["id"]],
            "completed": [],
            "progress": {},
        }
    )
    profile["daily_quests"] = dq
    return [q1, q2]

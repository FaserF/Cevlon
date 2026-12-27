# SPDX-License-Identifier: GPL-3.0-only
"""Catalog of NexScore achievements, daily quests, titles, and avatar frames."""

from __future__ import annotations

from dataclasses import dataclass
from typing import Any

from .gamification_data import (  # noqa: F401
    AVATAR_FRAMES,
    BOARD_GAME_IDS,
    BOARD_GAMES,
    DAILY_QUEST_TEMPLATES,
    DIGITAL_GAME_IDS,
    DIGITAL_GAMES,
    LEGACY_DIGITAL_ALIASES,
    PARTY_DECK_GAMES,
    PARTY_GAME_IDS,
    SCOREBOARD_GAME_IDS,
    SCOREBOARD_GAMES,
    SUDOKU_GAME_IDS,
    SUDOKU_VARIANTS,
    UNLOCKABLE_TITLES,
)

_ROMANS: tuple[str, ...] = ("I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X")


def roman_numeral(index: int) -> str:
    """Return Roman numeral for 1..10, falling back to decimal string."""
    if 1 <= index <= len(_ROMANS):
        return _ROMANS[index - 1]
    return str(index)


def _difficulty_for_tier(tier_idx: int, total_tiers: int) -> tuple[str, str, int]:
    ratio = tier_idx / max(1, total_tiers)
    if ratio <= 0.3:
        return "Easy", "Easy", 100 + (tier_idx - 1) * 50
    if ratio <= 0.6:
        return "Medium", "Medium", 200 + (tier_idx - 1) * 75
    if ratio < 1.0:
        return "Hard", "Hard", 350 + (tier_idx - 1) * 100
    return "Legendary", "Legendary", 600 + total_tiers * 100


@dataclass(frozen=True)
class AchievementDef:
    """Immutable definition of a NexScore achievement."""

    id: str
    title: str
    description: str
    category: str
    difficulty: str
    rarity: str
    exp_reward: int
    threshold: int | None = None
    stat_key: str | None = None
    game_id: str | None = None
    secret: bool = False

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": self.id,
            "title": self.title,
            "description": self.description,
            "category": self.category,
            "difficulty": self.difficulty,
            "rarity": self.rarity,
            "exp_reward": self.exp_reward,
            "threshold": self.threshold,
            "stat_key": self.stat_key,
            "game_id": self.game_id,
            "secret": self.secret,
        }


def build_achievement_registry() -> dict[str, AchievementDef]:
    """Build the full NexScore achievement registry across global, per-game, Sudoku, and specials."""
    registry: dict[str, AchievementDef] = {}

    def _add(ach: AchievementDef) -> None:
        registry[ach.id] = ach

    # 1. Global tiered achievements (I..X / I..V)
    global_configs: tuple[dict[str, Any], ...] = (
        {
            "stat_key": "games_played",
            "base_id": "games_played",
            "title": "Tabletop Voyager",
            "desc": "Complete {t} recorded game sessions.",
            "category": "Global",
            "thresholds": (1, 5, 10, 25, 50, 100, 200, 350, 500, 1000),
        },
        {
            "stat_key": "wins",
            "base_id": "wins",
            "title": "Victory Collector",
            "desc": "Win {t} recorded game sessions.",
            "category": "Global",
            "thresholds": (1, 3, 10, 25, 50, 100, 175, 250, 400, 750),
        },
        {
            "stat_key": "win_streak_best",
            "base_id": "win_streak",
            "title": "Hot Hand",
            "desc": "Reach a win streak of {t}.",
            "category": "Streaks",
            "thresholds": (2, 3, 5, 8, 12),
        },
        {
            "stat_key": "play_streak_best",
            "base_id": "play_streak",
            "title": "Consistent Player",
            "desc": "Maintain a play streak of {t} days.",
            "category": "Streaks",
            "thresholds": (2, 5, 7, 14, 30),
        },
        {
            "stat_key": "rooms_played",
            "base_id": "rooms_played",
            "title": "Hub Traveler",
            "desc": "Play in {t} Hub multiplayer rooms.",
            "category": "Multiplayer",
            "thresholds": (1, 5, 15, 30, 75),
        },
        {
            "stat_key": "rooms_hosted",
            "base_id": "rooms_hosted",
            "title": "Game Night Host",
            "desc": "Host {t} Hub multiplayer rooms.",
            "category": "Multiplayer",
            "thresholds": (1, 5, 15, 30, 75),
        },
        {
            "stat_key": "distinct_games",
            "base_id": "distinct_games",
            "title": "All-Rounder",
            "desc": "Play {t} distinct NexScore games.",
            "category": "Exploration",
            "thresholds": (3, 5, 10, 15, 20),
        },
        {
            "stat_key": "quests_completed",
            "base_id": "quests_completed",
            "title": "Daily Achiever",
            "desc": "Complete {t} daily quests.",
            "category": "Quests",
            "thresholds": (1, 5, 15, 35, 75),
        },
    )
    for cfg in global_configs:
        thresholds: tuple[int, ...] = cfg["thresholds"]
        for idx, th in enumerate(thresholds, start=1):
            difficulty, rarity, reward = _difficulty_for_tier(idx, len(thresholds))
            _add(
                AchievementDef(
                    id=f"{cfg['base_id']}_{idx}",
                    title=f"{cfg['title']} {roman_numeral(idx)}",
                    description=cfg["desc"].format(t=th),
                    category=cfg["category"],
                    difficulty=difficulty,
                    rarity=rarity,
                    exp_reward=reward,
                    threshold=th,
                    stat_key=cfg["stat_key"],
                )
            )

    # 2. Scoreboards (11)
    for gid, label in SCOREBOARD_GAMES:
        _add(
            AchievementDef(
                id=f"sb_{gid}_play",
                title=f"{label} Debut",
                description=f"Finish a {label} scoreboard match.",
                category="Scoreboards",
                difficulty="Easy",
                rarity="Easy",
                exp_reward=100,
                threshold=1,
                stat_key=f"game_{gid}_played",
                game_id=gid,
            )
        )
        _add(
            AchievementDef(
                id=f"sb_{gid}_win5",
                title=f"{label} Champion",
                description=f"Win 5 {label} matches.",
                category="Scoreboards",
                difficulty="Hard",
                rarity="Hard",
                exp_reward=300,
                threshold=5,
                stat_key=f"game_{gid}_wins",
                game_id=gid,
            )
        )

    # 3. Digital card/dice games (7)
    for gid, label in DIGITAL_GAMES:
        _add(
            AchievementDef(
                id=f"dg_{gid}_play",
                title=f"{label} Contender",
                description=f"Complete a {label} session.",
                category="Digital",
                difficulty="Easy",
                rarity="Easy",
                exp_reward=100,
                threshold=1,
                stat_key=f"game_{gid}_played",
                game_id=gid,
            )
        )
        _add(
            AchievementDef(
                id=f"dg_{gid}_win5",
                title=f"{label} Shark",
                description=f"Win 5 {label} sessions.",
                category="Digital",
                difficulty="Hard",
                rarity="Hard",
                exp_reward=320,
                threshold=5,
                stat_key=f"game_{gid}_wins",
                game_id=gid,
            )
        )

    # 3b. Couch board games (4)
    for gid, label in BOARD_GAMES:
        _add(
            AchievementDef(
                id=f"bg_{gid}_play",
                title=f"{label} Challenger",
                description=f"Finish a {label} match.",
                category="Board Games",
                difficulty="Easy",
                rarity="Easy",
                exp_reward=100,
                threshold=1,
                stat_key=f"game_{gid}_played",
                game_id=gid,
            )
        )
        _add(
            AchievementDef(
                id=f"bg_{gid}_win5",
                title=f"{label} Tactician",
                description=f"Win 5 {label} matches.",
                category="Board Games",
                difficulty="Hard",
                rarity="Hard",
                exp_reward=320,
                threshold=5,
                stat_key=f"game_{gid}_wins",
                game_id=gid,
            )
        )

    # 4. Party decks (4)
    for gid, label in PARTY_DECK_GAMES:
        _add(
            AchievementDef(
                id=f"pd_{gid}_play",
                title=f"{label} Icebreaker",
                description=f"Play a {label} party deck session.",
                category="Party Decks",
                difficulty="Easy",
                rarity="Easy",
                exp_reward=90,
                threshold=1,
                stat_key=f"game_{gid}_played",
                game_id=gid,
            )
        )
        _add(
            AchievementDef(
                id=f"pd_{gid}_host5",
                title=f"{label} Life of the Party",
                description=f"Complete 5 {label} sessions.",
                category="Party Decks",
                difficulty="Medium",
                rarity="Medium",
                exp_reward=220,
                threshold=5,
                stat_key=f"game_{gid}_played",
                game_id=gid,
            )
        )

    # 5. Sudoku (4 variants + daily streak + no-mistake expert + time attack)
    for gid, label in SUDOKU_VARIANTS:
        _add(
            AchievementDef(
                id=f"{gid}_solve",
                title=f"{label} Solver",
                description=f"Solve a {label} puzzle.",
                category="Sudoku",
                difficulty="Easy",
                rarity="Easy",
                exp_reward=120,
                threshold=1,
                stat_key=f"game_{gid}_wins",
                game_id=gid,
            )
        )
    _add(
        AchievementDef(
            id="sudoku_daily_streak_7",
            title="Weekly Grid",
            description="Reach a 7-day Sudoku daily streak.",
            category="Sudoku",
            difficulty="Hard",
            rarity="Hard",
            exp_reward=400,
            threshold=7,
            stat_key="sudoku_daily_streak_best",
            game_id="sudoku",
        )
    )
    _add(
        AchievementDef(
            id="sudoku_daily_streak_30",
            title="Monthly Grid Master",
            description="Reach a 30-day Sudoku daily streak.",
            category="Sudoku",
            difficulty="Legendary",
            rarity="Legendary",
            exp_reward=1200,
            threshold=30,
            stat_key="sudoku_daily_streak_best",
            game_id="sudoku",
        )
    )
    _add(
        AchievementDef(
            id="sudoku_expert_flawless",
            title="Flawless Expert",
            description="Solve an Expert Sudoku with zero mistakes.",
            category="Sudoku",
            difficulty="Legendary",
            rarity="Legendary",
            exp_reward=800,
            game_id="sudoku",
        )
    )
    _add(
        AchievementDef(
            id="sudoku_time_attack",
            title="Time Attack Sprinter",
            description="Beat Sudoku Time Attack under 3 minutes.",
            category="Sudoku",
            difficulty="Hard",
            rarity="Hard",
            exp_reward=450,
            game_id="sudoku",
        )
    )

    # 6. Special & Easter-egg achievements
    _add(
        AchievementDef(
            id="night_owl",
            title="Night Owl",
            description="Finish a session between 00:00 and 04:00.",
            category="Special",
            difficulty="Medium",
            rarity="Medium",
            exp_reward=250,
            secret=True,
        )
    )
    _add(
        AchievementDef(
            id="early_bird",
            title="Early Bird",
            description="Finish a session between 05:00 and 07:00.",
            category="Special",
            difficulty="Medium",
            rarity="Medium",
            exp_reward=250,
            secret=True,
        )
    )
    _add(
        AchievementDef(
            id="comeback_kid",
            title="Comeback Kid",
            description="Win a match after trailing behind.",
            category="Special",
            difficulty="Hard",
            rarity="Hard",
            exp_reward=350,
            secret=True,
        )
    )
    _add(
        AchievementDef(
            id="full_house",
            title="Full House",
            description="Complete a session with 6 or more players.",
            category="Special",
            difficulty="Medium",
            rarity="Medium",
            exp_reward=300,
        )
    )
    _add(
        AchievementDef(
            id="cross_platform",
            title="Cross-Platform Crew",
            description="Play a room spanning multiple device platforms.",
            category="Special",
            difficulty="Hard",
            rarity="Hard",
            exp_reward=350,
        )
    )
    _add(
        AchievementDef(
            id="max_level_reach",
            title="Legend of NexScore",
            description="Reach Level 25 or higher.",
            category="Special",
            difficulty="Legendary",
            rarity="Legendary",
            exp_reward=1500,
        )
    )

    return registry


def get_total_available_exp(registry: dict[str, AchievementDef]) -> int:
    """Return total EXP grantable from all registered achievements."""
    return sum(ach.exp_reward for ach in registry.values())


def _is_unlocked(spec: dict[str, Any], level: int, unlocked_ids: set[str], stats: dict[str, Any]) -> bool:
    if "min_level" in spec:
        return level >= int(spec["min_level"])
    if "achievement_id" in spec:
        return str(spec["achievement_id"]) in unlocked_ids
    if "stat_key" in spec and "min_value" in spec:
        return int(stats.get(str(spec["stat_key"]), 0) or 0) >= int(spec["min_value"])
    return False


def compute_unlocked_titles(level: int, unlocked_ids: set[str], stats: dict[str, Any]) -> list[dict[str, Any]]:
    """Return all unlocked title entries for the given player state."""
    return [dict(spec) for spec in UNLOCKABLE_TITLES if _is_unlocked(spec, level, unlocked_ids, stats)]


def compute_unlocked_frames(level: int, unlocked_ids: set[str], stats: dict[str, Any]) -> list[dict[str, Any]]:
    """Return all unlocked avatar frame entries for the given player state."""
    return [dict(spec) for spec in AVATAR_FRAMES if _is_unlocked(spec, level, unlocked_ids, stats)]

# SPDX-License-Identifier: GPL-3.0-only
"""Static catalog tables for NexScore games, quests, titles, and avatar frames."""

from __future__ import annotations

from typing import Any

SCOREBOARD_GAMES: tuple[tuple[str, str], ...] = (
    ("volleyball", "Volleyball"),
    ("volleyball_beach", "Beach Volleyball"),
    ("doppelkopf", "Doppelkopf"),
    ("skat", "Skat"),
    ("schafkopf", "Schafkopf"),
    ("wizard", "Wizard"),
    ("uno", "UNO"),
    ("kniffel", "Kniffel"),
    ("phase10", "Phase 10"),
    ("romme", "Rommé"),
    ("darts", "Darts"),
    ("qwixx", "Qwixx"),
    ("skyjo", "Skyjo"),
)

DIGITAL_GAMES: tuple[tuple[str, str], ...] = (
    ("wizard_digital", "Wizard (Digital)"),
    ("qwixx_digital", "Qwixx (Digital)"),
    ("kniffel_digital", "Kniffel (Digital)"),
    ("arschloch_digital", "Arschloch (Digital)"),
    ("phase10_digital", "Phase 10 (Digital)"),
    ("romme_digital", "Rommé (Digital)"),
    ("schafkopf_digital", "Schafkopf (Digital)"),
)

BOARD_GAMES: tuple[tuple[str, str], ...] = (
    ("connect4", "Connect 4"),
    ("checkers", "Checkers"),
    ("reversi", "Reversi"),
    ("ultimate_ttt", "Ultimate Tic-Tac-Toe"),
)

LEGACY_DIGITAL_ALIASES: frozenset[str] = frozenset(
    {"blackjack", "texas_holdem", "durak", "schwimmen", "mau_mau", "liars_dice", "yatzy_digital"}
)

PARTY_DECK_GAMES: tuple[tuple[str, str], ...] = (
    ("sipdeck", "SipDeck"),
    ("buzztap", "BuzzTap"),
    ("wayquest", "WayQuest"),
    ("factquest", "FactQuest"),
)

SUDOKU_VARIANTS: tuple[tuple[str, str], ...] = (
    ("sudoku_classic", "Classic Sudoku"),
    ("sudoku_mini", "Mini Sudoku"),
    ("sudoku_killer", "Killer Sudoku"),
    ("sudoku_coop", "Co-op Sudoku"),
)

PARTY_GAME_IDS: frozenset[str] = frozenset(gid for gid, _ in PARTY_DECK_GAMES)
DIGITAL_GAME_IDS: frozenset[str] = frozenset(gid for gid, _ in DIGITAL_GAMES) | LEGACY_DIGITAL_ALIASES
SCOREBOARD_GAME_IDS: frozenset[str] = frozenset(gid for gid, _ in SCOREBOARD_GAMES)
BOARD_GAME_IDS: frozenset[str] = frozenset(gid for gid, _ in BOARD_GAMES)
SUDOKU_GAME_IDS: frozenset[str] = frozenset({"sudoku", *(gid for gid, _ in SUDOKU_VARIANTS)})

DAILY_QUEST_TEMPLATES: tuple[dict[str, Any], ...] = (
    {
        "id": "q_play_2",
        "title": "Warm-Up Round",
        "description": "Play 2 games today.",
        "target_stat": "games_played",
        "target_value": 2,
        "exp_reward": 60,
    },
    {
        "id": "q_play_4",
        "title": "Game Night Hero",
        "description": "Play 4 games today.",
        "target_stat": "games_played",
        "target_value": 4,
        "exp_reward": 110,
    },
    {
        "id": "q_win_1",
        "title": "First Victory",
        "description": "Win 1 game today.",
        "target_stat": "wins",
        "target_value": 1,
        "exp_reward": 80,
    },
    {
        "id": "q_win_3",
        "title": "Hat Trick",
        "description": "Win 3 games today.",
        "target_stat": "wins",
        "target_value": 3,
        "exp_reward": 160,
    },
    {
        "id": "q_distinct_2",
        "title": "Variety Player",
        "description": "Play 2 different games today.",
        "target_stat": "distinct_games_today",
        "target_value": 2,
        "exp_reward": 90,
    },
    {
        "id": "q_party_1",
        "title": "Party Starter",
        "description": "Finish 1 party deck session today.",
        "target_stat": "party_games",
        "target_value": 1,
        "exp_reward": 70,
    },
    {
        "id": "q_party_2",
        "title": "Deck Master",
        "description": "Finish 2 party deck sessions today.",
        "target_stat": "party_games",
        "target_value": 2,
        "exp_reward": 120,
    },
    {
        "id": "q_digital_1",
        "title": "Card Shark",
        "description": "Play 1 digital card/dice game today.",
        "target_stat": "digital_games",
        "target_value": 1,
        "exp_reward": 70,
    },
    {
        "id": "q_digital_2",
        "title": "Table Regular",
        "description": "Play 2 digital card/dice games today.",
        "target_stat": "digital_games",
        "target_value": 2,
        "exp_reward": 125,
    },
    {
        "id": "q_scoreboard_1",
        "title": "Scorekeeper",
        "description": "Log 1 scoreboard match today.",
        "target_stat": "scoreboard_games",
        "target_value": 1,
        "exp_reward": 75,
    },
    {
        "id": "q_sudoku_1",
        "title": "Puzzle Break",
        "description": "Solve 1 Sudoku puzzle today.",
        "target_stat": "sudoku_solved",
        "target_value": 1,
        "exp_reward": 85,
    },
    {
        "id": "q_room_play_1",
        "title": "Connected Play",
        "description": "Play 1 Hub multiplayer room session.",
        "target_stat": "rooms_played",
        "target_value": 1,
        "exp_reward": 90,
    },
    {
        "id": "q_room_host_1",
        "title": "Lobby Captain",
        "description": "Host 1 Hub multiplayer room today.",
        "target_stat": "rooms_hosted",
        "target_value": 1,
        "exp_reward": 100,
    },
    {
        "id": "q_multi_2",
        "title": "Social Night",
        "description": "Complete 2 multiplayer games today.",
        "target_stat": "multiplayer_games",
        "target_value": 2,
        "exp_reward": 105,
    },
)

UNLOCKABLE_TITLES: tuple[dict[str, Any], ...] = (
    {"id": "rookie", "label": "Table Rookie", "rarity": "Easy", "min_level": 1},
    {"id": "challenger", "label": "Game Night Regular", "rarity": "Easy", "min_level": 2},
    {"id": "scorekeeper", "label": "Keeper of Points", "rarity": "Easy", "min_level": 3},
    {"id": "strategist", "label": "Pocket Strategist", "rarity": "Easy", "min_level": 5},
    {"id": "card_tamer", "label": "Card Tamer", "rarity": "Medium", "min_level": 7},
    {"id": "deck_curator", "label": "Deck Curator", "rarity": "Medium", "min_level": 9},
    {"id": "lobby_host", "label": "Lobby Architect", "rarity": "Medium", "min_level": 11},
    {"id": "grandmaster", "label": "Tabletop Tactician", "rarity": "Hard", "min_level": 14},
    {"id": "champion", "label": "House Champion", "rarity": "Hard", "min_level": 18},
    {"id": "apex", "label": "NexScore Legend", "rarity": "Legendary", "min_level": 25},
    {"id": "night_owl", "label": "Midnight Dealer", "rarity": "Medium", "achievement_id": "night_owl"},
    {"id": "early_bird", "label": "Dawn Puzzler", "rarity": "Medium", "achievement_id": "early_bird"},
    {"id": "comeback_kid", "label": "Comeback Artist", "rarity": "Hard", "achievement_id": "comeback_kid"},
    {"id": "full_house", "label": "Full House Host", "rarity": "Medium", "achievement_id": "full_house"},
    {"id": "cross_platform", "label": "Bridge Builder", "rarity": "Hard", "achievement_id": "cross_platform"},
    {
        "id": "sudoku_flawless",
        "label": "Flawless Mind",
        "rarity": "Legendary",
        "achievement_id": "sudoku_expert_flawless",
    },
    {"id": "sudoku_sprinter", "label": "Grid Sprinter", "rarity": "Hard", "achievement_id": "sudoku_time_attack"},
    {"id": "sudoku_devotee", "label": "Daily Solver", "rarity": "Hard", "achievement_id": "sudoku_daily_streak_7"},
    {
        "id": "streak_hunter",
        "label": "Streak Hunter",
        "rarity": "Medium",
        "stat_key": "win_streak_best",
        "min_value": 3,
    },
    {
        "id": "unstoppable",
        "label": "Unstoppable Force",
        "rarity": "Legendary",
        "stat_key": "win_streak_best",
        "min_value": 8,
    },
    {"id": "veteran", "label": "Centurion", "rarity": "Hard", "stat_key": "games_played", "min_value": 100},
    {"id": "social_spark", "label": "Party Spark", "rarity": "Easy", "stat_key": "party_games", "min_value": 5},
    {
        "id": "quest_runner",
        "label": "Quest Runner",
        "rarity": "Medium",
        "stat_key": "quests_completed",
        "min_value": 10,
    },
    {"id": "host_pro", "label": "Master Host", "rarity": "Hard", "stat_key": "rooms_hosted", "min_value": 15},
)

AVATAR_FRAMES: tuple[dict[str, Any], ...] = (
    {"id": "classic", "label": "Classic Slate", "rarity": "Easy", "min_level": 1},
    {"id": "cobalt", "label": "Cobalt Ring", "rarity": "Easy", "min_level": 2},
    {"id": "emerald", "label": "Emerald Felt", "rarity": "Easy", "min_level": 4},
    {"id": "amber", "label": "Amber Dice", "rarity": "Medium", "min_level": 6},
    {"id": "violet", "label": "Nebula Pulse", "rarity": "Medium", "min_level": 9},
    {"id": "crimson", "label": "High Roller", "rarity": "Hard", "min_level": 13},
    {"id": "gold", "label": "Champion Gold", "rarity": "Hard", "min_level": 17},
    {"id": "obsidian", "label": "Grandmaster Crown", "rarity": "Legendary", "min_level": 24},
    {"id": "midnight", "label": "Midnight Aura", "rarity": "Medium", "achievement_id": "night_owl"},
    {"id": "sunrise", "label": "Sunrise Glow", "rarity": "Medium", "achievement_id": "early_bird"},
    {"id": "matrix", "label": "Grid Perfection", "rarity": "Legendary", "achievement_id": "sudoku_expert_flawless"},
    {"id": "crowd", "label": "Full House Border", "rarity": "Medium", "achievement_id": "full_house"},
)

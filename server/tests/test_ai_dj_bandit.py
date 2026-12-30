# SPDX-License-Identifier: GPL-3.0-only
"""Tests for AI DJ bandit feedback weights."""

from __future__ import annotations

from server.media_hub.ai_music_engine import bandit_bonus, bandit_reward_update, score_and_blend_tracks


def test_bandit_reward_update_shifts_bonus_direction() -> None:
    w: dict[str, dict[str, float]] = {}
    for _ in range(5):
        w = bandit_reward_update(w, "synthwave", 1.0)
        w = bandit_reward_update(w, "polka", 0.0)
    assert bandit_bonus(w, "synthwave") > 0.1
    assert bandit_bonus(w, "polka") < -0.1
    assert bandit_bonus(w, "unknown") == 0.0


def test_score_and_blend_respects_bandit_weights() -> None:
    w = bandit_reward_update({}, "synthwave", 1.0)
    for _ in range(4):
        w = bandit_reward_update(w, "synthwave", 1.0)
        w = bandit_reward_update(w, "jazz", 0.0)
    cands = [
        {"title": "A", "artist": "Art1", "genre": "jazz", "mood": "chill", "source": "local"},
        {"title": "B", "artist": "Art2", "genre": "synthwave", "mood": "chill", "source": "local"},
    ]
    ranked = score_and_blend_tracks(cands, {"bandit_weights": w}, limit=2)
    assert ranked[0]["title"] == "B"

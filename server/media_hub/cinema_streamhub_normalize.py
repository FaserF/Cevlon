# SPDX-License-Identifier: GPL-3.0-only
"""Spec v2.1 normalization & deterministic offline fallback for StreamHub EveningFeed."""

from __future__ import annotations

import logging
from typing import Any

from server.hermes_hub.seerr_interceptor import match_subscribed_providers

_LOGGER = logging.getLogger("media_hub.cinema_streamhub.normalize")

CANONICAL_EVENING_PRESETS: tuple[dict[str, Any], ...] = (
    {
        "id": "all",
        "label": "Alle",
        "mediaTypes": ["movie", "series"],
        "animeOnly": False,
        "maxEpisodeRuntimeMin": None,
        "minEpisodeCount": None,
        "minBayesianRating": None,
    },
    {
        "id": "catch_up_new",
        "label": "Neue Folgen",
        "mediaTypes": ["series"],
        "animeOnly": False,
        "maxEpisodeRuntimeMin": None,
        "minEpisodeCount": None,
        "minBayesianRating": None,
    },
    {
        "id": "anime",
        "label": "Anime",
        "mediaTypes": ["movie", "series"],
        "animeOnly": True,
        "maxEpisodeRuntimeMin": None,
        "minEpisodeCount": None,
        "minBayesianRating": None,
    },
    {
        "id": "binge_series",
        "label": "Binge-Serie",
        "mediaTypes": ["series"],
        "animeOnly": False,
        "maxEpisodeRuntimeMin": None,
        "minEpisodeCount": 8,
        "minBayesianRating": None,
    },
    {
        "id": "movie_night",
        "label": "Filmabend",
        "mediaTypes": ["movie"],
        "animeOnly": False,
        "maxEpisodeRuntimeMin": None,
        "minEpisodeCount": None,
        "minBayesianRating": 7.0,
    },
    {
        "id": "hidden_gems",
        "label": "Hidden Gems",
        "mediaTypes": ["movie", "series"],
        "animeOnly": False,
        "maxEpisodeRuntimeMin": None,
        "minEpisodeCount": None,
        "minBayesianRating": 7.2,
    },
    {
        "id": "surprise",
        "label": "Überraschung",
        "mediaTypes": ["movie", "series"],
        "animeOnly": False,
        "maxEpisodeRuntimeMin": None,
        "minEpisodeCount": None,
        "minBayesianRating": None,
    },
)


def normalize_preset(preset: str | None) -> str:
    """Normalize legacy preset IDs (``quick_anime`` -> ``anime``)."""
    key = str(preset or "").strip().lower()
    if key == "quick_anime":
        return "anime"
    return key or "all"


def _pick(obj: dict[str, Any], *keys: str) -> Any:
    for key in keys:
        if key in obj and obj[key] is not None:
            return obj[key]
    return None


def _norm_media_type(raw: Any) -> str:
    val = str(raw or "series").strip().lower()
    return "movie" if val in ("movie", "film") else "series"


def normalize_rec_item(raw: dict[str, Any], *, default_local: bool | None = None) -> dict[str, Any]:
    """Normalize a PascalCase or camelCase recommendation item to Spec v2.1 web/API schema."""
    title = str(_pick(raw, "title", "Title") or "").strip()
    tmdb_id = _pick(raw, "tmdbId", "TmdbId")
    item_id = _pick(raw, "id", "Id", "itemId", "ItemId", "slug", "Slug")
    resolved_id = str(item_id or tmdb_id or title.lower().replace(" ", "-"))
    meta_source = str(_pick(raw, "metadataSource", "MetadataSource") or "streamhub")
    is_local_val = _pick(raw, "isLocalLibrary", "IsLocalLibrary")
    is_local = bool(is_local_val) if is_local_val is not None else (
        default_local if default_local is not None else meta_source.lower() == "local"
    )
    providers_raw = _pick(raw, "streamingProviders", "StreamingProviders") or []
    providers = [str(p).strip() for p in providers_raw if str(p or "").strip()]
    ep_runtime = _pick(
        raw,
        "episodeRuntimeMin",
        "episodeRuntimeMinutes",
        "EpisodeRuntimeMinutes",
        "runtimeMinutes",
        "RuntimeMinutes",
    )
    rating = _pick(raw, "rating", "Rating", "bayesianRating", "BayesianRating")
    bayesian = _pick(raw, "bayesianRating", "BayesianRating")
    if bayesian is None and isinstance(rating, (int, float)):
        bayesian = float(rating)
    match_pct = _pick(raw, "matchPercent", "MatchPercent")
    score = _pick(raw, "score", "Score")
    if score is None and isinstance(match_pct, (int, float)):
        score = round(float(match_pct) / 100.0, 4)
    genres_raw = _pick(raw, "genres", "Genres") or []
    return {
        "id": resolved_id,
        "title": title,
        "mediaType": _norm_media_type(_pick(raw, "mediaType", "MediaType")),
        "score": float(score) if isinstance(score, (int, float)) else 0.0,
        "bayesianRating": float(bayesian) if isinstance(bayesian, (int, float)) else None,
        "matchPercent": int(match_pct) if isinstance(match_pct, (int, float)) else None,
        "streamingProviders": providers,
        "subscribedProviders": match_subscribed_providers(providers),
        "year": _pick(raw, "year", "Year"),
        "genres": [str(g) for g in genres_raw if str(g or "").strip()],
        "isAnime": bool(_pick(raw, "isAnime", "IsAnime") or False),
        "isLocalLibrary": is_local,
        "episodeCount": _pick(raw, "episodeCount", "EpisodeCount"),
        "episodeRuntimeMin": int(ep_runtime) if isinstance(ep_runtime, (int, float)) else None,
        "runtimeMinutes": int(ep_runtime) if isinstance(ep_runtime, (int, float)) else None,
        "posterUrl": _pick(raw, "posterUrl", "PosterUrl"),
        "reason": str(_pick(raw, "reason", "Reason") or ""),
        "tmdbId": int(tmdb_id) if isinstance(tmdb_id, (int, float)) else None,
        "metadataSource": meta_source,
        "libraryName": _pick(raw, "libraryName", "LibraryName"),
    }


def normalize_catchup_item(raw: dict[str, Any]) -> dict[str, Any]:
    """Normalize a StreamHub CatchUpEpisodeItem (PascalCase or camelCase)."""
    latest_season = _pick(raw, "latestSeason", "LatestSeason", "seasonNumber", "SeasonNumber")
    latest_episode = _pick(raw, "latestEpisode", "LatestEpisode", "episodeNumber", "EpisodeNumber")
    latest_added = _pick(raw, "latestAddedUtc", "LatestAddedUtc", "addedAt", "AddedAt", "latestEpisodeUtc", "LatestEpisodeUtc")
    return {
        "seriesId": str(_pick(raw, "seriesId", "SeriesId", "id", "Id") or ""),
        "seriesTitle": str(_pick(raw, "seriesTitle", "SeriesTitle", "title", "Title") or ""),
        "seasonNumber": int(latest_season) if isinstance(latest_season, (int, float)) else 0,
        "episodeNumber": int(latest_episode) if isinstance(latest_episode, (int, float)) else 0,
        "episodeTitle": _pick(raw, "episodeTitle", "EpisodeTitle", "nextEpisodeTitle", "NextEpisodeTitle"),
        "newEpisodeCount": int(_pick(raw, "newEpisodeCount", "NewEpisodeCount") or 0),
        "windowDays": int(_pick(raw, "windowDays", "WindowDays") or 30),
        "isAnime": bool(_pick(raw, "isAnime", "IsAnime") or False),
        "isFavorite": bool(_pick(raw, "isFavorite", "IsFavorite") or False),
        "addedAt": latest_added,
        "posterUrl": _pick(raw, "posterUrl", "PosterUrl"),
        "latestSeason": int(latest_season) if isinstance(latest_season, (int, float)) else None,
        "latestEpisode": int(latest_episode) if isinstance(latest_episode, (int, float)) else None,
        "latestAddedUtc": latest_added,
    }


def _normalize_presets(raw_presets: Any) -> list[dict[str, Any]]:
    if not isinstance(raw_presets, list) or not raw_presets:
        return [dict(p) for p in CANONICAL_EVENING_PRESETS]
    canonical_map = {p["id"]: p for p in CANONICAL_EVENING_PRESETS}
    out: list[dict[str, Any]] = []
    seen: set[str] = set()
    for entry in raw_presets:
        if not isinstance(entry, dict):
            continue
        pid = normalize_preset(_pick(entry, "id", "Id", "key", "Key"))
        if pid in seen:
            continue
        seen.add(pid)
        base = dict(canonical_map.get(pid, {}))
        label = _pick(entry, "label", "Label") or base.get("label") or pid
        out.append(
            {
                "id": pid,
                "label": str(label),
                "mediaTypes": _pick(entry, "mediaTypes", "MediaTypes") or base.get("mediaTypes", ["movie", "series"]),
                "animeOnly": bool(_pick(entry, "animeOnly", "AnimeOnly") if _pick(entry, "animeOnly", "AnimeOnly") is not None else base.get("animeOnly", False)),
                "maxEpisodeRuntimeMin": _pick(entry, "maxEpisodeRuntimeMin", "MaxEpisodeRuntimeMin"),
                "minEpisodeCount": _pick(entry, "minEpisodeCount", "MinEpisodeCount") or base.get("minEpisodeCount"),
                "minBayesianRating": _pick(entry, "minBayesianRating", "MinBayesianRating") or base.get("minBayesianRating"),
            }
        )
    for preset in CANONICAL_EVENING_PRESETS:
        if preset["id"] not in seen:
            out.append(dict(preset))
    return out


def normalize_evening_payload(raw: dict[str, Any], *, preset: str) -> dict[str, Any]:
    """Normalize a StreamHub EveningFeed response while preserving all existing fields."""
    norm_preset = normalize_preset(_pick(raw, "presetId", "PresetId", "activePreset", "ActivePreset") or preset)
    local_raw = _pick(raw, "localLibraryPicks", "LocalLibraryPicks")
    seerr_raw = _pick(raw, "seerrDiscoveryPicks", "SeerrDiscoveryPicks")
    items_raw = _pick(raw, "items", "Items")

    local_picks = (
        [normalize_rec_item(x, default_local=True) for x in local_raw if isinstance(x, dict)]
        if isinstance(local_raw, list)
        else []
    )
    seerr_picks = (
        [normalize_rec_item(x, default_local=False) for x in seerr_raw if isinstance(x, dict)]
        if isinstance(seerr_raw, list)
        else []
    )
    if isinstance(items_raw, list) and items_raw:
        items = [normalize_rec_item(x) for x in items_raw if isinstance(x, dict)]
        if not local_picks:
            local_picks = [it for it in items if it.get("isLocalLibrary") is not False]
        if not seerr_picks:
            seerr_picks = [it for it in items if it.get("isLocalLibrary") is False]
    else:
        items = [*local_picks, *seerr_picks]

    catchup_raw = _pick(raw, "catchUpEpisodes", "CatchUpEpisodes", "catchUpNewEpisodes", "CatchUpNewEpisodes")
    catchup = (
        [normalize_catchup_item(x) for x in catchup_raw if isinstance(x, dict)]
        if isinstance(catchup_raw, list)
        else []
    )
    presets_raw = _pick(raw, "availablePresets", "AvailablePresets", "eveningPresets", "EveningPresets")
    out = dict(raw)
    out.update(
        {
            "configured": bool(raw.get("configured", True)),
            "plugin_available": bool(raw.get("plugin_available", True)),
            "presetId": norm_preset,
            "generatedAt": _pick(raw, "generatedAt", "GeneratedAt", "generatedAtUtc", "GeneratedAtUtc"),
            "availablePresets": _normalize_presets(presets_raw),
            "items": items,
            "localLibraryPicks": local_picks,
            "seerrDiscoveryPicks": seerr_picks,
            "catchUpEpisodes": catchup,
            "fromCache": bool(_pick(raw, "fromCache", "cacheHit", "CacheHit") or False),
        }
    )
    return out


def build_offline_recommendations(
    jellyfin_items: list[dict[str, Any]],
    *,
    preset: str,
    limit: int,
) -> list[dict[str, Any]]:
    """Deterministic fallback scorer powered by ``faserf_ai_core.recommendations``."""
    try:
        from faserf_ai_core.recommendations import (
            EveningPresetSelector,
            RecommendationCandidate,
            TasteScorer,
            UserTasteSummary,
        )
    except ImportError as exc:
        _LOGGER.debug("faserf_ai_core unavailable for offline fallback: %s", exc)
        return []

    candidates: list[Any] = []
    raw_by_id: dict[str, dict[str, Any]] = {}
    for row in jellyfin_items:
        item_id = str(row.get("Id") or "").strip()
        title = str(row.get("Name") or "").strip()
        if not item_id or not title:
            continue
        item_type = "movie" if str(row.get("Type") or "").lower() == "movie" else "series"
        genres = [str(g) for g in (row.get("Genres") or []) if g]
        rating = row.get("CommunityRating")
        year = row.get("ProductionYear")
        candidates.append(
            RecommendationCandidate(
                id=item_id,
                title=title,
                media_type=item_type,
                genres=genres,
                year=int(year) if isinstance(year, int) else None,
                rating=float(rating) if isinstance(rating, (int, float)) else None,
                is_local_library=True,
                metadata_source="local",
            )
        )
        raw_by_id[item_id] = row
    if not candidates:
        return []
    taste = UserTasteSummary()
    selected = EveningPresetSelector.select(candidates, normalize_preset(preset), taste=taste, limit=limit)
    ranked = TasteScorer.rank(selected, taste)
    scores = [r.score for r in ranked]
    min_s, max_s = (min(scores), max(scores)) if scores else (0.0, 1.0)
    out: list[dict[str, Any]] = []
    for rec in ranked[:limit]:
        cand = rec.candidate
        pct = TasteScorer.compute_match_percent(rec.score, min_s, max_s) if max_s > min_s else 75
        out.append(
            {
                "id": cand.id,
                "title": cand.title,
                "mediaType": cand.media_type,
                "score": round(rec.score, 4),
                "bayesianRating": cand.rating,
                "matchPercent": pct,
                "streamingProviders": [],
                "subscribedProviders": [],
                "year": cand.year,
                "genres": list(cand.genres),
                "isAnime": bool(cand.is_anime),
                "isLocalLibrary": True,
                "posterUrl": None,
                "reason": "Offline ranking (faserf-ai-core)",
                "tmdbId": cand.tmdb_id,
                "metadataSource": "offline_fallback",
            }
        )
    return out

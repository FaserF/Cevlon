# ADR-002: Centralized AI Seerr/Jellyfin Recommendations (Spec v2.1)

- **Status:** Accepted
- **Date:** 2026-12-29
- **Scope:** `FaserF/repo-template`, `FaserF/jellyfin-streamhub`, `FaserF/smarthome-launcher` (Server, Web, Android TV/Phone, Desktop)

## Context

Movie, series, and anime recommendations previously diverged across surfaces:

- Different preset IDs and filters (`quick_anime` capped at 30 minutes vs. full `anime`).
- `StreamHubRecommendationClient.kt` only parsed camelCase `items`/`continuingItems`, missing ASP.NET Core PascalCase `LocalLibraryPicks`/`SeerrDiscoveryPicks`/`CatchUpNewEpisodes`.
- Cevlon Web displayed dead unconfigured explore source tabs (`Trakt`, `AniList`, `MAL`, `Simkl`, `MDBList`).
- Android `SeerrHubScreen` routed `UPCOMING` to `getPopularTv()`.
- TV launcher wallpapers queried raw `DateCreated DESC` + raw Seerr trending instead of personalized StreamHub picks.
- Server lacked `faserf-ai-core` offline fallback and DE subscription provider matching aligned with `seerr_interceptor.py`.

## Decision

1. **Authoritative Runtime Engine (`jellyfin-streamhub`) + Algorithmic SSoT (`repo-template` Spec v2.1)**
   - `jellyfin-streamhub` serves the authoritative personalized `EveningFeed` (dual explicit ratings: `0–10` overriding `1–5★`, 100% ownership/rating/dismissal exclusion, inferred language affinity, grounded 2-stage hybrid Seerr rerank with DE `watchProviders` policy, bulk-import catch-up guard).
   - `repo-template` (`FaserF.Jellyfin.Common`, `faserf-ai-core`, `de.faserf:recommendation-core`, `@faserf/ai-core`) provides Spec v2.1 parity scoring and deterministic offline fallback across C#, Python, Kotlin, and TypeScript.
2. **7 Canonical Presets Everywhere**
   - `all`, `catch_up_new`, `anime` (movies + series, no runtime cap; `quick_anime` accepted as backwards-compatible alias), `binge_series` (`>= 8` episodes), `movie_night` (Bayesian `>= 7.0`), `hidden_gems` (Bayesian `>= 7.2`), `surprise`.
3. **Unified Payload Parsing & DE Streaming Provider Badges**
   - Both `StreamHubRecommendationClient.kt` and `cinema_streamhub.py` normalize PascalCase and camelCase StreamHub payloads, exposing `matchPercent`, `streamingProviders`, `subscribedProviders` (reusing `seerr_interceptor.py`'s DE subscription map), `episodeRuntimeMin`, `latestSeason`, `latestEpisode`, and `latestAddedUtc`.
4. **Consistent Surface Wiring**
   - **Server:** `cinema_streamhub.py` normalizes payloads and falls back deterministically via `faserf_ai_core.recommendations`. `tv_launcher_wallpaper_streamhub.py` serves warm cached StreamHub picks to both TV launcher wallpapers and `tv_screensaver.py`.
   - **Web:** `CinemaEveningSection.tsx` and `CinemaSeerrShelf.tsx` adopt the 7 canonical presets, display `matchPercent` and DE `streamingProviders` badges, show personalized StreamHub Seerr picks, and remove dead unconfigured tracker tabs.
   - **Android TV/Phone & Desktop:** `EveningQuickPickerRow.kt`, `DiscoverMediaContinuitySection.kt`, `UnifiedMediaForYouTab.kt`, `DiscoverTab.kt`, `CinemaDiscoverTab.kt`, and `CinemaSeerrRequestsTab.kt` consume StreamHub `EveningFeed` with `EveningPresetSelector`. `SeerrHubScreen.kt` `UPCOMING` calls `/api/v1/discover/{movies,tv}/upcoming`. `MediaHubEcosystemClient.kt` reuses shared `SeerrClient`.

## Consequences

- All surfaces share identical recommendation quality, preset semantics, and metadata badges.
- When StreamHub is unreachable or missing, Cevlon falls back cleanly to `repo-template` Spec v2.1 ranking with zero crashes.
- Live deployment and before/after verification against the manual 5-series/5-movie benchmark confirm eliminated owned/rated leaks, balanced movie/live-action/anime diversity, and clean catch-up detection.

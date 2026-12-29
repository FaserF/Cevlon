# ADR-012: Centralized Media/Music Deep Links, InnerTube `VISIONOS`, Stream Auth & Handoff Sync

- **Status:** Accepted
- **Date:** 2026-12-29
- **Repos:** `FaserF/repo-template` (`v12`), `FaserF/Cevlon`

## Context

End-to-end phone diagnostics exposed four cross-surface defects across Music, Media, and Remote TV handoff:

1. **False Remote TV Playback & `'Device · Device'` Labels:** FastAPI `LiveActivityRecord` stripped `device_id`, `device_name`, `device_type`, `app_id`, `is_playing`, and `active`, while clients defaulted `is_playing = true` and `device_name = "Device"`, causing stale paused sessions and self-echoes to render as active remote playback.
2. **Music Stream Playback Failures (`HTTP 401/403/404` & `LOGIN_REQUIRED`):**
   - Jellyfin 12.4.0 rejects bare `X-Emby-Token` with HTTP 401 and requires `Authorization: MediaBrowser Token="..."`.
   - `www.youtube.com/youtubei/v1/player` rejects unauthenticated `ANDROID_VR`/`IOS` requests with `LOGIN_REQUIRED` even on residential IPs.
   - `cevlon-hub` ignored `JELLYFIN_INTERNAL_URL` and legacy `music_extensions/<uid>/<ext_id>` installs, and internal Docker URLs (`http://jellyfin:8096/...`) leaked directly to remote phones.
3. **Broken Phone Layouts & Seerr Misreporting:** Non-scrolling chip rows wrapped trailing chips vertically (`R e l a t e d`, `AI Se ar ch`, `DVR`), collapsing artwork constraints. `TmdbWatchProviderClient` overwrote HTTP 404 proxy errors with `"Neither Seerr proxy nor TMDB API token is configured"`.
4. **Incomplete Spotify / YT Music Deep-Link Handling:** Links, shorteners (`spotify.link`, `spoti.fi`), `/intl-xx/`, collab `?pt=`, `/jam/`, `/socialsession/`, `/blend/`, and `ACTION_SEND` shares lacked unified parsing, previewing, and Jam-to-Together bridging.

## Decision

1. **Centralize SSoT Primitives in `FaserF/repo-template` (`v12`):**
   - `media-core`: `MusicDeepLinkEngine` (parser, 6-hop redirect/HTML unshortener, Hub + oEmbed + `/embed/__NEXT_DATA__` resolver), `MusicStreamHttpPolicy` (origin-scoped `MediaBrowser` + `X-Emby-Token` + `X-MediaBrowser-Token` auth, CDN redirect scope header stripping), `SpectralBadgeFormatter`, and `InnerTubeAudioClient` upgraded to `youtubei.googleapis.com` with `VISIONOS 1.02` primary + 30-minute cached `visitorData` + `cpn` + `X-Goog-Api-Format-Version: 2`.
   - `compose-designsystem`: `FaserfScrollableChipBar`, `FaserfConstrainedHeroArtwork`, `FaserfDeepLinkPreviewModal`, and deduplicated `AdaptiveMiniPlayerControls` (`· Paused` suffix).
   - `cinema-protocol-core`: `CinemaLibraryViewFilter` (Plezy-V3 video-only library deduplication) and nullable-safe `MusicApi` Jellyfin 10.9+/12 universal audio params.
   - `streaming-hub-core`: `TmdbWatchProviderClient` routes through `mediaHubUrl` `/api/v1/ecosystem/seerr/{discover,search}` while preserving real HTTP proxy errors.
   - `cast-core`: `LiveActivityFreshnessPolicy` (10 min paused / 15 min playing TTL, self-echo & `'Device'` sanitization, default `isPlaying = false`).
2. **Non-Autoplaying Preview Modal & Hybrid Spotify Jam Bridge:** Every Spotify and YT Music deep link or `ACTION_SEND` share resolves into `FaserfDeepLinkPreviewModal` without auto-starting audio. Jam/SocialSession/Blend invites bridge via `POST /api/v1/together/spotify-jam` into mirrored Cevlon Together rooms (`jam-<id>`).
3. **Server Parity (`cevlon-hub`):** `video_innertube_fallback.py` uses `youtubei.googleapis.com` (`VISIONOS 1.02` audio / `ANDROID_VR 1.60.19` video) + `WEB_REMIX` multi-candidate search; `routes_deeplinks.py` hydrates zero-auth track lists via Spotify `/embed` `__NEXT_DATA__`; `routes_playback.py` proxies `googlevideo.com` `ip=`-bound streams and internal Docker Jellyfin/Emby origins; `store.py` auto-migrates legacy `music_extensions/<uid>/<ext_id>` into `ext_root`; `routes_ecosystem.py` and `cinema_watch_party.py` honor `JELLYFIN_INTERNAL_URL` and `JELLYSEERR_INTERNAL_URL`.
4. **Idle-Remote MiniPlayer Hygiene:** `RemoteMediaSessionRepository.selectActiveEnvelope` never auto-selects blank-title idle targets when no explicit device is picked; `UnifiedMediaMiniPlayerBar.onDismiss` clears explicit remote selection on idle targets instead of toggling remote playback.
5. **Cross-Surface Alignment:** Aligned Android Phone/TV, Web SPA (`web/`), and Compose Desktop (`desktop/` — pure-JVM mirrors for `media-core` types pending future pure-JVM extraction). Design draws from Revera (`GPL-3.0`), Plezy V3, and clean-room architectural inspiration from Spotishit (`AGPL-3.0`, zero copied code).

## Consequences

- Single source of truth across all clients once `FaserF/repo-template` advances `refs/tags/v12`.
- Zero-captcha Spotify track/album/playlist metadata & audio playback works reliably via `/embed` `__NEXT_DATA__` + `VISIONOS` / SoundCloud / extension waterfall even when legacy `sp_dc` cookies expire.
- Remote TV MiniPlayer reflects true paused/playing state with zero `'Device · Device'` or false-playing ghosts.

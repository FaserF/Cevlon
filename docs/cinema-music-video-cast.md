---
title: "Cinema, Music, Video & Cast"
description: "Native libmpv HDR/DV playback, GLSL shaders, multi-provider Music Hub, 4-tier Video Bridge, and AES-256-GCM Cast."
group: "Media & Cast"
order: 30
---

# Cinema, Music, Video, Cast & Per-ABI Packaging

<div class="wt-doc-shots">
  <figure><img src="assets/screenshots/phone-music.webp" alt="Cevlon Music Hub" loading="lazy" /><figcaption>Native Music Hub &amp; queue</figcaption></figure>
  <figure><img src="assets/screenshots/web-media-dark.webp" alt="Cevlon Web Media Hub" loading="lazy" /><figcaption>Web Media Hub (Cinema &amp; Live TV)</figcaption></figure>
</div>

Cevlon (`GPL-3.0-only`) unifies media playback, streaming music, YouTube-family video,
cross-device casting, and smart-home control across Android TV, Android smartphones/tablets, and
Windows Desktop.

> For Windows Desktop packaging and platform specifics, see [windows-desktop.md](windows-desktop.md).
> For upstream attribution and license texts, see [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).

---

## Core Media & Control Entrypoints

> Part of the full **{{virtual_apps.total}} Virtual Apps** catalog — see [Features & Virtual Apps](features-and-virtual-apps.md) for all 13 Core + 12 Hermes domain apps (including `Shorts`, `Store`, `Messages`, `Google Home`, `Cloud Phone`, and `Agents`).

| Virtual App | Deep Link | Activity Alias | Primary Module |
|---|---|---|---|
| **Media** (`Cinema` + `Video` + `Streaming`) | `faserf-app://cinema`, `faserf-app://media_hub`, `faserf-app://play?...` | `.CinemaLauncherAlias` | `:feature:cinema` + `:core:cinema-engine` |
| **Music** | `faserf-app://music` | `.MusicLauncherAlias` | `:feature:media-hub-ecosystem` |
| **Video** | `faserf-app://video` | `.VideoLauncherAlias` | `:feature:video-hub` |
| **TV Remote** | `faserf-app://tv_remote` | `.RemoteControlLauncherAlias` | `tv-remote-core` |
| **Hermes** | `faserf-app://hermes` | `.HermesLauncherAlias` | `:feature:hermes-jarvis` |
| **Settings** | `faserf-app://settings` | `.LauncherSettingsAlias` | `settings-ui` |

## Unified Floating Glass Pill UI vNext

All Android TV, Android Mobile, Compose Desktop, and Web clients share the unified `repo-template`
Glass Ambient Stage (`#070B14 -> #0B1220 -> #090E1A`) and Floating Liquid-Glass Pill navigation:

- **Launcher Top Bar:** Consolidated to `Start · Media · Music · Home · Hermes · Widgets` with direct
  full-screen overlays and `0.dp` dead-zone inset.
- **Music Hub (Native Clean-Room + YT Music Parity):** 4 unified tabs (`Home` w/ `3×3` Speed Dial & Quick Picks, `Search`, `Library`, `Radio & Pods` w/ Free-tier safe open RSS Podcasts & `0.5x–3.0x` playback), direct on-device Spotify/YTM auth in Keystore `MusicCredentialVault`, Passkey Chrome Custom Tabs (`PasskeyAuthTabLauncher`), `FreeTierContentPolicy` suppression, `EmergencyMediaPwaHost` fallback, `PullDownPlayerHost` + `ArtworkContrastScrim` + `SwipeableTrackRow` + SponsorBlock/chapter `ExpressiveWavyScrubber`, `MultiSourceLyricsClient`, and OLED blackout TV Now Playing.
- **Unified Media Hub & Pro Video OSD (4 Tabs + Native SmartTube Core):** Consolidated 4 tabs (`For You`, `Cinema` incl. `Streaming`, `Video` w/ 4 primary sections `Home`/`Subscriptions`/`Search`/`Library`, `Live & Offline`), single `UnifiedMediaMiniPlayerBar` (duplicate `VideoHubMiniPlayerBar` removed), `WebViewJsChallengeSolver` + `PoTokenMinter` + `TrackingPingClient` in `NativeVideoHubGateway`, exact `ExoPlayer.createMessage` SponsorBlock auto-skips, silent HTTP `403`/`410` URL-expiry recovery preserving `positionMs`, TV `0–9` percentage seeking, `EmergencyMediaPwaHost` (`YOUTUBE_MOBILE`/`YOUTUBE_TV`) fallback, and LAN-only Bearer-authenticated `PhoneStreamRelayServer` (`cast-core`) for credential-free Phone-to-TV streaming.
- **TV Remote (Hybrid Companion + Wireless ADB Parity):** Zero-config `:8765` Companion fast-path (`CompanionWsTransport` + `CompanionRestClient`) fused with pure-JVM Curve25519 SPAKE2 + TLS 1.3 `A_STLS` Wireless ADB, MD5 fingerprint, 10s rescan/port-follow/WoL, hold-to-repeat + pointer/gamepad modes, 65+ streaming dock, 2s live Now Playing & 2-sample CPU delta vitals, offline `protected.json` & community device `reports` matcher, Safety Rule 1 (`pm uninstall` on user apps only), `AXML` APK inspector, fixed `HomeLauncherSwitcher` (+ 1-tap SmartHome default), DoT DNS rollback, stateful shell, and dual-path Screen+Audio Cast (`PhoneScreenAudioCaptureService` ↔ `TvCastReceiverActivity`).
- **Omnipresent Shell Integration:** `FaserfOmnipresentMiniPlayer` (`TV_TOP_PILL` / `PHONE_DOCK_ISLAND` / `OVERLAY_BAR`) merges Music, Video, Cinema IPC (`de.faserf.cinema.ACTION_PLAYBACK_STATE`), and system `MediaSession`; hoisted `FaserfHoistedTvPipHost` (live `TextureView`), `FaserfFloatingRemoteOverlay`, `UnifiedCoverAmbilightEffect`, and Web `FloatingRemoteDrawer`.

---

## Cinema (`:feature:cinema` + `:core:cinema-engine`)

Cinema is built on the native V3 `libmpv` stack (`edde746/mpv-build`, pinned in
`core/cinema-engine/mpv-native.lock.json`) and runs playback in an **isolated `:player` process**
(`CinemaPlayerActivity`) so native crashes or low-memory kills never tear down the launcher UI.

### Playback Engine & Video Pipeline

- **Pinned native artifacts:** `mpv-android-d0534983a5f7.aar` (SHA-256 verified, 16 KB ELF LOAD
  alignment preserved on extraction, `binaries-be4bf0d39b61`) and `mpv-subtitle-fonts-1.0.0.aar` (Go Noto Current & Hangul,
  `OFL-1.1`). Bundled `assets/licenses/` entries are validated via CRC-32 by `checkLicenseTexts`.
- **Automatic Frame Rate (AFR) & TV resolution matching:** Pre-open `OutputPolicy.preOpenVideo` and
  `DecoderHoldGate` switch HDMI modes before the decoder opens. `DisplayModeSelector` supports exact
  NTSC/PAL rates, integer multiples, half-rate 25/30 -> 50/60 Hz ranking, pulldown cadence, and TV
  resolution matching (>= 720p).
- **Pause suppression & graceful HDR exit:** `PauseSuppression` ignores transient HDMI renegotiation
  pauses and noisy audio events on TV boxes (e.g., Shield, Fire TV), and `restoreMode` waits
  `HDR_EXIT_MS` (400 ms) after HDR playback before returning the display to its default mode.
- **HDR & Dolby Vision:** HDR10, HLG, and Dolby Vision Profile 5/7/8 routing (`GpuVoPolicy`,
  `dolby_vision`, `dv_p7_mode`: `auto`, `native`, `dv81`, `hevc_strip`), API 35+ SDR headroom cap
  (`SurfaceView.setDesiredHdrHeadroom(1.0f)`), and configurable HDR-to-SDR tone-mapping (`player`,
  `device`, `auto`).
- **Audio passthrough:** Live `AudioDeviceCallback` monitors HDMI/eARC route changes and updates
  mpv's `audio-spdif` (`ac3`, `eac3`, `truehd`, `dts`, `dts-hd`), with HDMI sink DTS vetting and
  channel/downmix/normalization controls (`volume-max` 100–200%).
- **GLSL Shaders & Ambient Lighting:** Bundles 13 GLSL shaders (**Anime4K**, **ArtCNN**, **NVScaler**)
  managed by `ShaderPresetManager` (automatically filters compute shaders on OpenGL ES and skips
  NVScaler on HDR), validated custom `mpv.conf` loading, and blurred letterbox glow via
  `AmbientLightingController`.
- **Subtitles:** Bundled Go Noto fallback fonts for CJK/Hangul scripts, fractional Android OSD render
  scaling, ASS style override toggle, and configurable size/color/border/position/margins.

### Library, Discovery, Live TV & Offline

- **Multi-server Vault:** Encrypted **Jellyfin + Emby** multi-server vault with LAN UDP discovery
  (`7359`), Quick Connect, PIN-protected profile switching, and concurrent failover health probing.
- **Browse & Detail:** Deduplicated Continue Watching / Next Up with multi-copy picker, collections,
  playlists, folder view, shuffle, HDR/DV/codec badges, multi-version & stream selection,
  Trickplay scrub previews, intro/credits skip markers, external ratings (MDBList, IMDb, Rotten
  Tomatoes, Metacritic, Letterboxd, TMDb), and Android TV Watch Next sync.
- **Seerr Requests:** Trending, Popular, Watchlist, catalog search matched to local items, and
  1-click or advanced 4K / per-season / server-profile requests.
- **Live TV & EPG:** 2D virtualized D-Pad/touch time-grid EPG, channel favorites, and instant tune.
- **Offline Downloads:** Background `WorkManager` (`FOREGROUND_SERVICE_DATA_SYNC`) queue with
  pause/resume/cancel, per-show auto-download rules (`SyncRuleEvaluator`, optional specials), and
  watched-state outbox synchronization.
- **Trailers:** YouTube trailers and extras launch through the 4-tier Video bridge with
  `finish_on_ended=true`, returning directly to the Cinema detail screen.

---

## Music (`:feature:media-hub-ecosystem`)

Music is a native multi-provider audio hub backed by `de.faserf:media-core:12.x` and
`de.faserf:cinema-protocol-core:12.x` across Android and Desktop. External Spotify and YouTube Music app launches are removed.

- **Unified Providers:** Filterable shelves and search across **All**, **Spotify**, **YouTube Music**,
  **Jellyfin & Emby**, **SoundCloud**, and **Radio**.
- **Media Hub & Jellyfin/Emby APIs:** Origin-scoped range-stream URL resolution (`MusicStreamHttpPolicy`
  sends `Authorization: MediaBrowser Token="..."` + `X-Emby-Token` + `X-MediaBrowser-Token` for
  Jellyfin 12.4+ while stripping credentials across CDN redirects), `youtubei.googleapis.com`
  `VISIONOS 1.02` + `ANDROID_VR 1.60.19` audio resolution with cached `visitorData`, Hub proxy for
  `googlevideo.com` `ip=`-bound and internal Docker Jellyfin streams, auto-migration of legacy
  `music_extensions/<uid>/<ext_id>` installs, `Original`/`320`/`192`/`128 kbps` bitrate presets,
  Instant Mix, playlists, liked songs, AI mood picks, and history.
- **Universal Deep Links & Hybrid Jam Bridge:** Parses all Spotify (`open.spotify.com`, `/intl-xx/`,
  `spotify:`, `spotify.link`, `spoti.fi`, `spotify.app.link`, `link.tospotify.com`, `play.spotify.com`,
  tracks, albums, playlists, artists, shows, episodes, collab `?pt=`, `/jam/`, `/socialsession/`,
  `/blend/`) and YouTube Music (`music.youtube.com/watch`, `/playlist`, `/browse`, `/channel`,
  `/podcast`, radio `youtu.be`) links plus `ACTION_SEND` shares. Every link opens the non-autoplaying
  `FaserfDeepLinkPreviewModal` (enriched via Media Hub `/api/v1/resolve/deeplink`, Spotify oEmbed, and
  zero-auth `/embed` `__NEXT_DATA__` track lists up to 50 items); Jam/SocialSession/Blend invites
  bridge via `POST /api/v1/together/spotify-jam` into mirrored Cevlon Together rooms (`jam-<id>`).
- **Phone Full Player & Handoff Hygiene:** Constrained `FaserfConstrainedHeroArtwork` prevents artwork
  overlap; compact `DSP` pill opens Signal Path + Stats + `FlowRow` A-B Loop dialog (deduped via
  `SpectralBadgeFormatter`); dedicated `Related` dock sheet (`PhoneRelatedTracksSheet`).
  `LiveActivityFreshnessPolicy` enforces 10 min paused / 15 min playing TTL, sanitizes self-echoes
  and `'Device · Device'` labels, and hides idle remote TV targets unless explicitly picked.
- **Playback & Enhancements:** Gapless dual-deck playback, queue reorder/remove/play-next, sleep
  timer, synced syllable/LRC lyrics with adjustable offset, and **SponsorBlock** skip segments.
- **System Surfaces:** Supports Android Auto (`FaserfMediaLibraryService`), live lyrics wallpaper
  (`LyricsLiveWallpaperService`), and home-screen Glance widget (`FaserfMediaGlanceWidget`) on
  dual TV+Phone builds.

---

## Video (`:feature:video-hub` + `de.faserf:video-bridge-core:11.x`)

Video provides a native 10-ft TV and Material 3 phone frontend over the strict **4-tier Video
Bridge** priority chain:

1. **`SMARTTUBE`** (Priority 1 — official unmodified SmartTube builds): Android TV Preview Channels
   (`Subscriptions`, `Recommended`, `History`), silent background refresh via
   `UpdateChannelsReceiver`, signed-in on-device search via exported `VideoContentProvider`,
   incognito mode, queue support, section shortcuts, and `finish_on_ended=true` auto-return.
2. **`MORPHE_YOUTUBE`** (Priority 2 — known + dynamic custom package-name discovery).
3. **`REVANCED_YOUTUBE`** (Priority 3 — known + dynamic `revanced`/`rvx`/`vanced` discovery).
4. **`OFFICIAL_YOUTUBE`** (Priority 4 — `com.google.android.youtube.tv`, phone, and kids variants).

- **Managed Icon Hiding:** Raw video backend apps, Spotify, and YouTube Music icons are hidden from
  the Launcher App Grid by default when the native Video and Music apps are active.
- **Home Shelves & Setup:** Exposes reusable `VideoHomeFeedRow` shelves for Launcher Home and a
  dynamic setup/sign-in button inside Settings naming the active installed backend.

---

## Centralized Cast (`de.faserf:cast-core:11.x`)

Cinema and Music share a single clean-room MIT Cast protocol across Android Phone, Android TV, and
Windows Desktop:

- **Discovery & Endpoint:** DNS-SD `_faserf-cast._tcp.` (Android `NsdManager` / Desktop `JmDNS`)
  plus manual IP/hostname entry; WebSocket `/cast` on TCP port `48640` with free-port fallback.
- **Security:** Ephemeral ECDH (`secp256r1` / optional `X25519`) pairing with HMAC-SHA256
  commitment, **6-digit visual SAS confirmation code**, HKDF-SHA256 directional session keys, and
  **AES-256-GCM** encrypted binary framing with replay protection. Paired peer records are stored
  atomically without persisting server access tokens on receivers.
- **Payloads & Control:** Supports `CastItem.Video`, `CastItem.LiveTv`, and `CastItem.MusicQueue`
  with bidirectional transport, track selection, queue mutation, snapshot streaming, and automatic
  reconnect backoff.

---

## Per-ABI Packaging

| Build Target | Gradle Flags | Form Factor | Manifest & Strip Behavior |
|---|---|---|---|
| **`armeabi-v7a`** | `-PtvOnly=true -PtargetAbi=armeabi-v7a` | **TV-only** | `BuildConfig.TV_ONLY = true`, `leanback` required, phone-only services/widgets/CarApp excluded |
| **`arm64-v8a`** | `-PtvOnly=false -PtargetAbi=arm64-v8a` | **TV + Phone** | Full dual experience (`leanback` not required) |
| **`x86_64`** | `-PtvOnly=false -PtargetAbi=x86_64` | **TV + Phone** | Full dual experience (emulator & virtual testbed) |
| **Universal** | `-PtvOnly=false` | **TV + Phone** | Fallback multi-ABI package |

All built APKs are verified in CI with `zipalign -c -P 16 -v 4` for **16 KB page-size alignment**,
scanned with `python3 scripts/check-branding.py`, and published with `SHA256SUMS.txt`.

## Related Documentation

- [Features & All {{virtual_apps.total}} Virtual Apps](features-and-virtual-apps.md)
- [Integrations & Interfaces](integrations-and-interfaces.md)
- [Native Android Capabilities](native-android-capabilities.md)
- [ADR-012: Centralized Media/Music Deep Links, InnerTube VISIONOS, Stream Auth & Handoff Sync](adr/ADR-012-centralized-media-music-deeplinks-and-handoff-sync.md)
- [ADR-013: Standalone Music, Media, Shorts, Emergency PWA & Cross-Platform `pgvector`](adr/ADR-013-standalone-music-media-shorts-pwa-and-pgvector.md)
- [ADR-014: Unified Multi-Surface Media Parity v3](adr/ADR-014-unified-media-parity-v3.md)

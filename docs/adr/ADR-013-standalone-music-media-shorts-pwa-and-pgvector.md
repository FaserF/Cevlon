# ADR-013: Standalone Music, Media, Shorts, Emergency PWA & Cross-Platform `pgvector`

- **Status:** Accepted
- **Date:** 2026-12-30
- **Scope:** `FaserF/Cevlon` (`:feature:media-hub-ecosystem`, `:feature:video-hub`, `:feature:shorts-hub`, `:app`, `server/`) and `FaserF/repo-template` (`media-core`, `pwa-engine-core`, `video-engine`, `cast-core`, `compose-designsystem`, `shorts-core`)

## Context

To urgently replace third-party Spotify (Phone + TV), legacy music players, YouTube Music, SmartTube, Instagram Reels, and TikTok with a privacy-hardened, standalone experience, Cevlon needs:

1. Direct on-device provider authentication with zero plaintext credentials on disk.
2. Safe Passkey sign-in (Android blocks third-party WebAuthn inside embedded `WebView` without owning `assetlinks.json`).
3. An always-working Emergency Web PWA fallback when upstream APIs change, without waiting for an app update.
4. Automatic Free-tier suppression so paid-only items are neither synced nor displayed.
5. Streamlined Phone/TV navigation (4-tab Music, 4-tab Media, 4-section Video) and credential-free Phone-to-TV stream relaying.
6. Unified Shorts/Reels/TikTok viewer (Wave 4) with zero-login YouTube Shorts and cross-platform PostgreSQL `pgvector` recommendations.

## Decisions

1. **Keystore Vault & Separate Per-Device Login Default (`repo-template/media-core`):**
   - `MusicCredentialVault` stores all Spotify/YouTube/librespot credentials encrypted via Android Keystore AES-256-GCM/SIV.
   - `SessionIsolationMode.SEPARATE_PER_DEVICE` is the default so Phone, TV, and optional server keep independent sessions without dual-IP cookie sharing; Hub sync is explicit opt-in.
2. **Strict Free-Tier Content Suppression (`FreeTierContentPolicy`):**
   - Auto-detects `AccountTier` (`FREE`, `PREMIUM`, `ANONYMOUS`, `UNKNOWN`).
   - On `FREE`/`ANONYMOUS`, suppresses Audiobooks, paid/gated Podcasts, Spotify Connect (`librespot`), YouTube paid Movies/Shows, Members-only videos, and 1080p Enhanced Bitrate badges during both sync and rendering.
3. **Dual-Path Passkey + Shared Emergency PWA (`repo-template/pwa-engine-core`):**
   - `PasskeyAuthTabLauncher` opens OAuth/login flows in Chrome Custom Tabs for native Phone Passkeys and generates TV QR activation URLs.
   - `EmergencyMediaPwaHost` + `PwaPrivacyAndAuthGuard` provide Widevine EME playback, origin-scoped cookie sync via `PwaSessionBridge`, and `NativeFailureTracker(suggestThreshold = 2)` hybrid fallback banners.
4. **Consolidated IA & Unified Media3 Playback:**
   - Standalone Music Hub uses 4 tabs (`Home`, `Search`, `Library`, `Radio & Pods`).
   - Merged Media Super-App uses 4 tabs (`For You`, `Cinema`, `Video`, `Live & Offline`), with Streaming Hub nested inside `Cinema` and Video Hub consolidated to 4 sections (`Home`, `Subscriptions`, `Search`, `Library`).
   - Duplicate `VideoHubMiniPlayerBar` removed in favor of `UnifiedMediaMiniPlayerBar`.
   - `NativeVideoHubGateway` wires `WebViewJsChallengeSolver`, `PoTokenMinter`/`WebPoTokenProvider`, and `TrackingPingClient`.
   - `NativeVideoPlayerScreen` schedules exact `ExoPlayer.createMessage` SponsorBlock skips, recovers HTTP `403`/`410` expired URLs preserving `positionMs`, supports TV `0–9` percentage seeking, and reports watch-time pingbacks honoring incognito.
5. **Encrypted LAN Phone-to-TV Stream Relay (`repo-template/cast-core`):**
   - `PhoneStreamRelayServer` binds on LAN with a 256-bit ephemeral Bearer token (constant-time comparison), restricts remote IPs to private/loopback/Tailscale subnets, supports HTTP `Range`, and keeps provider headers strictly on the Phone sender.
6. **Clean-Room & Zero CAPTCHA Bypass:**
   - Shared MIT libraries live in `repo-template/android-packages`; GPL-3.0-only app code lives in `smarthome-launcher`. Zero AGPL code is copied from external reference apps, and zero CAPTCHA or anti-bot bypasses are implemented.

## Consequences

- Users can sign in directly with OS Passkeys, keep per-device sessions isolated, and fall back to official PWAs immediately if upstream extractors break.
- Free accounts experience cleaner libraries with zero dead paid items or unneeded sync traffic.
- Phone can cast authenticated streams to TV without mirroring provider credentials to the TV or Hub.
- Wave 4 adds `YOUTUBE_SHORTS`/`INSTAGRAM_REELS`/`TIKTOK_FEED` to `EmergencyMediaService`, `ShortsFeedConfig`/`ShortsMixPlanner` (`shorts-core`), `128 MB` `SimpleCache` in `ShortsPlayerPool`, zero-login YouTube Shorts (`WebViewJsChallengeSolver` + `PoTokenMinter` + `FreeTierContentPolicy`), `ShortsTvViewerScreen` (D-Pad Up/Down), and cross-platform `pgvector` routes (`/api/v1/shorts/library/{sync,state}`, `/api/v1/vector/taste/{signal,suggestions}`).

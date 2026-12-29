# ADR-008: Unified Launcher-User Provider Account Hub & Reliable Quick Toggles

- **Status:** Accepted
- **Date:** 2026-12-29

## Context

Provider login for Spotify, YouTube Music, YouTube, and GitHub previously suffered from four disconnected credential stores (`AccountSyncStore`, global admin `vault`, CDP-only `provider-login/cookies`, and `hermes_hub.account_links` with `ytmusic` vs `youtube_music` naming mismatch). Users saw HTTP 503 failures whenever headless Chromium CDP was offline, raw JSON responses from `/api/v1/auth/oidc/login`, fake randomly generated Google device codes, and no dedicated Accounts UI across Web, Android Phone/TV, or Desktop Compose.

Additionally, smartphone Quick Toggles in `DiscoverDeviceMonitorCard` lacked working direct toggles (DND, Wi-Fi, Bluetooth, Auto-Rotate, Private DNS) and lacked press-and-hold navigation to Android System Settings (`ACTION_QS_TILE_PREFERENCES`).

## Decision

1. **Single Source of Truth:** Bind all 4 provider accounts (`spotify`, `youtube_music`, `youtube`, `github`) to the authenticated Launcher user (`principal.user_id`, obtained via HA OIDC or owner/device token) inside the encrypted `AccountSyncStore` (`/api/v1/accounts/sync`), broadcasting `accounts_synced` on `ws_bus` with best-effort mirrors to legacy `state.users` / `state.vault` / CDP when available.
2. **Zero-Config Session First + OAuth Fallback:**
   - Pure-HTTP server verifier (`provider_auth_verifier.py`) verifies Spotify `sp_dc`, YouTube/YTM cookies or OAuth JSON, and GitHub tokens without requiring Chromium CDP.
   - Real Google OAuth Device Flow (`oauth2.googleapis.com/device/code`) and Spotify PKCE flow with optional 1-time inline Client ID configuration (never generating fake device codes).
   - Shared YouTube + YouTube Music linking enabled by default (toggleable per service).
   - Android Phone uses an isolated in-app `ProviderWebViewLoginDialog` (with `; wv` removed from User-Agent for Google compatibility); Android TV uses scannable QR / Device Codes and Phone-Handoff URLs (`#media?tab=accounts&connect=<provider>`).
3. **Discoverability:** Dedicated `Accounts` tab on Web, Android Phone, Android TV, and Desktop, plus a prominent zero-account banner whenever `0 / 4` accounts are connected.
4. **Reliable Smartphone Quick Toggles & Press-and-Hold Settings:** Unified `PhoneQuickToggleController` handles tap toggles (with Android Q+ inline Panel / permission-grant fallbacks) and long-press direct Android Settings routing; `QsTilePreferencesActivity` handles `ACTION_QS_TILE_PREFERENCES` for all Cevlon `TileService` components.

## Consequences

- Provider login works on every surface without Chromium CDP or mandatory OAuth developer apps.
- Cross-device sync follows the Launcher user automatically across Web, Phone, TV, and Desktop.
- Legacy vault/cookie endpoints remain backward-compatible while mirroring into `AccountSyncStore`.
- Tapping and long-pressing Quick Toggles & Quick Settings tiles behave predictably on modern Android versions.

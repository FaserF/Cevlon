# Architecture

**Cevlon** (`de.fabiseitz.launcher`, `GPL-3.0-only`) is a multi-surface smart home, media, and device control hub uniting **Android TV (`TV_TONAL_GLASS`)**, **Smartphones (M3 Expressive)**, **Windows Desktop (`Cevlon.exe`)**, **Web PWA / Telegram Mini App**, and a **supervised FastAPI + aiohttp Hub Backend (`:8198`)**.

```mermaid
flowchart LR
  TV["Android TV"] --- GW["server/app.py (:8198)"]
  Phone["Android Phone"] --- GW
  Win["Windows Desktop"] --- GW
  Web["React 19 Web PWA"] --- GW
  GW --> MH["media_hub routers (in-process)"]
  GW --> HH["hermes_hub routers (in-process)"]
  TV <-->|"MQTT · REST · WS · Cast :48640 · :8765"| Home["Home Assistant · Jellyfin · Google Home · Network"]
  Phone <-->|"MQTT · REST · WS · Cast :48640 · ADB :5555"| Home
```

## Local Modules (20 Gradle Modules + Server + Web)

| Module | Responsibility |
| --- | --- |
| `:app` | Lifecycle, `CevlonIdentityDefaults`, `MainActivity`, `EcosystemDeepLinkRouter`, `FaserfEcosystemHost`, `FaserfOverlayHost`, `PluginRuntimeBinder` (all 89 official plugins: 68 primary + 10 `notification_source` + 7 `update_source` + 4 `autonomous_assistant`; 4 core OS/non-removable, 65 default-on, 20 opt-in), `GoogleHomeHaFallback`, `FaserfConfigReceiver`, launcher aliases |
| `:core:cinema-engine` | V3 native `libmpv`/Media3 engine, 13 GLSL shaders, AFR/HDR/DV output policy, ambient glow |
| `:feature:cinema` | Multi-server Jellyfin/Emby vault, Live TV 2D EPG, Seerr, offline `WorkManager` downloads, bitrate presets |
| `:feature:media-hub-ecosystem` | Native multi-provider `Music` app, SponsorBlock, synced lyrics, `LyricsLiveWallpaperService`, Android Auto, Cast Queue |
| `:feature:video-hub` | 4-tier Video bridge (`SmartTube → Morphe YT → ReVanced YT → Official YT`), Preview Channels, native player |
| `:feature:shorts-hub` | Vertical Shorts/Reels/TikTok feed with focus/wellbeing limits |
| `:feature:streaming-hub` | Regional TMDB/Seerr watch-provider hub, `TvContractCompat` Watch-Next & persisted `MediaSession` continuity |
| `:feature:plugin-store` | Unified Store Hub (`Apps / Plugins / Audio Extensions / AI Studio`), Rhino JS persistence & `PluginFleetSyncEngine` |
| `:feature:app-store` | F-Droid (`search.f-droid.org`), GitHub Releases, multi-APK/split-APK installer, `fullFleet` `gplayapi:3.4.0` |
| `:feature:messaging-hub` | Unified WhatsApp/Telegram/Signal inbox, `READ_CONTACTS` enrichment, encrypted 50-message ring buffer, TV privacy blur |
| `:feature:google-home` | `Merged / Google Home / Home Assistant` source switcher, Matter commissioning relay & Gemini for Home |
| `:feature:antigravity` | Agent control center, Shizuku AVF onboarding, Zero-G companion & Glance widgets |
| `:feature:privatedns` | Private DNS switcher, SSID/VPN/metered auto-switch rule editor, `ConnectivityManager` monitor, QS `TileService` & widget |
| `:feature:pixel-ai` | Local/OmniRoute fallback AI engine, app predictions, suggestion bar & Android AppFunctions |
| `:feature:integrations` | All 13 canonical connectors (`Tailscale`, `DBF` + `LEAVE_NOW` commute buffer, `FinanceHub`, `MailHub`, `OpenWrt/WoL`, `ShieldDNS`, `AegisBot`, `Paperless-ngx`, `Cloud Phone`, `Seerr`, `Jellyfin`, `Private DNS`, `Gemini`) + Beleg-OCR Share target & widgets |
| `:feature:ha-mqtt-bridge` | HA MQTT bridge, `TvCompanionServer` (`:8765`), Phone Link, Device Controls, NotificationListener, Accessibility, 3 Routine QS tiles |
| `:feature:hermes-jarvis` | `HermesSuperAppScreen`, 10 active Hermes domain virtual apps (incl. unified `Agents` Super-Hub, OpenWiki & Beleg-OCR), Duplex Voice Talker (`/api/v1/voice/talker`), 2 DreamServices, 4 QS tiles, Glance widget |
| `:feature:launcher-ux` | VirtualApps specs, managed-icon suppression, `TvRemoteScreen`, backup sync |
| `:feature:nexscore` | Opt-in NexScore plugin (`nexscore`): tabletop scoreboards, Volleyball DVV/BVV/Beach PDF reports, AI-bot card games, party decks, Sudoku & Hub multiplayer |
| `:feature:tv-remote` | Dual-transport TV remote (`:8765` WebSocket + Wireless ADB), companion actions & Windows PC remote bridge |
| `:app-desktop` (`desktop/app`) | Compose Desktop client: MPV Cinema, Music, Unified Hubs, `CevlonService` headless supervisor (`desktop/omnidesk/crates/cevlon-service`), admin installer, `DesktopRelayClient`, `winget`, Rhino sandbox, `PluginFleetSyncEngine`, DPAPI |
| `server/` | Unified single-process FastAPI ASGI server (`server/app.py`, `:8198`) mounting `media_hub` (incl. `/api/v1/switch/*`) & `hermes_hub` routers in-process, `hass-oidc-server` OIDC SSO (`/api/v1/auth/oidc/*`), TV Studio, Python extension sandbox (`server/media_hub/extensions/sandbox.py`) & JS plugin runtime (`server/hermes_hub/js_plugin_runtime.py`), opt-in `switchcraft` / `morphe` / `nexscore` routes |
| `switch-tv/` | Thin Nintendo Switch CFW theme spec (`brand-theme.json`); full C++17 TV app (`libmpv`/SDL2), `cevlon-mqtt`/`cevlon-audio` sysmodules, HUD overlay & optional `XorTroll/uLaunch` toggle live centrally in `FaserF/repo-template/switch-ulaunch/` ([ADR-005](docs/adr/ADR-005-nintendo-switch-cfw-companion-and-ulaunch.md)) |
| `docker/` | Sanitized multi-service Compose stacks (`cevlon-hub`, `hermes`, `mcphub`, `omniroute`, `headscale`, `agx`, `gemini-mcp-guard`, `antigravity-headless`, `privado-exit-node`) — see [`docker/README.md`](docker/README.md) |
| `web/` | React 19 + TypeScript + Vite PWA & Telegram Mini App (`Overview`, `Media`, `SmartHome`, `RoutineStudio`, `Hermes`, `Comms`, `Antigravity`, `PluginsSync`, `SwitchCraft`, `NexScore`, `Morphe`, `PwaApps`, `Settings`) |

## Shared Packages (`FaserF/repo-template/android-packages`)

`settings.gradle.kts` auto-substitutes `../repo-template/android-packages` via `includeBuild`; standalone builds pull `de.faserf:*:12.x` on Android and Desktop from GitHub Packages:

- **Core & Plugins:** `plugin-core` (pure-JVM **Mozilla Rhino `1.7.15`**, `PluginFleetSyncEngine`, `PluginSecretCrypto`, `PluginHttpSecurity` with `allow_private_network` opt-in & link-local/metadata/loopback block), `virtual-apps-model` & `virtual-apps-core` (**23 Virtual Apps** registry), `hermes-domain-core` (`HermesDomainClient`, `HermesPersistentOutbox`, `HermesLiveEventStream`), `ecosystem-core`, `network-core`, `ai-transport-core`, `integration-core` (all 13 pure-JVM connectors via `UnifiedIntegrationsFactory` + `TransitLocationResolver`), `integration-android-ui`, `mini-os-kernel` (`OfficialPluginCatalog` 69 slugs, `FaserfEcosystemBus`, `FaserfDeepLinkBus`), `config-backup-core`, `device-mesh-core`
- **Hub Domains:** `streaming-hub-core`, `messaging-hub-core`, `app-store-core`, `google-home-core`, `agy-core` (`AgyExecutionMode` / `AgyRelayFallback`), `privatedns-core`, `pixel-ai-core`, `shorts-core`, `wellbeing-core`, `recommendation-core`, `universal-search-engine` & `universal-search-core`, `nexscore-core`
- **Media & Control:** `cast-core`, `cinema-protocol-core`, `video-bridge-core`, `media-core`, `tv-remote-core`, `remote-control-core`, `remote-settings-core`, `app-control-core`, `automation-core` (pure-JVM + `LocalAutomationStore`), `hermes-virtual-apps` (`AgentsSuperHubApp` 4-tab consolidation), `pwa-engine-core`
- **UI & Platform:** `compose-designsystem`, `design-tokens`, `settings-ui`, `wallpaper-style-core`, `notify-core`, `notify-android`, `issue-reporter-core`, `updater-core/-ui/-shizuku/-root`
- **Desktop (`desktop-packages`):** `desktop-shell-core`, `desktop-windows-core`, `desktop-remote-agent`

## Security, Privacy & Energy Policy

- Secrets live in `EncryptedSharedPreferences`/Keystore (Android), DPAPI (Windows), and Infisical/env vars (Server). Synced plugin secrets use client-side **AES-256-GCM** with an `HKDF-SHA256` key derived from the Launcher Login token.
- Server webhook/media endpoints enforce Bearer/HMAC auth and `TRUSTED_PROXY_CIDRS` for forwarded IPs; upstream failures return real `502`/`503` responses.
- `repo-template/scripts/check_private_data.py` scans for leaked credentials, private IP ranges, personal emails, and local user paths; `scripts/check-branding.py` checks forbidden legacy tokens.
- File size limit: all source, doc, and config files `<= 500` lines.

## Detailed Guides

- [Features & All 23 Virtual Apps](docs/features-and-virtual-apps.md)
- [Integrations & Interfaces](docs/integrations-and-interfaces.md)
- [Native Android Capabilities](docs/native-android-capabilities.md)
- [Web PWA & Unified Server Hub](docs/web-and-server-hub.md)
- [MCPHub Domain Gateway](docs/MCPHUB_DOMAIN_GATEWAY.md)
- [Cinema, Music, Video & Encrypted Cast](docs/cinema-music-video-cast.md)
- [Windows Desktop (`:app-desktop`)](docs/windows-desktop.md)
- [Plugins Standard, Rhino Sandbox & Fleet Sync](docs/plugins.md)
- [Plugins Catalog Reference](docs/reference/plugins-catalog.md)

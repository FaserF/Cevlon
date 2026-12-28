# Cevlon Documentation

> Modular smart home, media, and cross-device control hub for Android TV, Android, Windows, and Web.

**Cevlon** (`GPL-3.0-only`) brings smart home control, media playback, music, video, messaging, network/cloud connectors, cross-device casting, TV remote control, and Android OS integrations into one ecosystem spanning **Android TV**, **Android Phones & Tablets**, **Windows Desktop**, **Web PWA / Telegram Mini App**, and a **Docker / Home Assistant Hub**.

Try the [Interactive Live Demo](https://faserf.github.io/Cevlon/demo/) or start with the [Setup Guide](../SETUP.md).

---

## Documentation Map

### Start Here

- [Setup Guide (`SETUP.md`)](../SETUP.md) — Recommended vs. Minimum Setup tables, generic Hardware Recommendations, HA OIDC SSO, profiles, wallpapers, themes & backups
- [Architecture Overview (`ARCHITECTURE.md`)](../ARCHITECTURE.md) — Module layout, shared packages, Mermaid diagram & security policy
- [Unified Hub Architecture](super-app-architecture.md) — Surface layout, `HUB_ENABLE_*` flags, i18n & deployment notes
- [MCPHub Domain Gateway](MCPHUB_DOMAIN_GATEWAY.md) — OIDC `RS256` & read/write domain-scoped MCP gateway (`gemini-mcp-guard`)

### Feature & Interface Catalogs

- [Features & Virtual Apps](features-and-virtual-apps.md) — Virtual apps catalog, navigation tabs, TV dock, overlays, deep links & verified App Links
- [Integrations & Interfaces](integrations-and-interfaces.md) — Built-in connectors (`Tailscale`, `OpenWrt/WoL`, `ShieldDNS`, `Paperless-ngx`, `DBF`, `FinanceHub`, `MailHub`, `AegisBot`, `Cloud Phone`), Home Assistant MQTT/REST/WS, Google Home & Matter, Cast, Phone Link & Messaging
- [Native Android Capabilities](native-android-capabilities.md) — Quick Settings Tiles, Glance Widgets, DreamServices, Live Wallpaper, Digital Assistant, Device Controls, Android Auto, AppFunctions, Share Sheet, Shizuku & Per-ABI packaging

### Media, Plugins & Platforms

- [Cinema, Music, Video & Encrypted Cast](cinema-music-video-cast.md) — Native `libmpv` playback, HDR/DV, AFR, GLSL shaders, multi-provider Music, Video Bridge & AES-256-GCM Cast
- [Plugins Standard & Store Hub](plugins.md) — Unified Store, plugin lifecycle, Mozilla Rhino & Node.js sandboxes, and Fleet Sync
- [Built-In Plugins Catalog](reference/plugins-catalog.md) — Complete reference of built-in plugins & examples
- [Windows Desktop (`:app-desktop`)](windows-desktop.md) — Compose Desktop, `libmpv-2.dll`, HDR/display matching, `XInput`, DPAPI & installers
- [Linux TV OS](linux-tv-os.md) — Minimal Wayland HDMI TV OS image, Debian packages, and Companion remote
- [Web PWA & Unified Server Hub](web-and-server-hub.md) — React 19 PWA, Telegram Mini App, HA Ingress, gateway, media hub, assistant hub, Docker & flags
- [Streaming & FFmpeg Offload Guide](STREAMING_OFFLOAD.md) — Offloading remux/transcoding outside Home Assistant Core

### Smart Home, Customization & Operations

- [Home Assistant Examples](home-assistant-examples.md) — Quick start, TV notifications, camera streams & dashboard examples
- [Home Assistant Protocol](home-assistant-protocol.md) — Authenticated WebSocket Protocol 1 specification
- [Screensaver & Dynamic Wallpapers](screensaver-and-dynamic-wallpaper.md) — `DreamService`, `FLAG_LOCK`, native `WallpaperService`, auto-dimming & widgets
- [ADB Settings Reference](adb-settings.md) — `FaserfConfigReceiver` commands & tuning keys
- [Android Automation App Tasks](ANDROID_AUTOMATION_APP_TASKS.md) — Automation intents & Android automation integration examples
- [Kids Profiles & Streaming Accounts](kids-profiles.md) — PIN lockouts, allowlists & household setup
- [Themes](themes.md) — Built-in & custom JSON theme palettes (`graphite.theme.json`)
- [Backup & Restore](backup.md) — Archive format, exclusions & migration
- [Renaming Guide](RENAMING.md) — Single source of truth (`app-identity.json`)
- [Screenshots Guide](https://github.com/FaserF/Cevlon/blob/main/docs/screenshots/README.md) — Screenshot capture workflow for contributors

---

## License & Credits

Licensed under **GPL-3.0-only** ([LICENSE](../LICENSE), [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)). Built on upstream [alphasixtyfive/flick-tv](https://github.com/alphasixtyfive/flick-tv) and maintained by [@FaserF](https://github.com/FaserF).

<p align="center">
  <img src="assets/logo.png" alt="Cevlon Logo" width="128" height="128">
</p>

# Cevlon

> Modular smart home, media, and cross-device control hub for Android TV, Android, Windows, and Web.

[![CI](https://img.shields.io/github/actions/workflow/status/FaserF/cevlon/ci.yml?label=CI&style=flat-square)](https://github.com/FaserF/cevlon/actions/workflows/ci.yml)
[![Android & Desktop](https://img.shields.io/github/actions/workflow/status/FaserF/cevlon/build.yml?label=Android%20%26%20Desktop&style=flat-square)](https://github.com/FaserF/cevlon/actions/workflows/build.yml)
[![GitHub Release](https://img.shields.io/github/v/release/FaserF/cevlon?style=flat-square)](https://github.com/FaserF/cevlon/releases)
[![License](https://img.shields.io/github/license/FaserF/cevlon?style=flat-square)](https://github.com/FaserF/Cevlon/blob/main/LICENSE)
[![Documentation](https://img.shields.io/badge/docs-Documentation-blue?style=flat-square)](https://faserf.github.io/Cevlon/)
[![Live Demo](https://img.shields.io/badge/demo-Live_Demo-10b981?style=flat-square)](https://faserf.github.io/Cevlon/demo/)

Cevlon brings smart home control, local and streaming media, music playback, cross-device casting, TV remote control, and messaging into one open-source application spanning **Android TV**, **Android phones & tablets**, **Windows desktop**, **Web PWA**, and a self-hosted **Docker / Home Assistant Hub**. Core features stay lightweight while optional integrations and apps load as modular plugins.

## 🧭 Quick Links

[Website](https://faserf.github.io/Cevlon/) · [Plugin Store](https://faserf.github.io/Cevlon/store/) · [Live Demo](https://faserf.github.io/Cevlon/demo/) · [📸 Showcase](#-showcase) · [✨ Features](#-features) · [🧩 Platforms & Plugins](#-platforms--plugins) · [📥 Downloads](#-downloads) · [🚀 Quickstart](#-quickstart) · [📖 Documentation](#-documentation)

---

## 📸 Showcase

### Android TV & Web Hub

| TV Home & Dock | TV Home Assistant Drawer | Web Hub Overview | Web Media Hub |
| :---: | :---: | :---: | :---: |
| ![TV Home](docs/assets/screenshots/tv-home.webp) | ![TV Home Assistant](docs/assets/screenshots/tv-home-assistant.webp) | ![Web Overview](docs/assets/screenshots/web-overview-dark.webp) | ![Web Media](docs/assets/screenshots/web-media-dark.webp) |

### Android Phone

| Launcher Home | Unified Settings | Store & Plugins | Apps Grid |
| :---: | :---: | :---: | :---: |
| ![Phone Home](docs/assets/screenshots/phone-home.webp) | ![Phone Settings](docs/assets/screenshots/phone-settings.webp) | ![Phone Store & Plugins](docs/assets/screenshots/phone-store-plugins.webp) | ![Phone Apps](docs/assets/screenshots/phone-hermes-apps.webp) |

| Integrations Hub | TV Remote | Media Hub | Music Hub |
| :---: | :---: | :---: | :---: |
| ![Phone Integrations](docs/assets/screenshots/phone-integrations.webp) | ![Phone TV Remote](docs/assets/screenshots/phone-tv-remote.webp) | ![Phone Media](docs/assets/screenshots/phone-media.webp) | ![Phone Music](docs/assets/screenshots/phone-music.webp) |

---

## 🏗️ Architecture

```mermaid
flowchart TB
  subgraph Clients["Clients"]
    TV["Android TV / Google TV"]
    Phone["Android Phone / Tablet"]
    Win["Windows Desktop"]
    Web["Web PWA / Telegram Mini App"]
  end
  subgraph Hub["Self-Hosted Hub (Docker / Home Assistant Add-on)"]
    GW["Hub Gateway"]
    MH["Media Hub"]
    HH["Assistant Hub"]
  end
  subgraph Home["Services & Devices"]
    HA["Home Assistant / Google Home / Matter"]
    Media["Jellyfin / Emby · Seerr · Live TV · YouTube"]
    Net["Tailscale · OpenWrt · DNS · Paperless · Transit"]
  end
  Clients <-->|"REST · WebSocket · Encrypted Cast"| GW
  GW --> MH
  GW --> HH
  Clients <-->|"MQTT · REST · WebSocket"| Home
  Hub <--> Home
```

---

## ✨ Features

| Area | Highlights |
| :--- | :--- |
| **Smart Home & Matter** | Home Assistant MQTT discovery, live entity drawer with room and domain filters, WebSocket notifications, `hass-oidc-server` SSO, Google Home & Matter support, Routine Studio, Ambilight sync, and Eye Care controls. |
| **Cinema & Live TV** | Native `libmpv` playback with HDR10/HLG/Dolby Vision, frame-rate matching, GLSL upscaling shaders, audio passthrough, multi-server Jellyfin & Emby support, Live TV EPG, Seerr requests, and offline downloads. |
| **Music & Video** | Multi-provider Music Hub across Spotify, YouTube Music, Jellyfin/Emby, SoundCloud, and Radio (synced lyrics, SponsorBlock, Android Auto), plus Video Bridge, Streaming Hub, and Shorts Hub with focus limits. |
| **Cross-Device Control** | Encrypted local Cast, dual-transport TV Remote with TV Studio, app management and APK sideloading, clipboard/link handoff (including NFC), and Phone Link for notifications, files, and calls. |
| **Messaging & Assistants** | Unified WhatsApp, Telegram, and Signal inbox with privacy blur and Kids blocking, optional assistant integrations, notification filtering, and Home Assistant voice/assistant hooks. |
| **Store & Modular Plugins** | Integrated app and plugin store (`F-Droid`, `GitHub Releases`, `WinGet`), optional third-party plugin repositories, generic PWA app host, OTA updates, and encrypted settings sync across devices. |

---

## 🧩 Platforms & Plugins

Cevlon runs on four client platforms plus an optional self-hosted backend. Features can be enabled, disabled, or extended via plugins without modifying the core shell.

| Platform | Highlights |
| :--- | :--- |
| **Android TV** | 10-ft D-pad interface, Quick Launch dock, Ambient screensaver, Ambilight sync, Kids profiles, and Home Assistant drawer |
| **Android Phone & Tablet** | Material 3 interface, Quick Settings tiles, Glance widgets, Android Auto, Device Controls, and TV Remote |
| **Windows Desktop** | Compose Desktop app with bundled `libmpv`, `CevlonService` headless supervisor, admin installer, gamepad navigation, tray integration, and encrypted credential storage |
| **Web PWA & Server Hub** | React PWA, Telegram Mini App, Home Assistant Ingress & OIDC SSO support, TV Studio, and optional Docker / `ha-cevlon` Add-on backend |
| **Nintendo Switch (CFW)** | Standalone `.nro`/optional `.nsp` (`libmpv` Jellyfin/YouTube/Music), background MQTT/Audio sysmodules + HUD overlay (inspired by [ErSeraph/switch-assistant](https://github.com/ErSeraph/switch-assistant), MIT), and optional [XorTroll/uLaunch](https://github.com/XorTroll/uLaunch) (GPL-2.0) Home Menu toggle — centralized in `FaserF/repo-template/switch-ulaunch/` |

Explore plugins and developer docs: [Plugins Overview](docs/plugins.md) · [Plugins Catalog](docs/reference/plugins-catalog.md) · [Plugin Architecture](docs/plugin-architecture.md) · [Developer Guide](docs/plugin-developer-guide.md) · [Example Plugins](plugins/examples/) · [MCPHub Domain Gateway](docs/MCPHUB_DOMAIN_GATEWAY.md)

---

## 📥 Downloads

Signed releases and checksums (`SHA256SUMS.txt`) are published on [GitHub Releases](https://github.com/FaserF/cevlon/releases):

| Artifact | Target | Notes |
| :--- | :--- | :--- |
| `Cevlon-v*-arm64.apk` | Android TV + Phone (`arm64-v8a`) | Recommended build for modern phones, tablets, and 64-bit TVs |
| `Cevlon-v*-arm64-fullfleet.apk` | Android (`arm64-v8a`) | Optional build with SMS/call automation and extended store backend |
| `Cevlon-v*-tv-armv7.apk` | Legacy 32-bit Android TV | Leanback TV build without phone-only services |
| `Cevlon-windows-x64.exe` / `-portable.zip` | Windows 10/11 | Desktop installer and portable archive with bundled `libmpv` |
| `Cevlon-Switch-*.zip` / `cevlon-tv-*.nro` | Nintendo Switch CFW | Published on stable releases (optional `.nsp` when `SWITCH_PROD_KEYS` is set) |
| `ghcr.io/faserf/cevlon-hub:latest` | Docker (`amd64`, `arm64`) | Self-hosted hub backend and Web PWA |

---

## 🚀 Quickstart

### 1. Docker Compose (Web PWA & Hub)

```bash
mkdir -p ./data/import
cp runtime-config/server-config.example.yaml ./data/import/server-config.yaml
docker compose -f docker-compose.example.yml up -d
```

Open `http://127.0.0.1:8198` to complete the first-run Setup Wizard (choose a preset, instance name, locale, auth mode, and optional integration URLs).

### 2. Android TV / Phone & Windows

Download the matching APK or Windows installer from [GitHub Releases](https://github.com/FaserF/cevlon/releases) and follow the first-run Setup Wizard. For runtime provisioning via ADB or building from source, see the [Setup Guide](SETUP.md) and [ADB Settings Reference](docs/adb-settings.md).

### 3. Setup Profiles & Hardware Sizing

- **[Minimum Generic Setup](SETUP.md#minimum-generic-setup):** Zero external services required — run any single client (`minimal_standalone`) or add the single-container Hub (`default`).
- **[Recommended Setup](SETUP.md#recommended-setup):** Core 10-pillar ecosystem uniting Cevlon Hub, Home Assistant, `hass-oidc-server` SSO, MQTT, Jellyfin/Seerr, Hermes AI, OmniRoute, MCPHub, Tailscale/Headscale, and OpenWrt/ShieldDNS/Paperless-ngx.
- **[Hardware Recommendations](SETUP.md#hardware-recommendations):** Generic Minimum vs. Recommended specs for the **Self-Hosted Hub Server** and **Android TV / Google TV** clients.

---

## 📖 Documentation

| Guide | Contents |
| :--- | :--- |
| [Docs Hub](docs/index.md) | Complete categorized documentation index |
| [Setup Guide](SETUP.md) | Recommended vs. minimum setups, hardware sizing, HA OIDC SSO, backups & building from source |
| [Architecture](ARCHITECTURE.md) | Module layout, shared packages, and security policy |
| [Features & Virtual Apps](docs/features-and-virtual-apps.md) | Virtual apps catalog, navigation, TV Studio, deep links, and App Links |
| [Integrations & Interfaces](docs/integrations-and-interfaces.md) | Network/cloud connectors, Home Assistant, OIDC SSO, Cast, and Phone Link |
| [Native Android Capabilities](docs/native-android-capabilities.md) | Quick Settings tiles, widgets, DreamServices, Assistant, and Auto |
| [Web PWA & Server Hub](docs/web-and-server-hub.md) | Web PWA, hub backend, OIDC SSO, feature flags, and Docker deployment |
| [Docker Stacks](docker/README.md) | Sanitized Compose stacks for Hub, Hermes, MCPHub, OmniRoute, AGX, and Headscale |
| [MCPHub Domain Gateway](docs/MCPHUB_DOMAIN_GATEWAY.md) | OIDC RS256 and read/write domain-scoped MCP gateway |
| [Cinema, Music, Video & Cast](docs/cinema-music-video-cast.md) | Playback pipeline, shaders, HDR/DV, Music Hub, and Cast |
| [Windows Desktop](docs/windows-desktop.md) | Compose Desktop, `libmpv`, display matching, and packaging |
| [Linux TV OS](docs/linux-tv-os.md) | Minimal Wayland HDMI TV OS image, Debian packages, and Companion remote |
| [Plugins & Catalog](docs/plugins.md) | Plugin architecture, developer guide, and built-in catalog |
| [HA Protocol](docs/home-assistant-protocol.md) · [Examples](docs/home-assistant-examples.md) | WebSocket protocol, notifications, and dashboard examples |
| [Kids Profiles](docs/kids-profiles.md) · [Themes](docs/themes.md) · [Backup](docs/backup.md) | Household setup, custom themes, and backup archives |

---

## 🤝 Contributing

Bug reports and pull requests are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md) for local checks, release guidelines, and automated PR review commands.

## ❤️ Support

If you find this project useful:

<div align="center">

[![GitHub Sponsors](https://img.shields.io/badge/Sponsor%20on-GitHub-%23EA4AAA?style=for-the-badge&logo=github-sponsors&logoColor=white)](https://github.com/sponsors/FaserF)&nbsp;&nbsp;
[![PayPal](https://img.shields.io/badge/Donate%20via-PayPal-%2300457C?style=for-the-badge&logo=paypal&logoColor=white)](https://paypal.me/FaserF)

</div>

## 📄 License

Licensed under **[GPL-3.0-only](https://github.com/FaserF/cevlon/blob/main/LICENSE)** (see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)). Built on upstream [alphasixtyfive/flick-tv](https://github.com/alphasixtyfive/flick-tv) and maintained by [@FaserF](https://github.com/FaserF).

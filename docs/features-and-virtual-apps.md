---
title: Features & Virtual Apps Catalog
description: Complete catalog of all {{virtual_apps.total}} Virtual Apps, {{plugins.total}} modular plugins, navigation surfaces, overlays, and deep links.
group: Start Here
order: 10
---

**Cevlon** (`de.fabiseitz.launcher`, `GPL-3.0-only`) ships **{{virtual_apps.total}} Virtual Apps**, **{{plugins.summary}}**, home/network/cloud connectors, the Generic PWA Host (`pwa-apps`), and native OS integrations across Android TV, Smartphones, Windows Desktop, and Web PWA.

> **Live plugin catalog:** See the auto-generated [Built-In Plugins Catalog](reference/plugins-catalog.md) or browse the [Interactive Plugin Store](https://faserf.github.io/cevlon/store/).

## Platform Surfaces

| Surface | Interaction Model | Key Capabilities |
| :--- | :--- | :--- |
| **Android TV / Google TV** | 10-ft D-Pad · Floating Glass Pill bar · `TV_TONAL_GLASS` | Home dock, Smart Feed, Movies & TV, HA drawer, Hermes AI, Cinema (`libmpv`), Music, Video, Profiles & Kids Mode, Ambilight |
| **Android Phone / Tablet** | Material 3 Expressive · Adaptive Glass · Predictive Back | Launcher Home, Universal Search, Virtual Apps, Phone Link, TV Remote, Cast Sender, NFC Handoff, QS Tiles, Glance Widgets |
| **Windows Desktop** | Compose Desktop · Persistent rail · `XInput` gamepad | Bundled `libmpv-2.dll`, Music, Store/WinGet, Streaming, Messages, Google Home, Agents, Hermes, TV Remote, DPAPI vault |
| **Web PWA / Telegram** | React 19 + Vite + Tailwind v4 · HA Ingress | Overview, Media/Cinema/Video/Radio, Smart Home, Routine Studio, Hermes, Comms, Agents, Plugins Sync, Cast Receiver |

<div class="wt-doc-shots">
  <figure>
    <img src="assets/screenshots/tv-home-assistant.webp" alt="Android TV Home Assistant drawer" loading="lazy" />
    <figcaption>Android TV — Home Assistant drawer &amp; live entity controls</figcaption>
  </figure>
  <figure>
    <img src="assets/screenshots/phone-media.webp" alt="Android Phone Media Hub" loading="lazy" />
    <figcaption>Android Phone — Unified Media Hub</figcaption>
  </figure>
</div>

## Core Virtual Apps (13)

| App & ID | Form Factors & Offline | Purpose & Aliases |
| :--- | :--- | :--- |
| **Settings**<br>`settings` · `faserf-app://settings` | Phone + TV · Offline | Unified OS, Launcher, Cinema, Video Bridge, Cast, Servers & Plugins. Alias: `central_settings` |
| **Remote**<br>`tv_remote` · `faserf-app://tv_remote` | Phone (+ TV host) · Offline | Dual-transport TV companion (`:8765` WS + Wireless ADB): D-Pad, touchpad, APK sideload & tweaks |
| **Media**<br>`media` · `faserf-app://media` | Phone + TV · Offline | Cinema (`libmpv`), 4-tier Video Bridge, Streaming Hub, Live TV EPG, Seerr & Offline Downloads |
| **Music**<br>`music` · `faserf-app://music` | Phone + TV · Online | Spotify, YT Music, Jellyfin/Emby, SoundCloud & Radio with synced lyrics, SponsorBlock & Cast Queue |
| **Shorts**<br>`shorts` · `faserf-app://shorts` | Phone · Online | Vertical feed for Shorts, Reels & TikTok with focus/wellbeing limits |
| **Hermes**<br>`hermes` · `faserf-app://hermes` | Phone + TV · Offline | AI Command Center & launcher for Hermes domain apps and device vitals |
| **Agents**<br>`agents` · `faserf-app://agents` | Phone + TV · Online | Antigravity fleet control center, native chat, quota failover & Android 17 AVF node control |
| **Plugins**<br>`integrations` · `faserf-app://integrations` | Phone + TV · Offline | Connected servers, home/network/cloud connectors, plugins & extensions |
| **Updates**<br>`updates` · `faserf-app://updates` | Hidden alias · Offline | Fleet & launcher updates, release notes & channel manager |
| **Store**<br>`store` · `faserf-app://store` | Phone + TV · Offline | F-Droid, GitHub Releases, Play intents, WinGet, Official Plugins, Audio Extensions & AI Studio |
| **Messages**<br>`messaging_hub` · `faserf-app://messaging-hub` | Phone + TV · Offline | Unified WhatsApp, Telegram & Signal inbox with privacy blur & Kids blocking |
| **Google Home**<br>`google_home` · `faserf-app://google-home` | Phone + TV · Online | Merged Google Home + Home Assistant rooms/devices, Matter commissioning & Gemini for Home |
| **Cloud Phone**<br>`virtual_android` · `faserf-app://virtual-android` | Phone · Online | Remote virtual Android screen stream, installed apps & notification bridge (hidden until configured) |

## Hermes Domain Virtual Apps (11)

| App & Package | Category & Offline | Purpose |
| :--- | :--- | :--- |
| **Chats**<br>`de.faserf.virtual.hermes.chats` | Assistant · Offline | Specialist AI chat threads synced with Telegram, live event stream & `ActionReceipt` Undo |
| **Monitor**<br>`de.faserf.virtual.hermes.monitor` | Fleet · Online | Live services, Docker/Komodo stacks, cron actions & health |
| **Routines**<br>`de.faserf.virtual.hermes.automations` | Fleet · Offline | Visual Routine Studio (`LocalAutomationStore`), launcher toggles, scenes & schedules |
| **News**<br>`de.faserf.virtual.hermes.news` | Knowledge · Offline | Personalized feed, reader view, bookmarks & Save to Memory |
| **Coding**<br>`de.faserf.virtual.hermes.coding` | Fleet · Online | Hidden shortcut (`faserf-app://agents?tab=coding`) into Unified Agents Hub |
| **Agora**<br>`de.faserf.virtual.hermes.agora` | Assistant · Online | Hidden shortcut (`faserf-app://agents?tab=agora`) into Unified Agents Hub (Council & Kanban) |
| **Memory**<br>`de.faserf.virtual.hermes.memory` | Knowledge · Offline | Hybrid RAG search/notes, Pinned, OpenWiki & Action Receipts (`Undo / Rollback`) |
| **Finance**<br>`de.faserf.virtual.hermes.finance` | Lifestyle · Online | Portfolio X-Ray, cashflow, Beleg-OCR tax classifier & Trading Sentinel alerts |
| **NexScore**<br>`de.faserf.virtual.nexscore` | Gaming · Offline | 29 games & couch boards, Jackbox QR controller, deals/wishlist & career |
| **OmniDesk**<br>`de.faserf.virtual.hermes.omnidesk` | Fleet · Offline | 8000 Hz keyboard control, Desk Glow & Ambilight tuning |
| **Web Apps**<br>`de.faserf.virtual.hermes.pwa` | Web · Offline | Generic PWA Host for self-hosted web panels & pinned shortcuts |

## TV Navigation & Default Dock (12 Slots)

- **Top Bar:** `Start · Media · Music · Home · Hermes · Widgets` (Liquid-Glass pill styling)
- **Home Tabs:** `For You` · `Movies & TV` · `Home Assistant` · `Hermes AI` · `Apps`

| Slot | Default App / Fallback | Slot | Default App / Fallback |
| :---: | :--- | :---: | :--- |
| 1 | Settings Virtual App | 7 | Store Virtual App |
| 2 | Media/Cinema → Jellyfin → Emby → Netflix | 8 | ZDF |
| 3 | Music Virtual App | 9 | ARD |
| 4 | Video Virtual App | 10 | Twitch |
| 5 | Disney+ | 11 | SoundCloud |
| 6 | Prime Video | 12 | Hermes Virtual App |

> **Managed Icon Suppression:** When native hubs (`Media`, `Music`, `Video`) are active, duplicate raw backend icons (YouTube, SmartTube, Spotify, YT Music) are automatically hidden from the TV app grid.

## Utility Overlays & Deep Links

- **System Overlays:** Setup Wizard, QR SSO Login, Wallpaper & Style, Home Channels Manager, Routine Studio, Notification Blocker, AI Notification Hub, PWA Manager, Diagnostics, Tailscale, DBF Departures, and SHA-256 verified OTA update modals.
- **Custom URL Scheme:** `faserf-app://<id>` (e.g. `faserf-app://settings`, `faserf-app://media`, `faserf-app://music`, `faserf-app://routines`, `faserf-app://agents?tab=coding`).

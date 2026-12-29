---
title: Features & Virtual Apps Catalog
description: Complete catalog of all {{virtual_apps.total}} Virtual Apps, {{plugins.total}} modular plugins, navigation surfaces, overlays, and deep links.
group: Start Here
order: 10
---

**Cevlon** (`de.fabiseitz.launcher`, `GPL-3.0-only`) ships **{{virtual_apps.summary}}**, **{{plugins.summary}}**, home/network/cloud connectors, the Generic PWA Host (`pwa-apps`), and native OS integrations across Android TV, Smartphones, Windows Desktop, and Web PWA.

> **Live plugin catalog:** See the auto-generated [Built-In Plugins Catalog](reference/plugins-catalog.md) or browse the [Interactive Plugin Store](https://faserf.github.io/Cevlon/store/).

## Platform Surfaces

| Surface | Interaction Model | Key Capabilities |
| :--- | :--- | :--- |
| **Android TV / Google TV** | 10-ft D-Pad · Floating Glass Pill bar · `TV_TONAL_GLASS` | Home dock, Smart Feed, Movies & TV, HA drawer, Hermes AI, Cinema (`libmpv`), Netflix-style Up-Next preloading, gapless Music, Video, Profiles & Kids Mode |
| **Android Phone / Tablet** | Material 3 Expressive · Adaptive Glass · Predictive Back | Launcher Home, Universal Search, Virtual Apps, Phone Link, TV Remote, Cast Sender, NFC Handoff, QS Tiles, Glance Widgets |
| **Windows Desktop** | Compose Desktop · Persistent rail · `XInput` gamepad | Bundled `libmpv-2.dll`, Netflix-style Up-Next preloading, gapless Music, Store/WinGet, Streaming, Messages, Google Home, Agents, Hermes, TV Remote, DPAPI vault |
| **Web PWA / Telegram** | React 19 + Vite + Tailwind v4 · HA Ingress | Overview, Media/Cinema/Video/Radio with smart preloading & Up-Next shrink transitions, Smart Home, Routine Studio, Hermes, Comms, Agents, Plugins Sync, Cast Receiver |

<div class="wt-doc-shots">
  <figure>
    <img src="assets/screenshots/tv-home-assistant.webp" alt="Android TV Home Assistant drawer" loading="lazy" />
    <figcaption>Android TV — Home Assistant drawer &amp; live entity controls</figcaption>
  </figure>
  <figure>
    <img src="assets/screenshots/web-media-dark.webp" alt="Web Hub Media & Cinema view" loading="lazy" />
    <figcaption>Web Hub — Cinema &amp; Music with smart preloading</figcaption>
  </figure>
</div>

## Core Virtual Apps (15)

| App & ID | Form Factors & Offline | Purpose & Deep Link |
| :--- | :--- | :--- |
| **Settings**<br>`settings` | Phone + TV · Offline | Unified OS, Launcher, Cinema, Video Bridge, Cast, Servers & Plugins (`cevlon://settings`) |
| **Remote**<br>`tv_remote` | Phone (+ TV host) · Offline | Dual-transport TV companion (`:8765` WS + Wireless ADB): D-Pad, touchpad, APK sideload & tweaks (`cevlon://tv_remote`) |
| **Media**<br>`media` | Phone + TV · Offline | Cinema (`libmpv`), 4-tier Video Bridge, Streaming Hub, Live TV EPG, Seerr & Offline Downloads (`cevlon://media`) |
| **Music**<br>`music` | Phone + TV · Online | Gapless-first dual-deck audio, Spotify, YT Music, Jellyfin/Emby, SoundCloud, Radio & synced lyrics (`cevlon://music`) |
| **Shorts**<br>`shorts` | Phone · Online | Vertical feed for Shorts, Reels & TikTok with focus/wellbeing limits (`cevlon://shorts`) |
| **Hermes**<br>`hermes` | Phone + TV · Offline | AI Command Center & launcher for Hermes domain apps and device vitals (`cevlon://hermes`) |
| **Agents**<br>`agents` | Phone + TV · Online | Antigravity fleet control center, native chat, quota failover & AVF node control (`cevlon://agents`) |
| **Plugins**<br>`integrations` | Hidden alias · Offline | Connected servers, home/network/cloud connectors, plugins & extensions (`cevlon://integrations`) |
| **Updates**<br>`updates` | Hidden alias · Offline | Fleet & launcher updates, release notes & channel manager (`cevlon://updates`) |
| **Store**<br>`store` | Phone + TV · Offline | F-Droid, GitHub Releases, Play intents, WinGet, Official Plugins, Audio Extensions & AI Studio (`cevlon://store`) |
| **Messages**<br>`messaging_hub` | Phone + TV · Offline | Unified WhatsApp, Telegram & Signal inbox with privacy blur & Kids blocking (`cevlon://messaging-hub`) |
| **Google Home**<br>`google_home` | Phone + TV · Online | Merged Google Home + Home Assistant rooms/devices, Matter commissioning & Gemini for Home (`cevlon://google-home`) |
| **Cloud Phone**<br>`virtual_android` | Phone · Online | Remote virtual Android screen stream, installed apps & notification bridge (`cevlon://virtual-android`) |
| **NexScore**<br>`nexscore` | Phone + TV · Offline | 29 games & couch boards, Jackbox QR controller, deals/wishlist & career (`cevlon://nexscore`) |
| **Transit**<br>`transit` | Phone + TV · Online | Live DBF departures, GPS nearby stops & Bahn-Vorhersage connection planner (`cevlon://transit`) |

## Hermes Domain Virtual Apps (10)

| App & Package | Category & Offline | Purpose |
| :--- | :--- | :--- |
| **Chats**<br>`de.faserf.virtual.hermes.chats` | Assistant · Offline | Specialist AI chat threads synced with Telegram, live event stream & `ActionReceipt` Undo |
| **Monitor**<br>`de.faserf.virtual.hermes.monitor` | Fleet · Online | Live services, Docker/Komodo stacks, cron actions & health |
| **Routines**<br>`de.faserf.virtual.hermes.automations` | Fleet · Offline | Visual Routine Studio (`LocalAutomationStore`), launcher toggles, scenes & schedules |
| **News**<br>`de.faserf.virtual.hermes.news` | Knowledge · Offline | Personalized feed, reader view, bookmarks & Save to Memory |
| **Coding**<br>`de.faserf.virtual.hermes.coding` | Fleet · Online | Hidden shortcut (`cevlon://agents?tab=coding`) into Unified Agents Hub |
| **Agora**<br>`de.faserf.virtual.hermes.agora` | Assistant · Online | Hidden shortcut (`cevlon://agents?tab=agora`) into Unified Agents Hub (Council & Kanban) |
| **Memory**<br>`de.faserf.virtual.hermes.memory` | Knowledge · Offline | Hybrid RAG search/notes, Pinned, OpenWiki & Action Receipts (`Undo / Rollback`) |
| **Finance**<br>`de.faserf.virtual.hermes.finance` | Lifestyle · Online | Portfolio X-Ray, cashflow, Beleg-OCR tax classifier & Trading Sentinel alerts |
| **OmniDesk**<br>`de.faserf.virtual.hermes.omnidesk` | Fleet · Offline | 8000 Hz keyboard control, Desk Glow & Ambilight tuning |
| **Web Apps**<br>`de.faserf.virtual.hermes.pwa` | Web · Offline | Generic PWA Host for self-hosted web panels & pinned shortcuts |

## Optional Plugin Sub-Apps (2)

| App & Package | Form Factors | Purpose |
| :--- | :--- | :--- |
| **SwitchCraft**<br>`de.faserf.virtual.switchcraft` | Phone / Desktop | Silent installer packaging, WinGet & Intune tools (`cevlon://switchcraft`) |
| **Morphe**<br>`de.faserf.virtual.morphe` | Phone | Managed APK patching, updates & fleet sync |

## Deep Links

- **Primary URI Scheme:** `cevlon://<id>` (e.g. `cevlon://settings`, `cevlon://media`, `cevlon://music`, `cevlon://transit`, `cevlon://nexscore`, `cevlon://routines`, `cevlon://agents?tab=coding`)
- **Legacy Alias Scheme:** `faserf-app://<id>` remains supported for backwards compatibility.

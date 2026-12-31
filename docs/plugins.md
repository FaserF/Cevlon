---
title: "Plugins Standard & Store Hub"
description: "Unified Plugin Store, lifecycle, sandboxes, and encrypted Fleet Sync for all {{plugins.total}} plugins."
group: "Plugins & Integrations"
order: 50
---

# Cevlon Plugins & Unified Store

<div class="wt-doc-shots wt-doc-shots--phone">
  <figure><img src="assets/screenshots/phone-store-plugins.webp" alt="Plugin Store on Android" loading="lazy" /><figcaption>Unified Store &amp; Plugins</figcaption></figure>
  <figure><img src="assets/screenshots/phone-integrations.webp" alt="Integrations Hub on Android" loading="lazy" /><figcaption>Integrations Hub</figcaption></figure>
</div>

[![Open Store in Cevlon](https://img.shields.io/badge/Open%20Store-Cevlon-0284c7?style=flat-square)](https://faserf.github.io/Cevlon/my/?redirect=store)

> **Live Marketplace & Docs (Single SSoT):** Browse all plugins, audio extensions, SDK examples, **Custom GitHub Repos**, changelogs, and formatted docs at **[faserf.github.io/Cevlon/store/](https://faserf.github.io/Cevlon/store/)**.
> **Universal App Links (`/my/`):** Share plugin & custom-repo install links via **[faserf.github.io/Cevlon/my/](https://faserf.github.io/Cevlon/my/)** (canonical scheme: `faserf-app://`).
> **Centralized Tooling (`v12.x`):** Validation, deterministic catalog generation, git-log changelog generation, scaffolding, and starter templates live in `FaserF/repo-template` (`reusable-plugins.yml@v12`, `templates/launcher-plugin/`, `scripts/generate_plugins_catalog.py`). Legacy schemas `v1.0` and `v2.0` are dropped.

Cevlon (`GPL-3.0-only`) is built on a **Core Runtime + Modular Plugin** architecture
(`schema_version: "2.1"`, HA-style internal system plugins) spanning **Android TV**, **Android Phones & Tablets**, **Windows Desktop**,
and **Web PWA / Hub Server**.

All **89 official modular plugins** (`68` primary + `10` `notification_source` + `7` `update_source` + `4` `autonomous_assistant`) ship with `builtin: true`. **4** plugins are core/non-removable (`app-store`, `backup`, `diagnostics` with `core_protected: true, removable: false`, plus `nexscore` with `removable: false`); **65** plugins are default-on
(`default_enabled: true`, `removable: true`); and **20** plugins are opt-in (`availability: "opt_in"`,
`default_enabled: false`, `removable: true`): `antigravity`, `calendar-sync`, `chat-webhooks`, `cloudflare`, `docker-host`, `eye-care-wellbeing`, `focus-dnd`, `ha-foodsharing-alerts`, `ha-kadermanager-events`,
`ha-mail-hub-notify`, `ha-mydealz-deals`, `morphe`, `nextcloud`, `omnidesk-peripherals`, `smtp-outbound`, `switchcraft`, `update-source-morphe`, `vaultwarden`, `webhook-generic`, and `wiki-js`.

---

## Repository Layout (`plugins/`)

```text
plugins/
├── repository.json                # Schema v2.1 index (89 official plugins, channels, extensions)
├── audio-extensions/
│   └── index.json                 # First-party audio source & bridge catalog
├── examples/                      # 4 runnable schema v2.0 reference plugins (plugin.js + manifest)
│   ├── hello-virtual-app/
│   ├── custom-audio-provider/
│   ├── custom-media-connector/
│   └── custom-rest-interface/
└── <slug>/
    ├── config.yaml                # v2.0 metadata, kind, platforms, facets, options, schema, secrets
    ├── DOCS.md                    # User configuration guide
    ├── README.md                  # Short overview
    ├── icon.svg                   # Vector icon
    └── translations/
        ├── en.yaml                # English labels & descriptions
        └── de.yaml                # German labels & descriptions (100% key parity)
```

---

## Official Plugin Groups (89 Official Plugins)

| Kind | Count | Included Plugins |
| :--- | :---: | :--- |
| **`hybrid`** | 12 | `media-hub`, `jellyfin`, `homeassistant`, `antigravity` (**opt-in**), `streaming-hub`, `messaging-hub`, `google-home`, `video-hub`, `hermes-ai`, `private-dns`, `dbf-transit`, `bahnvorhersage` |
| **`virtual_app`** | 10 | `seerr`, `app-store` (**core OS**), `shorts-hub`, `routines`, `tv-remote`, `virtual-android`, `integrations-hub`, `updates-hub`, `switchcraft` (**opt-in**), `nexscore` (**non-removable**) |
| **`interface`** | 18 | `mqtt-bridge`, `tailscale`, `paperless`, `shielddns`, `aegisbot`, `finance-hub`, `openwrt`, `morphe` (**opt-in**), `omniroute`, `calendar-sync` (**opt-in**), `chat-webhooks` (**opt-in**), `cloudflare` (**opt-in**), `docker-host` (**opt-in**), `nextcloud` (**opt-in**), `smtp-outbound` (**opt-in**), `vaultwarden` (**opt-in**), `webhook-generic` (**opt-in**), `wiki-js` (**opt-in**) |
| **`system_feature`** | 28 | `backup` (**core OS**), `diagnostics` (**core OS**), `universal-search`, `wallpaper-screensaver`, `themes`, `profiles`, `weather`, `phone-link`, `oidc-account-sync`, `tv-studio`, `pwa-apps`, `ambilight-spatial`, `eye-care-wellbeing`, `focus-dnd` (**opt-in**), `soundscapes`, `cast-handoff`, `notification-blocker`, `kids-profiles`, `omnidesk-peripherals` (**opt-in**), `scrum-board`, `timers-alarms`, `device-mesh`, `shared-sessions`, `radio-lyrics`, `companion-adb`, `search-source-google`, `search-source-instant-answers`, `search-source-local-files` |
| **`notification_source`** | 10 | `source-android-os`, `source-windows-os`, `source-redroid`, `source-ha-notifications`, `source-wellbeing`, `source-system-live`, `ha-mydealz-deals` (**opt-in**), `ha-foodsharing-alerts` (**opt-in**), `ha-mail-hub-notify` (**opt-in**), `ha-kadermanager-events` (**opt-in**) |
| **`update_source`** | 7 | `update-source-launcher-ota`, `update-source-android-system`, `update-source-launcher-plugins`, `update-source-apps`, `update-source-morphe` (**opt-in**), `update-source-homeassistant`, `update-source-jellyfin` |
| **`autonomous_assistant`** | 4 | `action-loop-assistant`, `noise-janitor-digest`, `otp-parcel-extractor`, `smart-reply-drafter` |

### Lifecycle Split

- **Core OS / Non-Removable (`4`):** `app-store`, `backup`, `diagnostics` (`core_protected: true`, `removable: false`), `nexscore` (`removable: false`, `default_enabled: true`)
- **Default-On (`65`):** `default_enabled: true`, `removable: true`
- **Opt-In (`20`):** `antigravity`, `calendar-sync`, `chat-webhooks`, `cloudflare`, `docker-host`, `eye-care-wellbeing`, `focus-dnd`, `ha-foodsharing-alerts`, `ha-kadermanager-events`, `ha-mail-hub-notify`, `ha-mydealz-deals`, `morphe`, `nextcloud`, `omnidesk-peripherals`, `smtp-outbound`, `switchcraft`, `update-source-morphe`, `vaultwarden`, `webhook-generic`, `wiki-js` (`availability: "opt_in"`, `default_enabled: false`)

See the complete table in [Built-In Plugins Catalog](reference/plugins-catalog.md).

---

## 4-Platform Support Matrix

| Surface | ID | Notes |
| :--- | :--- | :--- |
| **Android TV / Google TV** | `android_tv` | 10-ft D-Pad leanback experience (`ambilight-spatial`, `kids-profiles`, `morphe` opt-in, `nexscore` opt-in, `pwa-apps`, media & home hubs) |
| **Android Phone / Tablet** | `android_phone` | Material 3 Expressive (`notification-blocker`, `tv-remote`, `kids-profiles`, `morphe` opt-in, `nexscore` opt-in, `pwa-apps`) |
| **Windows Desktop** | `windows` | Compose Desktop + `libmpv-2.dll` (`omnidesk-peripherals` opt-in, `switchcraft` opt-in, `nexscore` opt-in, `ambilight-spatial`, `pwa-apps`) |
| **Web PWA / Hub Server** | `web` | React 19 PWA & HA Ingress (`pwa-apps`, `nexscore` opt-in, remote-relay UIs for `switchcraft`/`morphe`/`omnidesk-peripherals`, media, smart home & AI) |

---

## Embedded Sandboxes & Fleet Sync

- **Android & Windows Desktop:** Pure-JVM **Mozilla Rhino `1.7.15`** in interpreted mode (`optimizationLevel = -1`)
  with strict `ClassShutter`, `250,000` instruction cap, `5 s` timeout, and domain-allowlisted `http.fetch`.
- **Server Host:** Python extension sandbox (`server/media_hub/extensions/sandbox.py`) and unified JS plugin runtime (`server/hermes_hub/js_plugin_runtime.py`).
- **Bidirectional Fleet Sync:** `PluginFleetSyncEngine` synchronizes versions (highest SemVer wins), options,
  domain approvals, soft-uninstall LWW tombstones, and **AES-256-GCM** / **HKDF-SHA256** E2EE secrets via
  `GET/POST /api/v1/plugins/sync`.

---

## Validation & Scaffolding

```bash
python3 scripts/validate-plugins.py
python3 scripts/generate-plugins-catalog.py --check
python3 scripts/scaffold-plugin.py --self-test
```

## Developer & Architecture Documentation

- [Plugin Architecture](plugin-architecture.md) — Core runtime, modular plugins, tombstones & E2EE secrets
- [Plugin Developer Guide](plugin-developer-guide.md) — Scaffolding, sandbox rules, testing & publishing
- [Plugin SPI v2.1 Reference](plugin-spi-reference.md) — Schema fields, HA-style `integration_type`, `iot_class`, `quality_scale`, `entities`, `actions`, `events` & 6 facets
- [Built-In Plugins Catalog](reference/plugins-catalog.md) — Full listing of all 89 official plugins & 4 examples
- [Integrations & Interfaces](integrations-and-interfaces.md) — Connector APIs & transport security
- [Web PWA & Unified Server Hub](web-and-server-hub.md) — Server-side Node.js 24 sandbox & sync endpoints

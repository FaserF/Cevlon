# Apps & Stores Updater

## Overview

Unified app updater for GitHub Releases, Forgejo/Gitea, APKMirror/APKPure/Uptodown/F-Droid, Antigravity manual APK monitoring, SmartTube, Eden, and custom sources.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `update-source-apps` |
| **Schema Version** | `2.1` |
| **Kind** | `update_source` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_polling` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:update-source-apps` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `update_source` |

## Prerequisites & Setup

1. No API key required for public GitHub Releases, Forgejo/Gitea, or F-Droid feeds.
2. Grant **Install unknown apps** (or Shizuku/Root silent installer permissions) on Android to install discovered APK updates.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Check GitHub, Forgejo, App Stores, and custom sources. |
| `monitor_antigravity_manual` | `bool` | `true` | Manually monitor Google Antigravity split-APK releases via APKMirror/Store. |
| `enable_github` | `bool` | `true` | Track apps distributed via GitHub Releases. |
| `enable_forgejo` | `bool` | `true` | Track apps distributed via Forgejo/Gitea instances. |
| `enable_stores` | `bool` | `true` | Track APKMirror, APKPure, Uptodown, and F-Droid sources. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `update.managed_apps` | GitHub Releases, Forgejo/Gitea, and F-Droid managed app updates (installed_version, latest_version, skipped_version, in_progress, release_summary, release_url, auto_update, can_backup, supported_features) |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `update.check` | Trigger an immediate update check across this provider |
| `update.install` | Install an available update (fields: item_id: str, version?: str, backup?: bool) |
| `update.skip` | Skip the currently offered version (fields: item_id: str) |
| `update.clear_skipped` | Clear a previously skipped version (fields: item_id: str) |
| `update.release_notes` | Fetch full release notes markdown for an update item (fields: item_id: str) |

## Events

- `cevlon.update_available`
- `cevlon.update_installed`
- `cevlon.update_skipped`

## Hub REST API (HA Update Parity)

- `GET /api/v1/updates/items` — Returns items plus HA-compatible `entity_state` (`installed_version`, `latest_version`, `skipped_version`, `in_progress`, `release_summary`, `release_url`, `auto_update`, `can_backup`, `supported_features`).
- `POST /api/v1/updates/check` — Trigger immediate check across update providers.
- `POST /api/v1/updates/items/{item_id}/install` — Install update with optional `{"backup": true, "version": "..."}`.
- `POST /api/v1/updates/items/{item_id}/skip` / `/clear-skip` — Skip or un-skip the offered version.
- `GET /api/v1/updates/items/{item_id}/release-notes` — Retrieve full release notes markdown.

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Apps & Stores Updater**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`update-source-apps`), Hub API, and Fleet Sync.

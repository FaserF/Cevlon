# Android OS & Stores

## Overview

Tracks Android / Android TV OS OTA, Google Play System (Mainline), Play Store client, Play Store apps, and Aurora Store updates.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `update-source-android-system` |
| **Schema Version** | `2.1` |
| **Kind** | `update_source` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_polling` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:update-source-android-system` |
| **Platforms** | Android TV, Android Phone & Tablet |
| **Facets** | `update_source` |

## Prerequisites & Setup

1. No server configuration required; checks Android OS OTA, Play System, Play Store, and Aurora Store update availability directly on device.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Monitor OS OTA, Mainline, Play Store, and Aurora Store. |
| `track_os_ota` | `bool` | `true` | Check system firmware and security patch status. |
| `track_play_system` | `bool` | `true` | Check Google Play System (Mainline) module status. |
| `track_play_store` | `bool` | `true` | Monitor Play Store client and app updates. |
| `track_aurora_store` | `bool` | `true` | Monitor Aurora Store installation and launch updates. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `update.android_system` | Android OS OTA, Play System, Play Store, and Aurora Store update status (installed_version, latest_version, skipped_version, in_progress, release_summary, release_url, auto_update, can_backup, supported_features) |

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

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Android OS & Stores**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet.
- Managed via **Store → Installed Plugins** (`update-source-android-system`), Hub API, and Fleet Sync.

# Updates Hub

## Overview

Central update tracker for launcher releases, installed plugins, audio extensions, and fleet devices.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `updates-hub` |
| **Schema Version** | `2.1` |
| **Kind** | `virtual_app` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_polling` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:updates-hub` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `virtual_app`, `home_shelves` |

## Prerequisites & Setup

1. No external account required; enable the desired `update-source-*` plugins to track updates across apps, plugins, and servers.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable updates hub for Updates Hub. |
| `auto_check_hours` | `int(1,168)` | `12` | Configure check interval (h) for Updates Hub. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `update.*` | All registered update sources across Cevlon Hub, apps, plugins, HA, and Jellyfin (installed_version, latest_version, skipped_version, in_progress, release_summary, release_url, auto_update, can_backup, supported_features) |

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

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Updates Hub**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`updates-hub`), Hub API, and Fleet Sync.

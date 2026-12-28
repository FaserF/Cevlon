# Jellyfin Updates

## Overview

Monitors Jellyfin plugin updates (and optional server release checks) across all configured Jellyfin servers with restart-aware install and Home Assistant export.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `update-source-jellyfin` |
| **Schema Version** | `2.1` |
| **Kind** | `update_source` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_polling` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:update-source-jellyfin` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `update_source` |

## Prerequisites & Setup

1. Requires a reachable Jellyfin server. Uses the `jellyfin` plugin connection by default.
2. Set `jellyfin_url_override` and vault secret `api_key_override` only if tracking a separate Jellyfin instance.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Show Jellyfin plugin and server updates inside the central updater. |
| `check_server_update` | `bool` | `true` | Compare each Jellyfin server version against latest official Jellyfin releases on GitHub. |
| `auto_restart_after_update` | `bool` | `false` | Automatically trigger POST /System/Restart after installing a plugin update. |
| `include_up_to_date` | `bool` | `false` | Show installed Jellyfin plugins that currently have no pending update. |
| `plugin_exclude_globs` | `str` | `""` | Comma-separated plugin name or ID glob patterns to exclude. |
| `jellyfin_url_override` | `url` | `""` | Optional override URL; leave empty to monitor all configured Cinema Jellyfin servers. |

## Secrets

| Key | Description |
| :--- | :--- |
| `api_key_override` | Optional Jellyfin API key override; leave empty to reuse configured server credentials. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `update.jellyfin_*` | Jellyfin server and plugin update entities (installed_version, latest_version, skipped_version, in_progress, release_summary, release_url, auto_update, can_backup, supported_features) |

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

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Jellyfin Updates**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`update-source-jellyfin`), Hub API, and Fleet Sync.

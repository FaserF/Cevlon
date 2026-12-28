# Home Assistant Updates

## Overview

Integrates all Home Assistant update.* entities with live WebSocket progress, full release notes, release URLs, versions, backup toggle, skip/clear_skip, and loop prevention.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `update-source-homeassistant` |
| **Schema Version** | `2.1` |
| **Kind** | `update_source` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_polling` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:update-source-homeassistant` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `update_source` |

## Prerequisites & Setup

1. Requires a reachable Home Assistant instance. Uses the `homeassistant` plugin connection by default.
2. Set `ha_url_override` and vault secret `access_token_override` only if targeting a separate Home Assistant server.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Show Home Assistant update.* entities inside the central updater. |
| `backup_before_update` | `bool` | `true` | Default backup flag when installing HA updates supporting backups. |
| `use_websocket` | `bool` | `true` | Stream live state_changed progress and fetch full release notes via /api/websocket. |
| `fetch_full_release_notes` | `bool` | `true` | Load complete Markdown changelogs via update/release_notes. |
| `include_up_to_date` | `bool` | `false` | Show HA update.* entities that currently have no pending update. |
| `entity_exclude_globs` | `str` | `""` | Comma-separated entity_id glob patterns to exclude. |
| `ha_url_override` | `url` | `""` | Optional override URL; leaves empty to reuse Home Assistant plugin credentials. |

## Secrets

| Key | Description |
| :--- | :--- |
| `access_token_override` | Optional Home Assistant long-lived access token override; leave empty to reuse Home Assistant plugin credentials. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `update.ha_*` | Home Assistant Core, OS, Supervisor, and add-on update entities (loop-safe export) (installed_version, latest_version, skipped_version, in_progress, release_summary, release_url, auto_update, can_backup, supported_features) |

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

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Home Assistant Updates**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`update-source-homeassistant`), Hub API, and Fleet Sync.

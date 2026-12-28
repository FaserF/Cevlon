# Morphe Updates

## Overview

Tracks Morphe Manager, MicroG RE, and Morphe Portal patched APKs with one-tap server rebuild action.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `update-source-morphe` |
| **Schema Version** | `2.1` |
| **Kind** | `update_source` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_polling` |
| **Quality Scale** | `internal` |
| **Availability** | `opt_in` |
| **Removable** | Yes |
| **Engine** | `native:update-source-morphe` |
| **Platforms** | Android TV, Android Phone & Tablet, Web PWA / Hub |
| **Facets** | `update_source` |

## Prerequisites & Setup

1. Opt in from the Plugin Store or enable the `faserf_default` preset.
2. Enable the `morphe` plugin (and `MORPHE_ENABLED=true` on the Hub if running server-side patch builds) to track Morphe build runs.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `false` | Track MicroG RE, Morphe Manager, and Morphe Portal builds. |
| `auto_check_runs` | `bool` | `true` | Display latest Morphe Portal rebuild status. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `update.morphe_builds` | Morphe video patcher build run status and available patched APKs (installed_version, latest_version, skipped_version, in_progress, release_summary, release_url, auto_update, can_backup, supported_features) |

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

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Morphe Updates**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`update-source-morphe`), Hub API, and Fleet Sync.

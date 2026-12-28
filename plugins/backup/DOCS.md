# Backup & Restore

## Overview

Core encrypted backup and restore system plugin managing launcher archives, Hub snapshots, exclusions, and integrity verification.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `backup` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `core_os` |
| **Removable** | No (core OS) |
| **Engine** | `native:backup` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Core OS plugin: pre-enabled and protected from removal.
2. On Hub deployments, backups are stored under `DATA_DIR/backups`; on clients, use **Settings → Device → Backup & restore**.
3. Archives exclude PINs, tokens, pairing keys, and Android folder grants by design.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Enable the core Backup & Restore system plugin. |
| `auto_backup_enabled` | `bool` | `false` | Create scheduled snapshots before major updates. |
| `retention_count` | `int(1,30)` | `5` | Maximum number of backup archives retained locally. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.cevlon_last_backup` | Timestamp, archive size, and source of the most recent verified backup |
| `binary_sensor.cevlon_backup_ready` | Ready state and writeability of the backup directory |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `backup.create` | Create a new backup archive excluding secrets and transient grants (fields: include_media?: bool, label?: str) |
| `backup.restore` | Restore settings and profiles from a verified backup archive (fields: backup_id: str) |
| `backup.list` | List available backup archives with checksums and timestamps |
| `backup.delete` | Delete a stored backup archive by identifier (fields: backup_id: str) |
| `backup.verify` | Verify archive checksum and manifest schema integrity (fields: backup_id: str) |

## Events

- `cevlon.backup_created`
- `cevlon.backup_restored`
- `cevlon.backup_failed`

## Hub REST API (System Plugin Control)

- `GET /api/v1/system-plugins/backup/state` — Retrieve live entity state snapshot.
- `POST /api/v1/system-plugins/backup/actions/{action}` — Invoke any action listed above.

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Backup & Restore**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`backup`), Hub API, and Fleet Sync.

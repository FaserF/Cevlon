# Diagnostics & Repairs

## Overview

Core system health, diagnostics bundle collection, and repairs registry mirroring Home Assistant system health and repairs.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `diagnostics` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `core_os` |
| **Removable** | No (core OS) |
| **Engine** | `native:diagnostics` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Core OS plugin: pre-enabled and protected from removal.
2. Access health summaries and redacted bundles via `/api/v1/system-plugins/diagnostics/state` or **Settings → System**.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Enable core system health checks and repairs tracking. |
| `redact_sensitive_fields` | `bool` | `true` | Always mask tokens, emails, and private endpoints in exports. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.cevlon_system_health` | Overall health state of Hub, Update Engine, and plugin registry |
| `sensor.cevlon_repairs_count` | Number of active unignored repair issues requiring attention |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `diagnostics.collect` | Collect a redacted diagnostics snapshot for troubleshooting (fields: include_plugins?: bool) |
| `diagnostics.check_health` | Run live health checks across core subsystems and plugins |
| `repairs.list` | List active and ignored repair items with severity and remediation hints |
| `repairs.ignore` | Mark a repair issue as ignored or unignored (fields: repair_id: str, ignore?: bool) |

## Events

- `cevlon.repair_created`
- `cevlon.repair_resolved`

## Hub REST API (System Plugin Control)

- `GET /api/v1/system-plugins/diagnostics/state` — Retrieve live entity state snapshot.
- `POST /api/v1/system-plugins/diagnostics/actions/{action}` — Invoke any action listed above.

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Diagnostics & Repairs**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`diagnostics`), Hub API, and Fleet Sync.

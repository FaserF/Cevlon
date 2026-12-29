# Shared Sessions & Guest Links

## Overview

Time-limited guest invite links and shared listening or viewing sessions managed centrally by Cevlon Hub.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `shared-sessions` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:shared-sessions` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Built into Cevlon Hub and active immediately with zero external setup.
2. State persists atomically under `$DATA_DIR/system_plugins_state.json`.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Allow creating and revoking guest invite links. |
| `guest_join_enabled` | `bool` | `true` | Permit guests to join active shared sessions via invite code. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.cevlon_shared_sessions_active` | Number of active shared session invites |
| `binary_sensor.cevlon_guest_join_enabled` | Whether guest session join is currently enabled |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `sessions.create_invite` | Create a shared session invite (fields: title: str, ttl_minutes?: int) |
| `sessions.list` | List active shared sessions and invite codes |
| `sessions.revoke` | Revoke an active shared session (fields: session_id: str) |

## Events

- `cevlon.shared_session_changed`

## Hub REST API (System Plugin Control)

```http
GET /api/v1/system-plugins/shared-sessions/state
POST /api/v1/system-plugins/shared-sessions/actions/{action}
```

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store -> Installed Plugins -> Shared Sessions & Guest Links**.
- Confirm the plugin is enabled and `$DATA_DIR` is writable if state changes do not persist across restarts.
- Check `GET /api/health` if the Hub API returns errors.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store -> Installed Plugins** (`shared-sessions`), Hub API, and Fleet Sync.

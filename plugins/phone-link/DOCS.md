# Phone Link

## Overview

Encrypted LAN & Hub phone companion bridge for notifications, clipboard, ring/locate, media controls, and screen streaming backed by phone-link-core.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `phone-link` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:phone-link` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Backed by `de.faserf:phone-link-core` for SHA-256 token verification, pairing PINs, and RPC method registry.
2. Pair clients with the rotating 6-digit PIN (10-minute TTL, 5-attempt lockout).
3. LAN server binds only to trusted local/overlay interfaces.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Enable LAN and Hub phone companion RPC bridge. |
| `auto_clipboard` | `bool` | `false` | Synchronize clipboard updates automatically across paired devices. |
| `pairing_ttl_minutes` | `int(2,30)` | `10` | Minutes a generated 6-digit pairing PIN stays valid. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.cevlon_phone_link_devices` | Count of paired Phone Link companion devices |
| `binary_sensor.cevlon_phone_link_connected` | True when at least one companion transport is paired or connected |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `phone_link.pair` | Register a paired companion device (fields: device_id: str) |
| `phone_link.status` | Return current pairing and transport connection status |
| `phone_link.ring` | Trigger find-my-device ring signal on a paired phone |
| `phone_link.clipboard_set` | Push clipboard text to a paired companion endpoint |

## Events

- `cevlon.phone_link_paired`
- `cevlon.phone_link_disconnected`
- `cevlon.phone_link_rpc`

## Hub REST API (System Plugin Control)

- `GET /api/v1/system-plugins/phone-link/state` — Retrieve live entity state snapshot.
- `POST /api/v1/system-plugins/phone-link/actions/{action}` — Invoke any action listed above.

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Phone Link**.
- If an expected entity or action is unavailable, confirm the plugin is enabled and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop.
- Managed via **Store → Installed Plugins** (`phone-link`), Hub API, and Fleet Sync.

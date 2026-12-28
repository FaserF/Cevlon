# TV Remote

## Overview

Dual-transport TV remote over companion WebSocket and Wireless ADB with D-pad, touchpad, keyboard, and app launcher.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `tv-remote` |
| **Schema Version** | `2.1` |
| **Kind** | `virtual_app` |
| **Integration Type** | `virtual_app` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `gold` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:tv-remote` |
| **Platforms** | Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `virtual_app`, `connector_interface` |

## Prerequisites & Setup

1. Enable the TV companion server (default WebSocket port `8765`) on your target Android TV running Cevlon.
2. Pair with the 6-digit PIN to store `pairing_token`, or enable `enable_adb_fallback` with Wireless Debugging enabled.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable tv remote for TV Remote. |
| `companion_port` | `int(1024,65535)` | `8765` | Configure companion port for TV Remote. |
| `enable_adb_fallback` | `bool` | `true` | Configure enable adb fallback for TV Remote. |

## Secrets

| Key | Description |
| :--- | :--- |
| `pairing_token` | Encrypted pairing token stored in the platform vault. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.tv_remote_state` | Active status and summary metadata for TV Remote |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `tv_remote.open` | Launch TV Remote on the active surface |

## Events

- `cevlon.tv_remote_opened`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → TV Remote**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`tv-remote`), Hub API, and Fleet Sync.

# Device Mesh & Presence

## Overview

Internal peer registry, heartbeat tracker, and local presence coordinator for Cevlon devices.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `device-mesh` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:device-mesh` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Built into Cevlon Hub and active immediately with zero external setup.
2. State persists atomically under `$DATA_DIR/system_plugins_state.json`.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Enable internal peer registration and presence tracking. |
| `heartbeat_timeout_seconds` | `int` | `180` | Seconds before a silent peer is marked stale. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.cevlon_mesh_peers` | Number of registered device mesh peers |
| `binary_sensor.cevlon_mesh_healthy` | Whether the mesh registry is healthy and reachable |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `mesh.list_peers` | List all registered device mesh peers |
| `mesh.register_peer` | Register a peer device (fields: peer_id: str, name?: str, platform?: str) |
| `mesh.heartbeat` | Record a heartbeat for a peer (fields: peer_id: str) |
| `mesh.remove_peer` | Remove a peer from the mesh (fields: peer_id: str) |

## Events

- `cevlon.mesh_peer_changed`

## Hub REST API (System Plugin Control)

```http
GET /api/v1/system-plugins/device-mesh/state
POST /api/v1/system-plugins/device-mesh/actions/{action}
```

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store -> Installed Plugins -> Device Mesh & Presence**.
- Confirm the plugin is enabled and `$DATA_DIR` is writable if state changes do not persist across restarts.
- Check `GET /api/health` if the Hub API returns errors.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store -> Installed Plugins** (`device-mesh`), Hub API, and Fleet Sync.

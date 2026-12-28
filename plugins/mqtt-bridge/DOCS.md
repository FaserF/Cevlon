# MQTT Bridge

## Overview

Home Assistant MQTT Auto-Discovery publisher exposing device sensors, switches, and media controls.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `mqtt-bridge` |
| **Schema Version** | `2.1` |
| **Kind** | `interface` |
| **Integration Type** | `service` |
| **IoT Class** | `local_polling` |
| **Quality Scale** | `gold` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:mqtt-bridge` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Ensure an MQTT broker (such as Mosquitto) is reachable on `broker_host` and `broker_port` (default `1883`, or `8883` for TLS).
2. Store `mqtt_password` in the encrypted vault if broker authentication is enabled.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable mqtt bridge for MQTT Bridge. |
| `broker_host` | `str` | `""` | Configure broker host for MQTT Bridge. |
| `broker_port` | `int(1,65535)` | `1883` | Configure broker port for MQTT Bridge. |

## Secrets

| Key | Description |
| :--- | :--- |
| `mqtt_password` | Encrypted mqtt password stored in the platform vault. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.mqtt_bridge_connected` | Reachability status of MQTT Bridge |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `mqtt_bridge.refresh` | Refresh connector status card for MQTT Bridge |

## Events

- `cevlon.mqtt_bridge_status_changed`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → MQTT Bridge**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`mqtt-bridge`), Hub API, and Fleet Sync.

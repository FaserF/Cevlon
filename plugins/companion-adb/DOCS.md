# Companion & Wireless ADB Bridge

## Overview

Registry and remote-key action bridge for paired Android TV and phone devices using Wireless ADB.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `companion-adb` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:companion-adb` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Built into Cevlon Hub and active immediately with zero external setup.
2. State persists atomically under `$DATA_DIR/system_plugins_state.json`.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Enable paired device tracking and remote key dispatch. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.cevlon_adb_paired_devices` | Number of paired Wireless ADB companion devices |
| `binary_sensor.cevlon_companion_bridge_ready` | Whether the companion ADB bridge is enabled and ready |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `adb.pair_device` | Register a paired ADB companion device (fields: device_id: str, name?: str) |
| `adb.unpair_device` | Unpair an ADB companion device (fields: device_id: str) |
| `adb.list_devices` | List paired ADB companion devices |
| `adb.send_key` | Queue a remote key event for a device (fields: device_id: str, keycode: str) |

## Events

- `cevlon.adb_device_changed`

## Hub REST API (System Plugin Control)

```http
GET /api/v1/system-plugins/companion-adb/state
POST /api/v1/system-plugins/companion-adb/actions/{action}
```

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store -> Installed Plugins -> Companion & Wireless ADB Bridge**.
- Confirm the plugin is enabled and `$DATA_DIR` is writable if state changes do not persist across restarts.
- Check `GET /api/health` if the Hub API returns errors.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store -> Installed Plugins** (`companion-adb`), Hub API, and Fleet Sync.

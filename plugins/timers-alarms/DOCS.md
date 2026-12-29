# Timers & Alarms

## Overview

Unified household timers and recurring alarms controller backed by Cevlon Hub persistent storage.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `timers-alarms` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:timers-alarms` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Built into Cevlon Hub and active immediately with zero external setup.
2. State persists atomically under `$DATA_DIR/system_plugins_state.json`.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Enable shared timers and household alarms. |
| `default_snooze_minutes` | `int` | `9` | Minutes added when snoozing an alarm. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.cevlon_active_timers` | Number of currently running timers |
| `sensor.cevlon_next_alarm` | Next scheduled alarm timestamp or label |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `timers.start` | Start a named countdown timer (fields: label: str, duration_seconds: int) |
| `timers.cancel` | Cancel a running timer (fields: timer_id: str) |
| `alarms.set` | Create or update an alarm (fields: label: str, time_hhmm: str, days?: list) |
| `alarms.snooze` | Snooze an alarm (fields: alarm_id: str, minutes?: int) |

## Events

- `cevlon.timer_finished`
- `cevlon.alarm_triggered`

## Hub REST API (System Plugin Control)

```http
GET /api/v1/system-plugins/timers-alarms/state
POST /api/v1/system-plugins/timers-alarms/actions/{action}
```

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store -> Installed Plugins -> Timers & Alarms**.
- Confirm the plugin is enabled and `$DATA_DIR` is writable if state changes do not persist across restarts.
- Check `GET /api/health` if the Hub API returns errors.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store -> Installed Plugins** (`timers-alarms`), Hub API, and Fleet Sync.

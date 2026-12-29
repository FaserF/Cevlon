# Focus & Do Not Disturb

## Overview

Cross-platform Focus/DND schedule with offline German public holiday-eve awareness (`DE-ALL` and all 16 Bundesländer), 30-minute Wind-Down, Calm Home & Visual Calm signals, Smart Scheduled Summary digests (default `20:00`), repeat-urgency breakthrough (2+ alerts within 3 minutes), Wellbeing suppression synergy, and Continuity Bus sync across Phone, TV, Desktop, and Web.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `focus-dnd` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `opt_in` |
| **Default Enabled** | `false` (`faserf_default`: `true`) |
| **Removable** | Yes |
| **Engine** | `native:focus-dnd` |
| **Platforms** | Android Phone & Tablet, Android TV, Windows Desktop, Web |
| **Dependencies** | `device-mesh`, `eye-care-wellbeing` |

## Prerequisites & Setup

1. Opt in via **Store → Installed Plugins → Focus & Do Not Disturb** or Hub API (`PUT /api/dnd/config`).
2. Defaults remain opt-in (`enabled: false`, `scheduled_summary_enabled: false`, `scheduled_summary_time: "20:00"`, `holiday_region: "DE-ALL"`).
3. The `faserf_default` preset enables Focus/DND and the `20:00` Smart Scheduled Summary automatically.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `false` | Enable cross-platform Focus & DND schedule and sync. |
| `scheduled_summary_enabled` | `bool` | `false` | Batch non-urgent notifications into a Smart Scheduled Summary. |
| `scheduled_summary_time` | `str` | `"20:00"` | Daily local `HH:MM` time to deliver the Smart Scheduled Summary. |
| `holiday_region` | `str` | `"DE-ALL"` | Holiday region (`DE-ALL` or `DE-XX`) for holiday-eve weekend schedules. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `switch.focus_dnd_enabled` | Active state of Focus & Do Not Disturb |
| `sensor.focus_dnd_mode` | Current Focus mode (`dnd`, `sleep`, `cinema`, `work`, or `off`) |
| `sensor.focus_dnd_pending_digest` | Number of notifications queued for the next digest |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `focus_dnd.override` | Apply a Focus/DND override (`on`, `off`, `on_1h`, `on_2h`, `pause_30m`, `until_next`, `clear`) |
| `focus_dnd.flush_digest` | Flush queued notifications into a Smart Scheduled Summary digest |

## Events

- `dnd.state_changed`
- `dnd.digest_ready`
- `continuity.state_updated`

## Diagnostics & Troubleshooting

- Inspect current Focus/DND state via `GET /api/dnd/status`, continuity state via `GET /api/continuity/state`, and queued digest preview via `GET /api/dnd/digest`.
- If a device should ignore fleet Focus/DND, opt it out via `POST /api/dnd/device-opt-out`.
- Inspect health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Focus & Do Not Disturb**.

## Usage

- Available on: Android Phone & Tablet, Android TV, Windows Desktop, Web.
- Integrates with `eye-care-wellbeing` (suppresses reminders during Focus) and `device-mesh` (cross-device continuity & quiet handoff).
- Managed via **Store → Installed Plugins** (`focus-dnd`), Hub API, MCP (`cevlon_dnd_status` / `cevlon_dnd_control`), and Fleet Sync.

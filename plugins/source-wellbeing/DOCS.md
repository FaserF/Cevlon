# Wellbeing & Eye Care Reminders

## Overview

Delivers screen-time, break, hydration, eye-care, and bedtime reminders through the unified notification mesh.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `source-wellbeing` |
| **Schema Version** | `2.1` |
| **Kind** | `notification_source` |
| **Integration Type** | `source` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `platinum` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `js:source-wellbeing` |
| **Platforms** | Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub |
| **Facets** | `notification_source` |

## Prerequisites & Setup

1. No external service is required. Adjust break-reminder and bedtime toggles to match your household schedule.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Publish launcher wellbeing and eye-care cues to the notification hub. |
| `include_screen_time` | `bool` | `true` | Surface daily screen-time threshold reminders. |
| `include_break_reminders` | `bool` | `true` | Surface eye-care, posture, and hydration break prompts. |
| `include_bedtime_cues` | `bool` | `true` | Surface evening wind-down and warm-spectrum cues. |
| `quiet_snooze_minutes` | `int` | `15` | Default snooze duration when deferring a wellbeing reminder. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.source_wellbeing_events` | Count and latest timestamp of ingested notifications |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `source_wellbeing.poll` | Trigger immediate notification sync for Wellbeing & Eye Care Reminders |

## Events

- `cevlon.notification_received`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Wellbeing & Eye Care Reminders**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`source-wellbeing`), Hub API, and Fleet Sync.

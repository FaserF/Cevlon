# Foodsharing Alerts

## Overview

Translates Home Assistant Foodsharing baskets, pickup slots, and bell notifications into actionable alerts.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `ha-foodsharing-alerts` |
| **Schema Version** | `2.1` |
| **Kind** | `notification_source` |
| **Integration Type** | `source` |
| **IoT Class** | `cloud_polling` |
| **Quality Scale** | `gold` |
| **Availability** | `opt_in` |
| **Removable** | Yes |
| **Engine** | `js:ha-foodsharing-alerts` |
| **Platforms** | Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub |
| **Facets** | `notification_source` |

## Prerequisites & Setup

1. Opt in from the Plugin Store or enable the `faserf_default` preset.
2. Requires Home Assistant running `ha-foodsharing` with notification forwarding active.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `false` | Translate Foodsharing baskets, pickups, and bells from Home Assistant. |
| `include_baskets` | `bool` | `true` | Emit notifications for newly available food baskets. |
| `include_pickups` | `bool` | `true` | Emit notifications for upcoming or open store pickup slots. |
| `include_bells` | `bool` | `true` | Emit notifications for Foodsharing bell and message alerts. |
| `priority_pickups` | `bool` | `true` | Elevate store pickup notifications to priority 4. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.ha_foodsharing_alerts_events` | Count and latest timestamp of ingested notifications |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `ha_foodsharing_alerts.poll` | Trigger immediate notification sync for Foodsharing Alerts |

## Events

- `cevlon.notification_received`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Foodsharing Alerts**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`ha-foodsharing-alerts`), Hub API, and Fleet Sync.

# Mail Hub Notifications

## Overview

Smart email-to-notification translator for HA Mail Hub with thread coalescing, newsletter classification, and keepalive alerts.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `ha-mail-hub-notify` |
| **Schema Version** | `2.1` |
| **Kind** | `notification_source` |
| **Integration Type** | `source` |
| **IoT Class** | `cloud_polling` |
| **Quality Scale** | `gold` |
| **Availability** | `opt_in` |
| **Removable** | Yes |
| **Engine** | `js:ha-mail-hub-notify` |
| **Platforms** | Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub |
| **Facets** | `notification_source` |

## Prerequisites & Setup

1. Opt in from the Plugin Store or enable the `faserf_default` preset.
2. Requires Home Assistant running `ha-mail-hub` to emit thread and keepalive notifications.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `false` | Translate HA Mail Hub emails and keepalive sensors into notifications. |
| `coalesce_threads` | `bool` | `true` | Group multiple replies with the same normalized subject into one card. |
| `classify_newsletters` | `bool` | `true` | Detect newsletters from headers and unsubscribe heuristics. |
| `mute_newsletters` | `bool` | `false` | Suppress detected newsletter emails from active notifications. |
| `promote_keepalive_alerts` | `bool` | `true` | Elevate overdue or failing mail keepalive alerts to priority 5. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.ha_mail_hub_notify_events` | Count and latest timestamp of ingested notifications |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `ha_mail_hub_notify.poll` | Trigger immediate notification sync for Mail Hub Notifications |

## Events

- `cevlon.notification_received`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Mail Hub Notifications**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`ha-mail-hub-notify`), Hub API, and Fleet Sync.

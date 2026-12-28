# Home Assistant Notifications

## Overview

Translates Home Assistant persistent notifications, repair issues, and critical alarms into unified mesh items.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `source-ha-notifications` |
| **Schema Version** | `2.1` |
| **Kind** | `notification_source` |
| **Integration Type** | `source` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `platinum` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `js:source-ha-notifications` |
| **Platforms** | Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub |
| **Facets** | `notification_source` |

## Prerequisites & Setup

1. Configure the `homeassistant` plugin with a valid URL and access token to ingest persistent notifications and repair alerts.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Normalize Home Assistant persistent notifications and repair issues. |
| `include_persistent` | `bool` | `true` | Forward Home Assistant persistent_notification items. |
| `include_repairs` | `bool` | `true` | Forward active Home Assistant repair dashboard warnings. |
| `promote_critical` | `bool` | `true` | Elevate smoke, leak, security, and error events to priority 5. |
| `sync_dismiss` | `bool` | `true` | Call persistent_notification.dismiss when an item is dismissed. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.source_ha_notifications_events` | Count and latest timestamp of ingested notifications |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `source_ha_notifications.poll` | Trigger immediate notification sync for Home Assistant Notifications |

## Events

- `cevlon.notification_received`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Home Assistant Notifications**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`source-ha-notifications`), Hub API, and Fleet Sync.

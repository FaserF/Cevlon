# KaderManager Events

## Overview

Team event and comment translator for HA KaderManager with read_only and full_access capability probing.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `ha-kadermanager-events` |
| **Schema Version** | `2.1` |
| **Kind** | `notification_source` |
| **Integration Type** | `source` |
| **IoT Class** | `cloud_polling` |
| **Quality Scale** | `gold` |
| **Availability** | `opt_in` |
| **Removable** | Yes |
| **Engine** | `js:ha-kadermanager-events` |
| **Platforms** | Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub |
| **Facets** | `notification_source` |

## Prerequisites & Setup

1. Opt in from the Plugin Store or enable the `faserf_default` preset.
2. Requires Home Assistant running `ha-kadermanager` to track team events, comments, and unanswered RSVPs.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `false` | Translate team events and comments from Home Assistant KaderManager. |
| `access_mode` | `list(read_only\|full_access)` | `read_only` | Select read_only or full_access depending on probed write capability. |
| `include_events` | `bool` | `true` | Emit notifications for trainings, matches, and schedule updates. |
| `include_comments` | `bool` | `true` | Emit notifications for new team comments and replies. |
| `remind_unanswered` | `bool` | `true` | Elevate unanswered RSVP reminder alerts to priority 4. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.ha_kadermanager_events_events` | Count and latest timestamp of ingested notifications |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `ha_kadermanager_events.poll` | Trigger immediate notification sync for KaderManager Events |

## Events

- `cevlon.notification_received`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → KaderManager Events**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`ha-kadermanager-events`), Hub API, and Fleet Sync.

# System & Live Updates

## Overview

Publishes OTA/plugin updates, connectivity diagnostics, and ongoing progress items as Live Updates.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `source-system-live` |
| **Schema Version** | `2.1` |
| **Kind** | `notification_source` |
| **Integration Type** | `source` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `platinum` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `js:source-system-live` |
| **Platforms** | Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub |
| **Facets** | `notification_source` |

## Prerequisites & Setup

1. No external setup required; ingests internal Cevlon update, connectivity, and background progress events.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Forward launcher updates, connectivity alerts, and progress cards. |
| `include_updates` | `bool` | `true` | Surface launcher, plugin, and extension update notifications. |
| `include_connectivity` | `bool` | `true` | Surface mesh, VPN, and companion link status changes. |
| `include_progress_cards` | `bool` | `true` | Surface ongoing download, build, and sync progress indicators. |
| `promote_live_updates` | `bool` | `true` | Elevate ongoing progress notifications to Android Live Updates. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.source_system_live_events` | Count and latest timestamp of ingested notifications |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `source_system_live.poll` | Trigger immediate notification sync for System & Live Updates |

## Events

- `cevlon.notification_received`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → System & Live Updates**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`source-system-live`), Hub API, and Fleet Sync.

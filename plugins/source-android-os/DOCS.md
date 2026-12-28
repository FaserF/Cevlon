# Android OS Notifications

## Overview

Normalizes Android StatusBarNotification events into NotificationEnvelope v2 with reply and cross-device dismiss sync.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `source-android-os` |
| **Schema Version** | `2.1` |
| **Kind** | `notification_source` |
| **Integration Type** | `source` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `platinum` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `js:source-android-os` |
| **Platforms** | Android Phone & Tablet, Android TV |
| **Facets** | `notification_source` |

## Prerequisites & Setup

1. Grant Android Notification Listener access so OS notifications can be ingested into Cevlon's unified notification pipeline.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Poll and normalize Android system notifications into the unified mesh. |
| `include_silent` | `bool` | `false` | Forward low-importance silent notifications alongside active alerts. |
| `forward_reply_actions` | `bool` | `true` | Expose inline reply actions from Android messaging notifications. |
| `group_by_package` | `bool` | `true` | Use the source package name as the default notification group key. |
| `sync_dismiss` | `bool` | `true` | Broadcast manual dismissals back to Android StatusBarNotification. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.source_android_os_events` | Count and latest timestamp of ingested notifications |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `source_android_os.poll` | Trigger immediate notification sync for Android OS Notifications |

## Events

- `cevlon.notification_received`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Android OS Notifications**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android Phone & Tablet, Android TV.
- Managed via **Store → Installed Plugins** (`source-android-os`), Hub API, and Fleet Sync.

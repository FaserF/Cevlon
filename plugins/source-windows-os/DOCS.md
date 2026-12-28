# Windows OS Notifications

## Overview

Translates Windows Toast and Action Center notifications into NotificationEnvelope v2 with tag deduplication and dismiss sync.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `source-windows-os` |
| **Schema Version** | `2.1` |
| **Kind** | `notification_source` |
| **Integration Type** | `source` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `platinum` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `js:source-windows-os` |
| **Platforms** | Windows Desktop, Web PWA / Hub |
| **Facets** | `notification_source` |

## Prerequisites & Setup

1. Run Cevlon Desktop on Windows 10/11 with toast notification access enabled to forward desktop notifications.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Poll and normalize Windows Action Center toast notifications. |
| `include_toast_history` | `bool` | `true` | Include persisted toast entries from the Windows Action Center history. |
| `forward_actions` | `bool` | `true` | Expose interactive toast buttons and text inputs inside the mesh. |
| `dedupe_by_tag` | `bool` | `true` | Drop duplicate toast updates sharing the same group and tag key. |
| `sync_dismiss` | `bool` | `true` | Remove dismissed notifications from Windows Action Center. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.source_windows_os_events` | Count and latest timestamp of ingested notifications |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `source_windows_os.poll` | Trigger immediate notification sync for Windows OS Notifications |

## Events

- `cevlon.notification_received`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Windows OS Notifications**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`source-windows-os`), Hub API, and Fleet Sync.

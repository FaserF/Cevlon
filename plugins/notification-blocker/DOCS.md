# Notification Blocker

## Overview

Per-app notification suppression rules, quiet hours, and AI digest routing for Android phones.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `notification-blocker` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:notification-blocker` |
| **Platforms** | Android Phone & Tablet |
| **Facets** | — |

## Prerequisites & Setup

1. Grant Android Notification Listener permission on your phone.
2. Define per-app suppression rules and quiet hours to route noisy alerts into digests.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable notification blocker for Notification Blocker. |
| `quiet_hours_enabled` | `bool` | `false` | Configure enable quiet hours for Notification Blocker. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `switch.notification_blocker_enabled` | Active state of Notification Blocker |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `notification_blocker.enable` | Enable or disable Notification Blocker (fields: enabled: bool) |
| `notification_blocker.refresh` | Reload configuration for Notification Blocker |

## Events

- `cevlon.notification_blocker_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Notification Blocker**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android Phone & Tablet.
- Managed via **Store → Installed Plugins** (`notification-blocker`), Hub API, and Fleet Sync.

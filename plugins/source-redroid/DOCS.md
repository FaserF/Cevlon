# Redroid Virtual Notifications

## Overview

Isolated virtual Android (Redroid) notification bridge with per-package mute lists and action/dismiss roundtrips.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `source-redroid` |
| **Schema Version** | `2.1` |
| **Kind** | `notification_source` |
| **Integration Type** | `source` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `platinum` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `js:source-redroid` |
| **Platforms** | Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub |
| **Facets** | `notification_source` |

## Prerequisites & Setup

1. Connect your self-hosted Redroid / virtual Android container to the Hub before enabling forwarding.
2. Keep `strict_isolation: true` if you want work/testbed notifications clearly isolated from personal alerts.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Bridge notifications from virtual Android testbed containers. |
| `strict_isolation` | `bool` | `true` | Keep virtual Android notifications strictly isolated from physical phone streams. |
| `mute_system_packages` | `bool` | `true` | Suppress noisy Android system, Play Store, and GMS background alerts. |
| `muted_packages` | `str` | `android,com.android.systemui,com.android.vending,com.google.android.gms` | Comma-separated package names excluded from polling. |
| `forward_actions` | `bool` | `true` | Relay Redroid notification actions back to the virtual device. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.source_redroid_events` | Count and latest timestamp of ingested notifications |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `source_redroid.poll` | Trigger immediate notification sync for Redroid Virtual Notifications |

## Events

- `cevlon.notification_received`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Redroid Virtual Notifications**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`source-redroid`), Hub API, and Fleet Sync.

# Routine Studio

## Overview

Visual schedule builder for smart home routines, Quick Settings triggers, and multi-device scenes.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `routines` |
| **Schema Version** | `2.1` |
| **Kind** | `virtual_app` |
| **Integration Type** | `virtual_app` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `gold` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:routines` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `virtual_app`, `home_shelves`, `connector_interface` |

## Prerequisites & Setup

1. No external credentials are required for local device routines.
2. Connect Home Assistant to unlock smart-home triggers and actions, and enable `sync_qs_tiles` to expose routines as Android Quick Settings tiles.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable routine studio for Routine Studio. |
| `sync_qs_tiles` | `bool` | `true` | Configure sync quick settings tiles for Routine Studio. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.routines_state` | Active status and summary metadata for Routine Studio |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `routines.open` | Launch Routine Studio on the active surface |

## Events

- `cevlon.routines_opened`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Routine Studio**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`routines`), Hub API, and Fleet Sync.

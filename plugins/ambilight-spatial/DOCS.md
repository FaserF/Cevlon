# Ambilight Spatial

## Overview

Opt-in screen-to-LED spatial color extraction synced to Home Assistant light segments with daily rate budgeting.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `ambilight-spatial` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:ambilight-spatial` |
| **Platforms** | Android TV, Windows Desktop |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Connect Home Assistant light entities via the `homeassistant` plugin.
2. Grant screen-capture permission on Android TV or Windows Desktop when starting spatial color sync.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable ambilight for Ambilight Spatial. |
| `fps_limit` | `int(1,60)` | `15` | Configure capture fps limit for Ambilight Spatial. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `switch.ambilight_spatial_enabled` | Active state of Ambilight Spatial |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `ambilight_spatial.enable` | Enable or disable Ambilight Spatial (fields: enabled: bool) |
| `ambilight_spatial.refresh` | Reload configuration for Ambilight Spatial |

## Events

- `cevlon.ambilight_spatial_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Ambilight Spatial**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Windows Desktop.
- Managed via **Store → Installed Plugins** (`ambilight-spatial`), Hub API, and Fleet Sync.

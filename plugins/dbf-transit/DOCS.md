# DBF Transit

## Overview

Live public transit departure boards, favorite station shelves, and Glance widget provider.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `dbf-transit` |
| **Schema Version** | `2.1` |
| **Kind** | `interface` |
| **Integration Type** | `service` |
| **IoT Class** | `cloud_polling` |
| **Quality Scale** | `gold` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:dbf-transit` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface`, `home_shelves` |

## Prerequisites & Setup

1. Set `api_base_url` if using a custom transit departure API endpoint; otherwise keep the default public feed.
2. Add comma-separated favorite station names in `favorite_stations` for Home shelves and Glance widgets.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable dbf transit for DBF Transit. |
| `api_base_url` | `url` | `""` | Configure transit api url for DBF Transit. |
| `favorite_stations` | `str` | `""` | Configure favorite stations for DBF Transit. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.dbf_transit_connected` | Reachability status of DBF Transit |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `dbf_transit.refresh` | Refresh connector status card for DBF Transit |

## Events

- `cevlon.dbf_transit_status_changed`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → DBF Transit**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`dbf-transit`), Hub API, and Fleet Sync.

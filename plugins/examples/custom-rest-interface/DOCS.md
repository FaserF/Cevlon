# Custom REST Interface

## Overview

Reference connector interface implementing onConnectorCards and onAction.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `custom-rest-interface` |
| **Schema Version** | `2.1` |
| **Kind** | `interface` |
| **Integration Type** | `service` |
| **IoT Class** | `local_polling` |
| **Quality Scale** | `silver` |
| **Availability** | `example` |
| **Removable** | Yes |
| **Engine** | `js:custom-rest-interface` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Enable **Custom REST Interface** inside **Store → Installed Plugins** in Cevlon.
2. Configure any required service endpoint and vault secrets listed below.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Activate the Custom REST Interface example plugin. |
| `endpoint_url` | `url` | `""` | Optional HTTPS endpoint URL. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.custom_rest_interface_connected` | Reachability status of Custom REST Interface |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `custom_rest_interface.refresh` | Refresh connector status card for Custom REST Interface |

## Events

- `cevlon.custom_rest_interface_status_changed`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Custom REST Interface**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`custom-rest-interface`), Hub API, and Fleet Sync.

# OpenWrt & WoL

## Overview

Router status, LAN/Wi-Fi diagnostics, and one-tap Wake-on-LAN magic packet connector.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `openwrt` |
| **Schema Version** | `2.1` |
| **Kind** | `interface` |
| **Integration Type** | `service` |
| **IoT Class** | `local_polling` |
| **Quality Scale** | `gold` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:openwrt` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Configure your OpenWrt router endpoint (`router_url`, for example `http://router.example.com`) and optional Wake-on-LAN MAC address (`wol_mac`).
2. Store `api_token` if your router API requires token authentication.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable openwrt connector for OpenWrt & WoL. |
| `router_url` | `url` | `""` | Configure router url for OpenWrt & WoL. |
| `wol_mac` | `str` | `""` | Configure default wol mac for OpenWrt & WoL. |

## Secrets

| Key | Description |
| :--- | :--- |
| `api_token` | Encrypted api token stored in the platform vault. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.openwrt_connected` | Reachability status of OpenWrt & WoL |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `openwrt.refresh` | Refresh connector status card for OpenWrt & WoL |

## Events

- `cevlon.openwrt_status_changed`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → OpenWrt & WoL**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`openwrt`), Hub API, and Fleet Sync.

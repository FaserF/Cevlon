# Tailscale

## Overview

Mesh VPN status monitor, peer overview, exit-node indicator, and on-demand toggle connector.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `tailscale` |
| **Schema Version** | `2.1` |
| **Kind** | `interface` |
| **Integration Type** | `service` |
| **IoT Class** | `cloud_polling` |
| **Quality Scale** | `gold` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:tailscale` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Install and sign in to Tailscale (or Headscale) on your client device for local VPN status monitoring.
2. Optionally add a Tailscale `api_key` to inspect peer details and exit-node status.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable tailscale connector for Tailscale. |
| `show_offline_peers` | `bool` | `false` | Configure show offline peers for Tailscale. |

## Secrets

| Key | Description |
| :--- | :--- |
| `api_key` | Encrypted tailscale api key stored in the platform vault. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.tailscale_connected` | Reachability status of Tailscale |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `tailscale.refresh` | Refresh connector status card for Tailscale |

## Events

- `cevlon.tailscale_status_changed`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Tailscale**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`tailscale`), Hub API, and Fleet Sync.

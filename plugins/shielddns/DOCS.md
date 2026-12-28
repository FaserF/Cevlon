# ShieldDNS

## Overview

DNS ad-blocking status connector with 5m/15m temporary pause controls and query counter card.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `shielddns` |
| **Schema Version** | `2.1` |
| **Kind** | `interface` |
| **Integration Type** | `service` |
| **IoT Class** | `local_polling` |
| **Quality Scale** | `gold` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:shielddns` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Set `api_url` to your ShieldDNS API endpoint (for example `https://dns.example.com`).
2. Store `api_token` in the vault to enable query stats and temporary pause controls.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable shielddns for ShieldDNS. |
| `api_url` | `url` | `""` | Configure api url for ShieldDNS. |

## Secrets

| Key | Description |
| :--- | :--- |
| `api_token` | Encrypted api token stored in the platform vault. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.shielddns_connected` | Reachability status of ShieldDNS |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `shielddns.refresh` | Refresh connector status card for ShieldDNS |

## Events

- `cevlon.shielddns_status_changed`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → ShieldDNS**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`shielddns`), Hub API, and Fleet Sync.

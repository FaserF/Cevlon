# Private DNS

## Overview

Automated DNS-over-TLS switcher reacting to SSID, VPN state, and metered networks with Quick Settings tile.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `private-dns` |
| **Schema Version** | `2.1` |
| **Kind** | `hybrid` |
| **Integration Type** | `hub` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `platinum` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:private-dns` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop |
| **Facets** | `virtual_app`, `connector_interface` |

## Prerequisites & Setup

1. Configure your DNS-over-TLS hostname (for example `dns.example.com`).
2. On Android, grant `WRITE_SECURE_SETTINGS` once via ADB if you want automatic SSID/VPN switching (`pause_on_vpn`).

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable private dns for Private DNS. |
| `dot_hostname` | `str` | `""` | Configure dot hostname for Private DNS. |
| `pause_on_vpn` | `bool` | `true` | Configure pause on vpn for Private DNS. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.private_dns_ready` | Live availability state of Private DNS |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `private_dns.open` | Open Private DNS surface |
| `private_dns.refresh` | Refresh cached state for Private DNS |

## Events

- `cevlon.private_dns_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Private DNS**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop.
- Managed via **Store → Installed Plugins** (`private-dns`), Hub API, and Fleet Sync.

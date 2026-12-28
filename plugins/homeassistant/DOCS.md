# Home Assistant

## Overview

Smart home controls, MQTT discovery bridge, and LAN/VPN companion port configuration for Cevlon.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `homeassistant` |
| **Schema Version** | `2.1` |
| **Kind** | `hybrid` |
| **Integration Type** | `hub` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `platinum` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:homeassistant` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `virtual_app`, `home_shelves`, `connector_interface` |

## Prerequisites & Setup

1. Provide your Home Assistant base URL (for example `https://ha.example.com:8123`) and a dedicated non-admin long-lived access token (`access_token`).
2. Optionally enable `hass-oidc-server` for SSO sign-in on Cevlon Hub and configure MQTT credentials if enabling `mqtt_discovery_enabled`.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Activate smart home controls, MQTT discovery, and companion remote access. |
| `ha_url` | `url` | `""` | Base URL of your Home Assistant instance. |
| `mqtt_discovery_enabled` | `bool` | `true` | Publish launcher entities to Home Assistant via MQTT auto-discovery. |
| `mqtt_topic_prefix` | `str` | `homeassistant` | Root topic prefix used for MQTT discovery payloads. |
| `companion_port` | `int(1024,65535)` | `8765` | Local TCP port for the LAN/VPN companion remote server (1024-65535). |
| `show_smart_home_tab` | `bool` | `true` | Display the Smart Home control view inside the launcher navigation. |

## Secrets

| Key | Description |
| :--- | :--- |
| `access_token` | Home Assistant access token stored in the encrypted vault. |
| `mqtt_password` | Password for the MQTT broker connection. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.homeassistant_ready` | Live availability state of Home Assistant |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `homeassistant.open` | Open Home Assistant surface |
| `homeassistant.refresh` | Refresh cached state for Home Assistant |

## Events

- `cevlon.homeassistant_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Home Assistant**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`homeassistant`), Hub API, and Fleet Sync.

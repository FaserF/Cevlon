# Seerr

## Overview

Movie and TV discovery with 1-click and advanced 4K or per-season requests integrated with Cinema libraries.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `seerr` |
| **Schema Version** | `2.1` |
| **Kind** | `virtual_app` |
| **Integration Type** | `virtual_app` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `gold` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:seerr` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `virtual_app`, `home_shelves`, `media_provider`, `search_provider` |

## Prerequisites & Setup

1. Run a Jellyseerr / Overseerr instance linked to your Jellyfin or Emby libraries (for example `https://seerr.example.com`).
2. Create or copy an API key from Seerr settings and save it in `api_key`.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Activate movie and series discovery and request workflows. |
| `server_url` | `url` | `""` | Base URL of your Seerr instance. |
| `default_4k` | `bool` | `false` | Preselect the 4K profile when submitting new media requests. |
| `per_season_requests` | `bool` | `true` | Enable selecting individual TV seasons in the request dialog. |
| `show_home_trending_shelf` | `bool` | `true` | Display trending titles on the launcher Home screen. |

## Secrets

| Key | Description |
| :--- | :--- |
| `api_key` | Seerr API key stored securely in the encrypted vault. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.seerr_state` | Active status and summary metadata for Seerr |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `seerr.open` | Launch Seerr on the active surface |

## Events

- `cevlon.seerr_opened`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Seerr**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`seerr`), Hub API, and Fleet Sync.

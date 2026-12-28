# Jellyfin & Emby

## Overview

Multi-server Jellyfin and Emby Cinema engine with V3 libmpv playback, Live TV EPG, offline sync, and Music library support.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `jellyfin` |
| **Schema Version** | `2.1` |
| **Kind** | `hybrid` |
| **Integration Type** | `hub` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `platinum` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:cinema` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `virtual_app`, `home_shelves`, `media_provider`, `audio_provider`, `search_provider` |

## Prerequisites & Setup

1. Ensure your Jellyfin or Emby server is reachable over HTTPS or LAN (for example `https://jellyfin.example.com`).
2. Sign in using Quick Connect, username/password, or add server tokens in the encrypted vault (`server_tokens`).

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Activate the built-in Cinema vault and media playback engine. |
| `default_player` | `list(libmpv\|external)` | `libmpv` | Choose between the isolated V3 libmpv engine or an external player. |
| `enable_emby` | `bool` | `true` | Allow adding Emby servers alongside Jellyfin in the vault. |
| `enable_live_tv` | `bool` | `true` | Show Live TV channels and the 2D electronic program guide grid. |
| `enable_offline_sync` | `bool` | `true` | Allow background downloads and per-show auto-sync rules. |
| `enable_music_library` | `bool` | `true` | Surface Jellyfin and Emby music libraries inside the native Music Hub. |
| `auto_skip_intros` | `bool` | `false` | Automatically skip detected intro segments during playback. |
| `auto_skip_credits` | `bool` | `false` | Automatically skip detected end credits and trigger next episode. |

## Secrets

| Key | Description |
| :--- | :--- |
| `server_tokens` | Encrypted access tokens for configured Jellyfin and Emby servers. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.jellyfin_ready` | Live availability state of Jellyfin & Emby |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `jellyfin.open` | Open Jellyfin & Emby surface |
| `jellyfin.refresh` | Refresh cached state for Jellyfin & Emby |

## Events

- `cevlon.jellyfin_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Jellyfin & Emby**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`jellyfin`), Hub API, and Fleet Sync.

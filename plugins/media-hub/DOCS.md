# Media Hub

## Overview

Native multi-provider Music Hub supporting Spotify, YouTube Music, SoundCloud, Radio, synced lyrics, and SponsorBlock.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `media-hub` |
| **Schema Version** | `2.1` |
| **Kind** | `hybrid` |
| **Integration Type** | `hub` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `platinum` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:media-hub` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `virtual_app`, `home_shelves`, `audio_provider`, `search_provider` |

## Prerequisites & Setup

1. Optionally deploy the Cevlon Hub (`cevlon-hub`) or connect your media backend URL (for example `https://cevlon.example.com`).
2. Enable desired audio providers (Spotify, YouTube Music, SoundCloud, or Radio) and store any `api_token` in the platform secret vault.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Activate the native multi-provider Music Hub and Home shelves. |
| `server_url` | `url` | `""` | Base URL of your Media Hub backend service. |
| `audio_quality_kbps` | `list(original\|320\|192\|128)` | `320` | Preferred streaming bitrate (original, 320, 192, or 128 kbps). |
| `enable_spotify` | `bool` | `true` | Show Spotify search results, playlists, and liked tracks natively. |
| `enable_youtube_music` | `bool` | `true` | Show YouTube Music search, mixes, and playlists natively. |
| `enable_soundcloud` | `bool` | `true` | Include SoundCloud tracks and sets in search and playback. |
| `enable_radio` | `bool` | `true` | Expose curated live radio stations inside the Music Hub. |
| `enable_lyrics` | `bool` | `true` | Fetch word-level, LRC, and plain lyrics with offset sync. |
| `enable_sponsorblock` | `bool` | `true` | Skip intros, outros, and sponsor segments on supported music tracks. |

## Secrets

| Key | Description |
| :--- | :--- |
| `api_token` | Bearer token used to authenticate requests to Media Hub. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.media_hub_ready` | Live availability state of Media Hub |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `media_hub.open` | Open Media Hub surface |
| `media_hub.refresh` | Refresh cached state for Media Hub |

## Events

- `cevlon.media_hub_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Media Hub**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`media-hub`), Hub API, and Fleet Sync.

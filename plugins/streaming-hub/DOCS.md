# Streaming Hub

## Overview

Unified hub for Disney+, Prime Video, and Netflix with Watch Next integration, MediaSession continuity, TMDB/Seerr discovery, and deep-link launching across TV, Phone, and Desktop.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `streaming-hub` |
| **Schema Version** | `2.1` |
| **Kind** | `hybrid` |
| **Integration Type** | `hub` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `platinum` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:streaming-hub` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop |
| **Facets** | `virtual_app`, `home_shelves`, `media_provider`, `search_provider` |

## Prerequisites & Setup

1. Install any desired streaming apps (Disney+, Prime Video, Netflix) on your Android TV/Phone or Windows client.
2. Optionally add a TMDB API token (`tmdb_api_token`) or enable `use_seerr_proxy` for regional Watch Next metadata.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Show the unified Streaming Hub tab, home shelves, and search results across enabled services. |
| `enable_disney_plus` | `bool` | `true` | Include Disney+ titles, Watch Next entries, and deep-link launching. |
| `enable_prime_video` | `bool` | `true` | Include Prime Video titles, Watch Next entries, and deep-link launching. |
| `enable_netflix` | `bool` | `true` | Include Netflix titles, Watch Next entries, and deep-link launching. |
| `region_code` | `str` | `DE` | Two-letter ISO country code used for TMDB watch-provider availability (for example DE or US). |
| `use_seerr_proxy` | `bool` | `true` | Prefer your configured Seerr or Media-Hub proxy before falling back to direct TMDB requests. |
| `enable_tv_contract` | `bool` | `true` | Aggregate Continue Watching and preview channel entries published by streaming apps on Android TV. |

## Secrets

| Key | Description |
| :--- | :--- |
| `tmdb_api_token` | Optional TMDB v3 bearer token used when no Seerr or Media-Hub proxy is configured. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.streaming_hub_ready` | Live availability state of Streaming Hub |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `streaming_hub.open` | Open Streaming Hub surface |
| `streaming_hub.refresh` | Refresh cached state for Streaming Hub |

## Events

- `cevlon.streaming_hub_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Streaming Hub**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop.
- Managed via **Store → Installed Plugins** (`streaming-hub`), Hub API, and Fleet Sync.

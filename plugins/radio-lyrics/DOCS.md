# Radio & Synchronized Lyrics

## Overview

Internal favorites store for internet radio stations and active synchronized lyrics provider selection.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `radio-lyrics` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:radio-lyrics` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Built into Cevlon Hub and active immediately with zero external setup.
2. State persists atomically under `$DATA_DIR/system_plugins_state.json`.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Enable radio favorites and synchronized lyrics preferences. |
| `lyrics_provider` | `str` | `lrclib` | Default provider identifier for synchronized lyrics (lrclib, builtin, none). |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.cevlon_radio_favorites_count` | Number of saved favorite radio stations |
| `sensor.cevlon_lyrics_provider` | Active synchronized lyrics provider slug |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `radio.add_favorite` | Save a favorite radio station (fields: station_id: str, name: str, stream_url?: str) |
| `radio.remove_favorite` | Remove a saved radio station (fields: station_id: str) |
| `radio.list_favorites` | List all saved favorite radio stations |
| `lyrics.set_provider` | Select the active lyrics provider (fields: provider: str) |

## Events

- `cevlon.radio_favorites_updated`

## Hub REST API (System Plugin Control)

```http
GET /api/v1/system-plugins/radio-lyrics/state
POST /api/v1/system-plugins/radio-lyrics/actions/{action}
```

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store -> Installed Plugins -> Radio & Synchronized Lyrics**.
- Confirm the plugin is enabled and `$DATA_DIR` is writable if state changes do not persist across restarts.
- Check `GET /api/health` if the Hub API returns errors.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store -> Installed Plugins** (`radio-lyrics`), Hub API, and Fleet Sync.

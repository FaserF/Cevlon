# Wallpaper & Screensaver

## Overview

Dynamic wallpaper collections, slideshows, charging ambient mode, live backdrops, and Android/Desktop DreamService screensavers.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `wallpaper-screensaver` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:wallpaper-screensaver` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Built-in 4K wallpapers work immediately out of the box.
2. Attach a local photo folder (JPEG/PNG/WebP, up to 500 items) or HTTPS URLs under **Settings → Wallpaper & style**.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Enable dynamic wallpapers and ambient screensaver controls. |
| `slideshow_interval_minutes` | `int(1,240)` | `15` | Minutes between automatic wallpaper transitions. |
| `auto_dim_percent` | `int(0,90)` | `30` | Background dimming applied over wallpapers and screensavers. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.cevlon_active_wallpaper` | Active wallpaper source, filename, and slideshow interval |
| `binary_sensor.cevlon_screensaver_active` | Whether the ambient screensaver or DreamService is currently active |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `wallpaper.next` | Advance slideshow immediately to the next wallpaper |
| `wallpaper.set` | Select a built-in, local, or URL wallpaper (fields: source: str) |
| `screensaver.start` | Start ambient screensaver or DreamService immediately |
| `screensaver.stop` | Dismiss active screensaver and return to launcher home |

## Events

- `cevlon.wallpaper_changed`
- `cevlon.screensaver_state_changed`

## Hub REST API (System Plugin Control)

- `GET /api/v1/system-plugins/wallpaper-screensaver/state` — Retrieve live entity state snapshot.
- `POST /api/v1/system-plugins/wallpaper-screensaver/actions/{action}` — Invoke any action listed above.

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Wallpaper & Screensaver**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop.
- Managed via **Store → Installed Plugins** (`wallpaper-screensaver`), Hub API, and Fleet Sync.

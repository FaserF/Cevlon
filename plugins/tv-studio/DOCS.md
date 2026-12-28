# TV Studio

## Overview

10-foot home layout builder with validated presets (minimal, media, smart_home, kids) backed by tv-shell-core.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `tv-studio` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:tv-studio` |
| **Platforms** | Android TV, Windows Desktop |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Backed by `de.faserf:tv-shell-core` (`TvStudioLayout`, `TvStudioRow`, `TvStudioCard`).
2. Available on 10-foot Android TV and Windows Couch TV Mode surfaces.
3. Layouts enforce 2..8 columns and unique row identifiers.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Enable customizable 10-foot home rows and presets. |
| `default_preset` | `list(minimal, media, smart_home, kids)` | `media` | Initial layout preset applied when resetting TV Studio. |
| `show_hero` | `bool` | `true` | Display the featured hero banner row on TV home. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.cevlon_tv_studio_preset` | Active TV home layout preset (`minimal`, `media`, `smart_home`, `kids`) |
| `sensor.cevlon_tv_studio_columns` | Active grid column count (2-8) |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `tv_studio.apply_preset` | Apply a built-in TV layout preset (fields: preset: str) |
| `tv_studio.update_layout` | Update grid columns or hero banner toggle (fields: columns?: int, show_hero?: bool) |
| `tv_studio.reset` | Reset TV Studio layout to the default media preset |

## Events

- `cevlon.tv_studio_layout_updated`
- `cevlon.tv_studio_preset_applied`

## Hub REST API (System Plugin Control)

- `GET /api/v1/system-plugins/tv-studio/state` — Retrieve live entity state snapshot.
- `POST /api/v1/system-plugins/tv-studio/actions/{action}` — Invoke any action listed above.

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → TV Studio**.
- If an expected entity or action is unavailable, confirm the plugin is enabled and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Windows Desktop.
- Managed via **Store → Installed Plugins** (`tv-studio`), Hub API, and Fleet Sync.

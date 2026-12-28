# Themes & Palettes

## Overview

Centralized theme palette engine supporting built-in presets (Midnight, Graphite, Warm) and importable/exportable JSON palettes.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `themes` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:themes` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Built-in themes (`Midnight`, `Graphite`, `Warm`) work immediately with zero setup.
2. Import custom JSON palettes (up to 8 imports) under **Settings → Home screen → Theme**.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Enable theme palette switching and JSON import/export. |
| `active_theme` | `str` | `midnight` | Default theme palette identifier (midnight, graphite, or warm). |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.cevlon_active_theme` | Currently selected theme ID, mode, and custom palette count |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `theme.set` | Switch active theme palette (fields: theme_id: str) |
| `theme.reload` | Reload built-in and imported JSON theme palettes from disk |
| `theme.export` | Export active theme palette definition as JSON |
| `theme.import` | Validate and import a custom JSON theme palette (fields: theme_json: dict) |

## Events

- `cevlon.theme_changed`

## Hub REST API (System Plugin Control)

- `GET /api/v1/system-plugins/themes/state` — Retrieve live entity state snapshot.
- `POST /api/v1/system-plugins/themes/actions/{action}` — Invoke any action listed above.

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Themes & Palettes**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`themes`), Hub API, and Fleet Sync.

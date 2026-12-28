# Universal Search

## Overview

Unified cross-surface search index spanning apps, virtual apps, media libraries, smart home entities, settings, and plugins.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `universal-search` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `calculated` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:universal-search` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `search_provider` |

## Prerequisites & Setup

1. Enabled by default across all four platforms with zero external dependencies.
2. Press `Ctrl+K` / `Cmd+K` on Web or Desktop, or tap Search on Android TV/Phone.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Enable cross-platform Ctrl+K / global search indexing. |
| `max_results_per_provider` | `int(3,50)` | `8` | Limit how many hits each provider contributes to search results. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.cevlon_search_providers` | Count and list of active indexed search providers |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `search.query` | Execute a unified query across registered providers (fields: query: str, limit?: int) |
| `search.reindex` | Rebuild local search indexes across apps, plugins, and settings |

## Events

- `cevlon.search_indexed`

## Hub REST API (System Plugin Control)

- `GET /api/v1/system-plugins/universal-search/state` — Retrieve live entity state snapshot.
- `POST /api/v1/system-plugins/universal-search/actions/{action}` — Invoke any action listed above.

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Universal Search**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`universal-search`), Hub API, and Fleet Sync.

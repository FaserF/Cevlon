# Custom Media Connector

## Overview

Reference media provider implementing onMediaBrowse, onMediaResolveStream, and onSearch.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `custom-media-connector` |
| **Schema Version** | `2.1` |
| **Kind** | `media_provider` |
| **Integration Type** | `hub` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `silver` |
| **Availability** | `example` |
| **Removable** | Yes |
| **Engine** | `js:custom-media-connector` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `media_provider`, `search_provider` |

## Prerequisites & Setup

1. Enable **Custom Media Connector** inside **Store → Installed Plugins** in Cevlon.
2. Configure any required service endpoint and vault secrets listed below.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Activate the Custom Media Connector example plugin. |
| `endpoint_url` | `url` | `""` | Optional HTTPS endpoint URL. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.custom_media_connector_ready` | Live availability state of Custom Media Connector |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `custom_media_connector.open` | Open Custom Media Connector surface |
| `custom_media_connector.refresh` | Refresh cached state for Custom Media Connector |

## Events

- `cevlon.custom_media_connector_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Custom Media Connector**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`custom-media-connector`), Hub API, and Fleet Sync.

# Video Hub

## Overview

4-tier Video Bridge (SmartTube, Morphe YT, ReVanced YT, Official YT) with TV preview channels and signed-in search.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `video-hub` |
| **Schema Version** | `2.1` |
| **Kind** | `hybrid` |
| **Integration Type** | `hub` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `platinum` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:video-hub` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `virtual_app`, `home_shelves`, `media_provider`, `search_provider` |

## Prerequisites & Setup

1. No server or API key is required for basic playback.
2. On Android TV/Phone, install SmartTube, Morphe YouTube, or official YouTube to use the 4-tier fallback chain.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable video hub for Video Hub. |
| `prefer_smarttube` | `bool` | `true` | Configure prefer smarttube for Video Hub. |
| `enable_preview_channels` | `bool` | `true` | Configure enable preview channels for Video Hub. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.video_hub_ready` | Live availability state of Video Hub |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `video_hub.open` | Open Video Hub surface |
| `video_hub.refresh` | Refresh cached state for Video Hub |

## Events

- `cevlon.video_hub_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Video Hub**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`video-hub`), Hub API, and Fleet Sync.

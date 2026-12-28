# Custom Audio Provider

## Overview

Reference audio provider implementing onAudioSearch and onAudioResolveStream.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `custom-audio-provider` |
| **Schema Version** | `2.1` |
| **Kind** | `audio_provider` |
| **Integration Type** | `hub` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `silver` |
| **Availability** | `example` |
| **Removable** | Yes |
| **Engine** | `js:custom-audio-provider` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `audio_provider`, `search_provider` |

## Prerequisites & Setup

1. Enable **Custom Audio Provider** inside **Store → Installed Plugins** in Cevlon.
2. Configure any required service endpoint and vault secrets listed below.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Activate the Custom Audio Provider example plugin. |
| `endpoint_url` | `url` | `""` | Optional HTTPS endpoint URL. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.custom_audio_provider_ready` | Live availability state of Custom Audio Provider |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `custom_audio_provider.open` | Open Custom Audio Provider surface |
| `custom_audio_provider.refresh` | Refresh cached state for Custom Audio Provider |

## Events

- `cevlon.custom_audio_provider_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Custom Audio Provider**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`custom-audio-provider`), Hub API, and Fleet Sync.

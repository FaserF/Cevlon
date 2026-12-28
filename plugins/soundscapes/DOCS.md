# Soundscapes

## Overview

Ambient audio generator for focus, rain, cafe, and sleep noise mixes integrated with the Music Hub.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `soundscapes` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:soundscapes` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `audio_provider`, `home_shelves` |

## Prerequisites & Setup

1. No external account or network service is required; ambient audio mixes run locally across all platforms.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable soundscapes for Soundscapes. |
| `sleep_timer_minutes` | `int(0,240)` | `45` | Configure default sleep timer (min) for Soundscapes. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `switch.soundscapes_enabled` | Active state of Soundscapes |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `soundscapes.enable` | Enable or disable Soundscapes (fields: enabled: bool) |
| `soundscapes.refresh` | Reload configuration for Soundscapes |

## Events

- `cevlon.soundscapes_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Soundscapes**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`soundscapes`), Hub API, and Fleet Sync.

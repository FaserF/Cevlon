# Eye Care & Wellbeing

## Overview

Adaptive Kelvin shift, dimming curve, break reminders, and automatic HDR/Cinema pause guard.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `eye-care-wellbeing` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:eye-care-wellbeing` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop |
| **Facets** | — |

## Prerequisites & Setup

1. No external server is required. Enable adaptive Kelvin shift, dimming curve, and break reminders per device.
2. HDR/Cinema auto-pause protects color accuracy during video playback.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable eye care for Eye Care & Wellbeing. |
| `pause_during_hdr` | `bool` | `true` | Configure pause during hdr for Eye Care & Wellbeing. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `switch.eye_care_wellbeing_enabled` | Active state of Eye Care & Wellbeing |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `eye_care_wellbeing.enable` | Enable or disable Eye Care & Wellbeing (fields: enabled: bool) |
| `eye_care_wellbeing.refresh` | Reload configuration for Eye Care & Wellbeing |

## Events

- `cevlon.eye_care_wellbeing_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Eye Care & Wellbeing**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop.
- Managed via **Store → Installed Plugins** (`eye-care-wellbeing`), Hub API, and Fleet Sync.

# Web Apps (Generic PWA Host)

## Overview

Generic PWA app host installing and launching any web app as a first-class launcher icon or TV tile across all 4 platforms.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `pwa-apps` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:pwa-apps` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `virtual_app`, `home_shelves` |

## Prerequisites & Setup

1. No external backend is required. Add any HTTPS web app URL from the launcher or Web Hub.
2. On Android TV/Phone, web apps open inside the hardened WebView/PWA host; on Desktop and Web they open as standalone tiles.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable pwa host for Web Apps (Generic PWA Host). |
| `allow_custom_icons` | `bool` | `true` | Configure allow custom icons for Web Apps (Generic PWA Host). |
| `sandbox_cookies` | `bool` | `true` | Configure isolate app storage for Web Apps (Generic PWA Host). |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `switch.pwa_apps_enabled` | Active state of Web Apps (Generic PWA Host) |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `pwa_apps.enable` | Enable or disable Web Apps (Generic PWA Host) (fields: enabled: bool) |
| `pwa_apps.refresh` | Reload configuration for Web Apps (Generic PWA Host) |

## Events

- `cevlon.pwa_apps_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Web Apps (Generic PWA Host)**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`pwa-apps`), Hub API, and Fleet Sync.

# Hello Virtual App

## Overview

Reference virtual app plugin demonstrating onVirtualAppPage and onHomeShelves.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `hello-virtual-app` |
| **Schema Version** | `2.1` |
| **Kind** | `virtual_app` |
| **Integration Type** | `virtual_app` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `silver` |
| **Availability** | `example` |
| **Removable** | Yes |
| **Engine** | `js:hello-virtual-app` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `virtual_app`, `home_shelves` |

## Prerequisites & Setup

1. Enable **Hello Virtual App** inside **Store → Installed Plugins** in Cevlon.
2. Configure any required service endpoint and vault secrets listed below.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Activate the Hello Virtual App example plugin. |
| `endpoint_url` | `url` | `""` | Optional HTTPS endpoint URL. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.hello_virtual_app_state` | Active status and summary metadata for Hello Virtual App |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `hello_virtual_app.open` | Launch Hello Virtual App on the active surface |

## Events

- `cevlon.hello_virtual_app_opened`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Hello Virtual App**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`hello-virtual-app`), Hub API, and Fleet Sync.

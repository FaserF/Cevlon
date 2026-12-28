# AegisBot

## Overview

Moderation filter, checklist, and bot health connector for automated chat and household workflows.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `aegisbot` |
| **Schema Version** | `2.1` |
| **Kind** | `interface` |
| **Integration Type** | `service` |
| **IoT Class** | `local_polling` |
| **Quality Scale** | `gold` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:aegisbot` |
| **Platforms** | Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Provide your AegisBot service `endpoint_url` (for example `https://aegis.example.com`).
2. Store `api_token` in the encrypted vault to view bot health, checklists, and moderation filters.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable aegisbot for AegisBot. |
| `endpoint_url` | `url` | `""` | Configure endpoint url for AegisBot. |

## Secrets

| Key | Description |
| :--- | :--- |
| `api_token` | Encrypted api token stored in the platform vault. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.aegisbot_connected` | Reachability status of AegisBot |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `aegisbot.refresh` | Refresh connector status card for AegisBot |

## Events

- `cevlon.aegisbot_status_changed`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → AegisBot**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`aegisbot`), Hub API, and Fleet Sync.

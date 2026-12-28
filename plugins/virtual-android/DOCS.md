# Cloud Phone

## Overview

Opt-in remote virtual Android screen stream, app launcher, and notification bridge across devices.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `virtual-android` |
| **Schema Version** | `2.1` |
| **Kind** | `virtual_app` |
| **Integration Type** | `virtual_app` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `gold` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:virtual-android` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `virtual_app`, `connector_interface` |

## Prerequisites & Setup

1. Point `endpoint_url` to your self-hosted virtual Android / Redroid bridge (for example `https://cloudphone.example.com`).
2. Store the bearer token in `auth_token` before opening remote screen streaming.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable cloud phone for Cloud Phone. |
| `endpoint_url` | `url` | `""` | Configure endpoint url for Cloud Phone. |

## Secrets

| Key | Description |
| :--- | :--- |
| `auth_token` | Encrypted auth token stored in the platform vault. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.virtual_android_state` | Active status and summary metadata for Cloud Phone |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `virtual_android.open` | Launch Cloud Phone on the active surface |

## Events

- `cevlon.virtual_android_opened`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Cloud Phone**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`virtual-android`), Hub API, and Fleet Sync.

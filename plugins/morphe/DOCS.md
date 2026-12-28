# Morphe

## Overview

Android video patcher and client handoff bridge supporting the Video Hub fallback chain.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `morphe` |
| **Schema Version** | `2.1` |
| **Kind** | `interface` |
| **Integration Type** | `service` |
| **IoT Class** | `local_polling` |
| **Quality Scale** | `gold` |
| **Availability** | `opt_in` |
| **Removable** | Yes |
| **Engine** | `native:morphe` |
| **Platforms** | Android TV (`native`), Android Phone & Tablet (`native`), Web PWA / Hub (`remote_relay`) |
| **Facets** | `connector_interface`, `media_provider` |

## Prerequisites & Setup

1. Opt in from the Plugin Store or enable the `faserf_default` preset.
2. Client handoff works with zero server setup; optional server-side patching runs inside `cevlon-hub` when `MORPHE_ENABLED=true`.
3. Configure `storage_mode` (`local`, `r2`, or `private_github`) and store `feed_token` if protecting a private release feed.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `false` | Activate the opt-in Morphe patcher and Video Hub handoff bridge. |
| `prefer_in_chain` | `bool` | `true` | Prioritize Morphe inside the Video Hub client fallback chain. |
| `storage_mode` | `list(local\|r2\|private_github)` | `local` | Backend used to store built APKs (local, r2, or private_github). |
| `release_repo` | `str` | `""` | Optional GitHub repository (owner/repo) for private_github storage mode. |
| `enable_auto_deploy` | `bool` | `false` | Automatically publish newly built artifacts to the configured Morphe feed. |

## Secrets

| Key | Description |
| :--- | :--- |
| `feed_token` | Secret bearer token securing the private Morphe release feed. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.morphe_connected` | Reachability status of Morphe |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `morphe.refresh` | Refresh connector status card for Morphe |

## Events

- `cevlon.morphe_status_changed`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Morphe**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV (`native`), Android Phone & Tablet (`native`), Web PWA / Hub (`remote_relay`).
- Managed via **Store → Installed Plugins** (`morphe`), Hub API, and Fleet Sync.

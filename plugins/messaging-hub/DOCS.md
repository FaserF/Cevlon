# Messaging Hub

## Overview

Unified WhatsApp and Telegram inbox across Phone, Android TV, and Windows Desktop with inline reply, privacy blur, Kids-profile blocking, and optional standalone TDLib mode.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `messaging-hub` |
| **Schema Version** | `2.1` |
| **Kind** | `hybrid` |
| **Integration Type** | `hub` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `platinum` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:messaging-hub` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop |
| **Facets** | `virtual_app`, `home_shelves`, `search_provider` |

## Prerequisites & Setup

1. Grant Android Notification Listener access (and optional `READ_CONTACTS` for name enrichment) on Android phones.
2. For standalone Telegram TDLib mode, register an app at `my.telegram.org` and store `telegram_api_id` and `telegram_api_hash` in the vault.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Show the unified WhatsApp and Telegram inbox shelf, search hits, and reply panel. |
| `enable_whatsapp` | `bool` | `true` | Include WhatsApp and WhatsApp Business notifications, shortcuts, and deep links. |
| `enable_telegram` | `bool` | `true` | Include Telegram, Telegram X, and Nekogram notifications, shortcuts, and deep links. |
| `enable_inline_reply` | `bool` | `true` | Allow replying directly from the launcher inbox using Android RemoteInput actions. |
| `enable_cross_device_relay` | `bool` | `false` | Opt-in MQTT relay sharing inbox snapshots and reply commands between Phone, TV, and Desktop. |
| `tv_privacy_mode` | `bool` | `true` | Hide message previews and sender names on Android TV until a thread is focused and confirmed. |
| `block_in_kids_profile` | `bool` | `true` | Hide all messaging threads and reject relay commands whenever a Kids profile is active. |
| `enable_tdlib_standalone` | `bool` | `false` | Use the optional standalone Telegram TDLib driver when built with TDLib support enabled. |
| `allowed_relay_devices` | `str` | `""` | Comma-separated list of paired device IDs authorized for cross-device messaging relay. |

## Secrets

| Key | Description |
| :--- | :--- |
| `telegram_api_id` | Developer API ID required only when standalone TDLib mode is enabled. |
| `telegram_api_hash` | Developer API hash required only when standalone TDLib mode is enabled. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.messaging_hub_ready` | Live availability state of Messaging Hub |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `messaging_hub.open` | Open Messaging Hub surface |
| `messaging_hub.refresh` | Refresh cached state for Messaging Hub |

## Events

- `cevlon.messaging_hub_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Messaging Hub**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop.
- Managed via **Store → Installed Plugins** (`messaging-hub`), Hub API, and Fleet Sync.

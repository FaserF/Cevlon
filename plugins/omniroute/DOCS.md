# OmniRoute

## Overview

Configurable LLM routing gateway connector for summarization, fallback chat, and smart launcher suggestions.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `omniroute` |
| **Schema Version** | `2.1` |
| **Kind** | `interface` |
| **Integration Type** | `service` |
| **IoT Class** | `local_polling` |
| **Quality Scale** | `gold` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:omniroute` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Set `base_url` to your OpenAI-compatible OmniRoute gateway (for example `https://omniroute.example.com/v1`).
2. Store `api_key` in the encrypted vault to enable fallback chat, summarization, and smart suggestions.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable omniroute for OmniRoute. |
| `base_url` | `url` | `""` | Configure gateway base url for OmniRoute. |
| `default_model` | `str` | `auto/fast` | Configure default model for OmniRoute. |

## Secrets

| Key | Description |
| :--- | :--- |
| `api_key` | Encrypted api key stored in the platform vault. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.omniroute_connected` | Reachability status of OmniRoute |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `omniroute.refresh` | Refresh connector status card for OmniRoute |

## Events

- `cevlon.omniroute_status_changed`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → OmniRoute**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`omniroute`), Hub API, and Fleet Sync.

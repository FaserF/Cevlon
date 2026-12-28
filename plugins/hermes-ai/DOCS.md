# Hermes AI

## Overview

AI command center with chat threads, Agora council, hybrid RAG memory, news briefings, and smart queue control.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `hermes-ai` |
| **Schema Version** | `2.1` |
| **Kind** | `hybrid` |
| **Integration Type** | `hub` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `platinum` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:hermes-ai` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `virtual_app`, `home_shelves`, `connector_interface`, `search_provider` |

## Prerequisites & Setup

1. Deploy or connect your Hermes Hub endpoint (for example `https://hermes.example.com`) and store `api_token` in the vault.
2. Toggle `enable_briefings` if you want scheduled news and status briefings surfaced in the Hub.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable hermes ai for Hermes AI. |
| `hub_url` | `url` | `""` | Configure hermes hub url for Hermes AI. |
| `enable_briefings` | `bool` | `true` | Configure enable briefings for Hermes AI. |

## Secrets

| Key | Description |
| :--- | :--- |
| `api_token` | Encrypted api token stored in the platform vault. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.hermes_ai_ready` | Live availability state of Hermes AI |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `hermes_ai.open` | Open Hermes AI surface |
| `hermes_ai.refresh` | Refresh cached state for Hermes AI |

## Events

- `cevlon.hermes_ai_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Hermes AI**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`hermes-ai`), Hub API, and Fleet Sync.

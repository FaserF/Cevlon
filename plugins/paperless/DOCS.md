# Paperless-ngx

## Overview

OCR document archive search, upload connector, and OS Share Sheet target for PDFs and images.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `paperless` |
| **Schema Version** | `2.1` |
| **Kind** | `interface` |
| **Integration Type** | `service` |
| **IoT Class** | `local_polling` |
| **Quality Scale** | `gold` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:paperless` |
| **Platforms** | Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface`, `search_provider` |

## Prerequisites & Setup

1. Set `server_url` to your Paperless-ngx instance (for example `https://paperless.example.com`).
2. Create an API token in Paperless-ngx and save it under `api_token` to enable search, upload, and Share Sheet OCR ingest.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable paperless-ngx for Paperless-ngx. |
| `server_url` | `url` | `""` | Configure server url for Paperless-ngx. |

## Secrets

| Key | Description |
| :--- | :--- |
| `api_token` | Encrypted api token stored in the platform vault. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.paperless_connected` | Reachability status of Paperless-ngx |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `paperless.refresh` | Refresh connector status card for Paperless-ngx |

## Events

- `cevlon.paperless_status_changed`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Paperless-ngx**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`paperless`), Hub API, and Fleet Sync.

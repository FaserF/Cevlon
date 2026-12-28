# Finance Hub

## Overview

Portfolio X-Ray, accounts, cashflow, and savings connector backed by authenticated hub endpoints.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `finance-hub` |
| **Schema Version** | `2.1` |
| **Kind** | `interface` |
| **Integration Type** | `service` |
| **IoT Class** | `local_polling` |
| **Quality Scale** | `gold` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:finance-hub` |
| **Platforms** | Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface`, `virtual_app` |

## Prerequisites & Setup

1. Set `endpoint_url` to your authenticated FinanceHub backend or Home Assistant panel endpoint (for example `https://finance.example.com`).
2. Store `api_token` in the vault for portfolio, cashflow, and receipt OCR features.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable finance hub for Finance Hub. |
| `endpoint_url` | `url` | `""` | Configure endpoint url for Finance Hub. |

## Secrets

| Key | Description |
| :--- | :--- |
| `api_token` | Encrypted api token stored in the platform vault. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.finance_hub_connected` | Reachability status of Finance Hub |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `finance_hub.refresh` | Refresh connector status card for Finance Hub |

## Events

- `cevlon.finance_hub_status_changed`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Finance Hub**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`finance-hub`), Hub API, and Fleet Sync.

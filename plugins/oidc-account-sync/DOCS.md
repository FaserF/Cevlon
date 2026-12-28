# OIDC Account Sync

## Overview

Centralized SSO account-link health tracker and token synchronization plugin backed by faserf-addon-sdk.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `oidc-account-sync` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:oidc-account-sync` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Backed by `faserf_addon_sdk.account_sync` (`OidcAccountSyncStore` and `LinkedAccountRecord`).
2. Connect an OIDC issuer (e.g. `hass-oidc-server`) in Hub environment variables.
3. Tokens and refresh secrets are never exposed via plugin state endpoints.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Track linked OIDC/SSO accounts and token expiration health. |
| `auto_sync_interval_minutes` | `int(5,240)` | `30` | Minutes between periodic OIDC account-health checks. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.cevlon_oidc_linked_accounts` | Number of linked OIDC/SSO provider accounts |
| `sensor.cevlon_oidc_token_health` | Aggregate health status (`ok` or `expiring`) across linked providers |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `oidc_sync.sync_all` | Reconcile account-link health and expiration timestamps across providers |
| `oidc_sync.link` | Record a linked provider subject (fields: provider: str, subject: str) |
| `oidc_sync.unlink` | Remove a linked provider record (fields: provider: str) |

## Events

- `cevlon.oidc_account_linked`
- `cevlon.oidc_account_unlinked`
- `cevlon.oidc_token_expiring`

## Hub REST API (System Plugin Control)

- `GET /api/v1/system-plugins/oidc-account-sync/state` — Retrieve live entity state snapshot.
- `POST /api/v1/system-plugins/oidc-account-sync/actions/{action}` — Invoke any action listed above.

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → OIDC Account Sync**.
- If an expected entity or action is unavailable, confirm the plugin is enabled and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`oidc-account-sync`), Hub API, and Fleet Sync.

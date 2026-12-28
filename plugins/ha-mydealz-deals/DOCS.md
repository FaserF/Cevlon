# MyDealz Deals

## Overview

Translates Home Assistant MyDealz sensors into filtered deal alerts with min-temperature and muted-keyword controls.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `ha-mydealz-deals` |
| **Schema Version** | `2.1` |
| **Kind** | `notification_source` |
| **Integration Type** | `source` |
| **IoT Class** | `cloud_polling` |
| **Quality Scale** | `gold` |
| **Availability** | `opt_in` |
| **Removable** | Yes |
| **Engine** | `js:ha-mydealz-deals` |
| **Platforms** | Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub |
| **Facets** | `notification_source` |

## Prerequisites & Setup

1. Opt in from the Plugin Store or enable the `faserf_default` preset.
2. Requires Home Assistant running the deal-tracking integration (`ha-pepper` / MyDealz feed) bridged into Cevlon.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `false` | Translate Home Assistant MyDealz deal sensors into notifications. |
| `min_temperature` | `int` | `100` | Only emit deals meeting or exceeding this MyDealz degree score. |
| `muted_keywords` | `str` | `""` | Comma-separated terms or merchants excluded from deal alerts. |
| `include_freebies` | `bool` | `true` | Allow free deals even when their temperature is below the threshold. |
| `max_items_per_poll` | `int` | `25` | Upper bound on deal notifications emitted in a single poll cycle. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.ha_mydealz_deals_events` | Count and latest timestamp of ingested notifications |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `ha_mydealz_deals.poll` | Trigger immediate notification sync for MyDealz Deals |

## Events

- `cevlon.notification_received`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → MyDealz Deals**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`ha-mydealz-deals`), Hub API, and Fleet Sync.

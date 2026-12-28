# Integrations Hub

## Overview

Unified dashboard aggregating status cards and quick actions from all installed interface connector plugins.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `integrations-hub` |
| **Schema Version** | `2.1` |
| **Kind** | `virtual_app` |
| **Integration Type** | `virtual_app` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `gold` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:integrations-hub` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `virtual_app`, `home_shelves`, `connector_interface` |

## Prerequisites & Setup

1. No separate setup required; Integrations Hub automatically aggregates cards from every enabled `interface` connector plugin.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable integrations hub for Integrations Hub. |
| `compact_layout` | `bool` | `false` | Configure compact card layout for Integrations Hub. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.integrations_hub_state` | Active status and summary metadata for Integrations Hub |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `integrations_hub.open` | Launch Integrations Hub on the active surface |

## Events

- `cevlon.integrations_hub_opened`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Integrations Hub**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`integrations-hub`), Hub API, and Fleet Sync.

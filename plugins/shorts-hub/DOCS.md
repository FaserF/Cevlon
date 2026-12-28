# Shorts Hub

## Overview

Native vertical feed for Shorts, Reels, and TikTok with configurable focus limits and wellbeing guardrails.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `shorts-hub` |
| **Schema Version** | `2.1` |
| **Kind** | `virtual_app` |
| **Integration Type** | `virtual_app` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `gold` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:shorts-hub` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `virtual_app`, `home_shelves`, `media_provider` |

## Prerequisites & Setup

1. No external service is required.
2. Set `daily_limit_minutes` to enforce wellbeing focus limits across vertical feeds.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable shorts hub for Shorts Hub. |
| `daily_limit_minutes` | `int(0,240)` | `30` | Configure daily limit (min) for Shorts Hub. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.shorts_hub_state` | Active status and summary metadata for Shorts Hub |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `shorts_hub.open` | Launch Shorts Hub on the active surface |

## Events

- `cevlon.shorts_hub_opened`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Shorts Hub**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`shorts-hub`), Hub API, and Fleet Sync.

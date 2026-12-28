# Noise Janitor & Digest

## Overview

PG18 learned soft-dismisser that routes noisy alerts to Dismissed 7d, builds an adaptive AI Digest, and learns from Allow next time? reflex feedback.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `noise-janitor-digest` |
| **Schema Version** | `2.1` |
| **Kind** | `autonomous_assistant` |
| **Integration Type** | `assistant` |
| **IoT Class** | `calculated` |
| **Quality Scale** | `platinum` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `js:noise-janitor-digest` |
| **Platforms** | Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub |
| **Facets** | `notification_assistant` |

## Prerequisites & Setup

1. Requires at least one enabled `notification_source` plugin to measure dismiss counts and assemble digests.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Turn learned soft-dismissal and adaptive AI Digest routing on or off. |
| `soft_dismiss_days` | `int` | `7` | Number of days to keep soft-dismissed notifications in the Dismissed 7d bucket. |
| `digest_enabled` | `bool` | `true` | Group soft-dismissed notifications into a periodic adaptive AI Digest summary. |
| `reflex_prompt_enabled` | `bool` | `true` | Offer an Allow next time? prompt so soft-dismissed sources stay reversible. |
| `min_dismiss_count` | `int` | `3` | Learned dismissal count required before auto-routing a noisy channel to Dismissed 7d. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.noise_janitor_digest_actions` | Recent extracted items, digests, or draft suggestions |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `noise_janitor_digest.run` | Run Noise Janitor & Digest on current notification queue |

## Events

- `cevlon.noise_janitor_digest_completed`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Noise Janitor & Digest**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`noise-janitor-digest`), Hub API, and Fleet Sync.

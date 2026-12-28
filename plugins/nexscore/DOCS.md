# NexScore

## Overview

All-in-one tabletop scoreboards (incl. Volleyball DVV/BVV/Beach PDF reports), AI-bot digital card games, party decks, Sudoku campaign, and 5-digit Hub multiplayer.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `nexscore` |
| **Schema Version** | `2.1` |
| **Kind** | `virtual_app` |
| **Integration Type** | `virtual_app` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `gold` |
| **Availability** | `core_os` |
| **Removable** | No (core OS) |
| **Engine** | `native:nexscore` |
| **Platforms** | Android TV (`native`), Android Phone & Tablet (`native`), Windows Desktop (`native`), Web PWA / Hub (`native`) |
| **Facets** | `virtual_app`, `home_shelves` |

## Prerequisites & Setup

1. Works offline on all four platforms without external credentials.
2. For 5-digit multiplayer rooms across devices, keep `enable_multiplayer_sync: true` and optionally set `hub_ws_url` to your Cevlon Hub WebSocket endpoint.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Activate the opt-in NexScore scoreboards, party decks, Sudoku, and multiplayer games hub. |
| `adult_mode_enabled` | `bool` | `false` | Show adult-only prompt cards inside SipDeck and BuzzTap. |
| `default_language` | `str` | `en` | Preferred language code (en or de) for bilingual party decks. |
| `enable_tts` | `bool` | `true` | Read WayQuest travel and conversation cards aloud using device Text-to-Speech. |
| `enable_multiplayer_sync` | `bool` | `true` | Allow hosting and joining 5-digit WebSocket rooms via the Hub. |
| `hub_ws_url` | `str` | `""` | Optional WebSocket endpoint override used for 5-digit room multiplayer synchronization. |
| `gamification_enabled` | `bool` | `true` | Track player XP, quadratic levels, daily quests, streaks, achievements, titles, and leaderboards. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.nexscore_state` | Active status and summary metadata for NexScore |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `nexscore.open` | Launch NexScore on the active surface |

## Events

- `cevlon.nexscore_opened`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → NexScore**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV (`native`), Android Phone & Tablet (`native`), Windows Desktop (`native`), Web PWA / Hub (`native`).
- Managed via **Store → Installed Plugins** (`nexscore`), Hub API, and Fleet Sync.

# Antigravity Agents

## Overview

Centralized Antigravity agent monitoring, native chat, quota failover, Android 17 AVF node control, and Zero-G Tamagotchi companion powered by the Home Assistant plugin.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `antigravity` |
| **Schema Version** | `2.1` |
| **Kind** | `hybrid` |
| **Integration Type** | `hub` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `platinum` |
| **Availability** | `opt_in` |
| **Removable** | Yes |
| **Engine** | `native:antigravity` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `virtual_app`, `home_shelves`, `connector_interface` |

## Prerequisites & Setup

1. Enable the `homeassistant` plugin first (`requires_plugins: [homeassistant]`).
2. Opt in from the Plugin Store or use the `faserf_default` preset; configure execution mode (`default_mode`) and optional relay fallback.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `false` | Show the Agents tab on TV, the Agents virtual app on Pixel, and live alert pills when tasks need attention. |
| `agy_skin_mascot_enabled` | `bool` | `true` | Display the animated Zero-G backdrop and Levitation Pod mascot inside the Agents view. |
| `show_onboarding_tips` | `bool` | `true` | Show subtle progressive helper tips during the first few visits to Agents. |
| `global_companion_enabled` | `bool` | `false` | Opt-in floating mascot across the launcher with moods, XP leveling, and unlockable hats (never steals TV D-Pad focus). |
| `companion_ai_quips_enabled` | `bool` | `true` | Allow short contextual AI lines via Home Assistant or OmniRoute when interacting with the mascot. |
| `proactive_alerts_enabled` | `bool` | `true` | Surface approval prompts and quota alerts (automatically suppressed while watching Cinema or Video). |
| `local_android_node_enabled` | `bool` | `true` | Enable direct localhost:7681 control, terminal intents, and 1-click onboarding on Android 17+ devices. |
| `default_mode` | `list(standard\|plan\|suite-plan\|grill-me\|fswarm\|swarm-review\|ui-review\|deep-sharded\|bug-fix\|investigate\|boost\|teamwork\|goal\|relay-omniroute\|relay-agx\|relay-paseo)` | `standard` | Default prompt execution mode (standard, plan, suite-plan, grill-me, fswarm, swarm-review, ui-review, deep-sharded, bug-fix, investigate, boost, teamwork, goal, relay-omniroute, relay-agx, relay-paseo). |
| `relay_fallback` | `list(off\|omniroute\|agx\|paseo)` | `off` | Optional fallback relay target when host quota is low (off, omniroute, agx, paseo). |
| `notification_center_enabled` | `bool` | `true` | Enable the notification center for agent alerts and quick actions. |
| `cinema_defer_to_phone` | `bool` | `true` | Defer non-critical notifications to the phone while watching Cinema. |
| `inline_reply_notifications_enabled` | `bool` | `true` | Enable inline reply actions for notifications. |
| `tv_hud_enabled` | `bool` | `true` | Enable the TV Heads-Up Display for agent interactions. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.antigravity_ready` | Live availability state of Antigravity Agents |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `antigravity.open` | Open Antigravity Agents surface |
| `antigravity.refresh` | Refresh cached state for Antigravity Agents |

## Events

- `cevlon.antigravity_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Antigravity Agents**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`antigravity`), Hub API, and Fleet Sync.

# Action Loop Assistant

## Overview

Extracts follow-ups, deadlines, and appointments from notifications and suggests safe autonomous phone or Home Assistant routines.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `action-loop-assistant` |
| **Schema Version** | `2.1` |
| **Kind** | `autonomous_assistant` |
| **Integration Type** | `assistant` |
| **IoT Class** | `calculated` |
| **Quality Scale** | `platinum` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `js:action-loop-assistant` |
| **Platforms** | Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub |
| **Facets** | `notification_assistant` |

## Prerequisites & Setup

1. Works on-device and across synced notifications with no mandatory external service.
2. Configure `allow_safe_routines` cautiously to control whether extracted follow-ups can propose routine actions.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Extract follow-ups, deadlines, and appointments from incoming notifications. |
| `extract_deadlines` | `bool` | `true` | Detect due dates and deadline mentions to track open commitments. |
| `extract_appointments` | `bool` | `true` | Detect meetings and calendar appointments with date or time hints. |
| `extract_followups` | `bool` | `true` | Detect explicit follow-up, callback, and reply reminders. |
| `allow_safe_routines` | `bool` | `true` | Suggest allowlisted non-destructive phone and Home Assistant routines. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.action_loop_assistant_actions` | Recent extracted items, digests, or draft suggestions |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `action_loop_assistant.run` | Run Action Loop Assistant on current notification queue |

## Events

- `cevlon.action_loop_assistant_completed`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Action Loop Assistant**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android Phone & Tablet, Android TV, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`action-loop-assistant`), Hub API, and Fleet Sync.

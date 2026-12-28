# Smart Reply Drafter

## Overview

Context-aware reply drafter for substantive messaging notifications (>3 words). Never auto-sends and skips filler messages.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `smart-reply-drafter` |
| **Schema Version** | `2.1` |
| **Kind** | `autonomous_assistant` |
| **Integration Type** | `assistant` |
| **IoT Class** | `calculated` |
| **Quality Scale** | `platinum` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `js:smart-reply-drafter` |
| **Platforms** | Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `notification_assistant` |

## Prerequisites & Setup

1. Works with notification sources supporting inline replies. `never_auto_send` stays enabled by default so drafts always require manual confirmation.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Generate context-aware reply drafts for substantive incoming messages. |
| `min_word_count` | `int` | `4` | Minimum number of words required before drafting replies (always strictly above 3). |
| `never_auto_send` | `bool` | `true` | Require explicit user confirmation before sending any drafted reply. |
| `skip_filler_messages` | `bool` | `true` | Ignore short acknowledgments and filler texts such as ok, thanks, or emoji-only messages. |
| `max_drafts` | `int` | `2` | Maximum number of reply drafts to generate per notification. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.smart_reply_drafter_actions` | Recent extracted items, digests, or draft suggestions |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `smart_reply_drafter.run` | Run Smart Reply Drafter on current notification queue |

## Events

- `cevlon.smart_reply_drafter_completed`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Smart Reply Drafter**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`smart-reply-drafter`), Hub API, and Fleet Sync.

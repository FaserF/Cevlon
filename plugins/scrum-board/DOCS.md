# Scrum Board & Kanban

## Overview

Internal Kanban sprint board and task management engine synchronized across Cevlon Hub and companion apps.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `scrum-board` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:scrum-board` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Built into Cevlon Hub and active immediately with zero external setup.
2. State persists atomically under `$DATA_DIR/system_plugins_state.json`.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Enable internal sprint and task tracking. |
| `active_sprint` | `str` | `default` | Default sprint identifier for new tasks. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.cevlon_scrum_open_tasks` | Count of open tasks across active columns |
| `sensor.cevlon_scrum_active_sprint` | Name of the active sprint |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `scrum.list_tasks` | List Scrum board tasks (optional field: status: str) |
| `scrum.create_task` | Create a task card (fields: title: str, status?: str, sprint?: str) |
| `scrum.move_task` | Move a task to another column (fields: task_id: str, status: str) |
| `scrum.complete_task` | Mark a task card as completed (fields: task_id: str) |

## Events

- `cevlon.scrum_task_updated`

## Hub REST API (System Plugin Control)

```http
GET /api/v1/system-plugins/scrum-board/state
POST /api/v1/system-plugins/scrum-board/actions/{action}
```

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store -> Installed Plugins -> Scrum Board & Kanban**.
- Confirm the plugin is enabled and `$DATA_DIR` is writable if state changes do not persist across restarts.
- Check `GET /api/health` if the Hub API returns errors.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store -> Installed Plugins** (`scrum-board`), Hub API, and Fleet Sync.

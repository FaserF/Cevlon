# OmniDesk & Peripherals

## Overview

Windows desktop workspace automation, XInput controller mapping, display profile switcher, and peripheral controls.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `omnidesk-peripherals` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `opt_in` |
| **Removable** | Yes |
| **Engine** | `native:omnidesk-peripherals` |
| **Platforms** | Windows Desktop (`native`), Web PWA / Hub (`remote_relay`) |
| **Facets** | `virtual_app`, `connector_interface` |

## Prerequisites & Setup

1. Opt in from the Plugin Store or enable the `faserf_default` preset.
2. Requires the local Windows sidecar (`local_windows_sidecar`) for workspace automation, display profiles, and `XInput` peripheral controls.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `false` | Configure enable omnidesk for OmniDesk & Peripherals. |
| `enable_xinput` | `bool` | `true` | Configure enable xinput mapping for OmniDesk & Peripherals. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `switch.omnidesk_peripherals_enabled` | Active state of OmniDesk & Peripherals |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `omnidesk_peripherals.enable` | Enable or disable OmniDesk & Peripherals (fields: enabled: bool) |
| `omnidesk_peripherals.refresh` | Reload configuration for OmniDesk & Peripherals |

## Events

- `cevlon.omnidesk_peripherals_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → OmniDesk & Peripherals**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Windows Desktop (`native`), Web PWA / Hub (`remote_relay`).
- Managed via **Store → Installed Plugins** (`omnidesk-peripherals`), Hub API, and Fleet Sync.

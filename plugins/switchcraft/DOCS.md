# SwitchCraft

## Overview

Windows installer analysis, silent-switch discovery, Intune packaging, and VirusTotal scanning companion.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `switchcraft` |
| **Schema Version** | `2.1` |
| **Kind** | `virtual_app` |
| **Integration Type** | `virtual_app` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `gold` |
| **Availability** | `opt_in` |
| **Removable** | Yes |
| **Engine** | `native:switchcraft` |
| **Platforms** | Android Phone & Tablet (`remote_relay`), Windows Desktop (`native`), Web PWA / Hub (`remote_relay`) |
| **Facets** | `virtual_app`, `connector_interface` |

## Prerequisites & Setup

1. Opt in from the Plugin Store or enable the `faserf_default` preset.
2. Requires `local_windows_agent` for native installer execution and Windows Sandbox runs; Web and Phone operate in `remote_relay` mode.
3. Optional: add Entra/Intune tenant credentials (`intune_tenant_id`, `intune_client_id`, `intune_client_secret`) and `virustotal_api_key` in the vault.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `false` | Activate the opt-in SwitchCraft installer analysis and packaging plugin. |
| `intune_tenant_id` | `str` | `""` | Microsoft Entra tenant ID for Intune Win32 packaging and upload. |
| `intune_client_id` | `str` | `""` | Application client ID used for Microsoft Graph Intune requests. |
| `enable_ai_helper` | `bool` | `false` | Enable optional AI-assisted silent-switch discovery and script hints. |
| `sandbox_default_readonly` | `bool` | `true` | Mount mapped folders read-only by default in generated Windows Sandbox configs. |

## Secrets

| Key | Description |
| :--- | :--- |
| `intune_client_secret` | Secret key paired with the Intune client ID for Microsoft Graph access. |
| `virustotal_api_key` | Optional API key for VirusTotal installer reputation scans. |
| `github_gist_token` | Optional GitHub token for SwitchCraft Library and Stacks Gist cloud sync and IssueOps switch submissions. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.switchcraft_state` | Active status and summary metadata for SwitchCraft |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `switchcraft.open` | Launch SwitchCraft on the active surface |

## Events

- `cevlon.switchcraft_opened`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → SwitchCraft**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android Phone & Tablet (`remote_relay`), Windows Desktop (`native`), Web PWA / Hub (`remote_relay`).
- Managed via **Store → Installed Plugins** (`switchcraft`), Hub API, and Fleet Sync.

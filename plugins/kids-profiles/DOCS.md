# Kids Profiles

## Overview

PIN-protected child profiles, app allowlists, screen-time quotas, and Messaging Hub privacy suppression.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `kids-profiles` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:kids-profiles` |
| **Platforms** | Android TV, Android Phone & Tablet |
| **Facets** | — |

## Prerequisites & Setup

1. Set a 4-digit parent PIN on every adult profile before creating a child profile.
2. Assign allowed apps and screen-time quotas; Messaging Hub automatically blocks access in Kids mode.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable kids profiles for Kids Profiles. |
| `block_messaging` | `bool` | `true` | Configure block messaging in kids mode for Kids Profiles. |

## Secrets

| Key | Description |
| :--- | :--- |
| `parent_pin_hash` | Encrypted parent pin hash stored in the platform vault. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `switch.kids_profiles_enabled` | Active state of Kids Profiles |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `kids_profiles.enable` | Enable or disable Kids Profiles (fields: enabled: bool) |
| `kids_profiles.refresh` | Reload configuration for Kids Profiles |

## Events

- `cevlon.kids_profiles_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Kids Profiles**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet.
- Managed via **Store → Installed Plugins** (`kids-profiles`), Hub API, and Fleet Sync.

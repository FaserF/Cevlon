# Profiles & Access

## Overview

Core multi-profile, child allowlist, PBKDF2 PIN lockout, and startup session manager backed by profiles-core.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `profiles` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:profiles` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Core system plugin backed by `de.faserf:profiles-core` across TV, Phone, Desktop, and Hub.
2. Configure adult PIN protection and child app allowlists under **Settings → Profiles & Kids**.
3. At least one adult profile must always remain active.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Enable centralized profile switching, PIN lockout, and child allowlists. |
| `startup_mode` | `list(ask, resume_last)` | `ask` | Ask for profile selection on wake or resume the last authorized profile. |
| `max_failed_attempts` | `int(3,10)` | `5` | Number of failed PIN tries before applying a 60-second lockout. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.cevlon_active_profile` | Identifier of the currently authorized profile |
| `binary_sensor.cevlon_kids_mode_active` | True when a restricted child profile session is active |
| `sensor.cevlon_profile_count` | Total configured adult and child profiles |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `profiles.switch` | Switch active profile session (fields: profile_id: str) |
| `profiles.lock` | Revoke current unlocked profile authority and require re-entry |
| `profiles.list` | List configured profiles with role and protection flags |
| `profiles.verify_pin` | Validate a 4-digit PIN format and lockout state (fields: pin: str) |

## Events

- `cevlon.profile_switched`
- `cevlon.profile_locked`
- `cevlon.profile_pin_lockout`

## Hub REST API (System Plugin Control)

- `GET /api/v1/system-plugins/profiles/state` — Retrieve live entity state snapshot.
- `POST /api/v1/system-plugins/profiles/actions/{action}` — Invoke any action listed above.

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Profiles & Access**.
- If an expected entity or action is unavailable, confirm the plugin is enabled and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`profiles`), Hub API, and Fleet Sync.

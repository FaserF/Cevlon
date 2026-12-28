# Cast & Handoff

## Overview

AES-256-GCM encrypted cross-device Cast receiver/sender, Universal Handoff, NFC tap, and Clipboard Sync.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `cast-handoff` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:cast-handoff` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Connect sender and receiver devices to the same LAN or Tailscale/Headscale mesh network.
2. Pair devices once using the 6-digit ECDH verification code to enable AES-256-GCM encrypted Cast and clipboard handoff.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Configure enable cast & handoff for Cast & Handoff. |
| `require_sas_pairing` | `bool` | `true` | Configure require 6-digit sas pairing for Cast & Handoff. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `switch.cast_handoff_enabled` | Active state of Cast & Handoff |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `cast_handoff.enable` | Enable or disable Cast & Handoff (fields: enabled: bool) |
| `cast_handoff.refresh` | Reload configuration for Cast & Handoff |

## Events

- `cevlon.cast_handoff_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Cast & Handoff**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`cast-handoff`), Hub API, and Fleet Sync.

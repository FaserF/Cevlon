# OTP & Parcel Extractor

## Overview

Extracts 2FA/OTP codes for the active device clipboard and promotes DHL, parcel, and flight updates to Android 18 Live Updates.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `otp-parcel-extractor` |
| **Schema Version** | `2.1` |
| **Kind** | `autonomous_assistant` |
| **Integration Type** | `assistant` |
| **IoT Class** | `calculated` |
| **Quality Scale** | `platinum` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `js:otp-parcel-extractor` |
| **Platforms** | Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `notification_assistant` |

## Prerequisites & Setup

1. Grant Android Notification Listener access on phones for real-time OTP and parcel extraction.
2. Keep `otp_active_device_only: true` to limit one-time clipboard copies to the device currently in use.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Turn autonomous 2FA/OTP extraction and Live Update promotion on or off. |
| `otp_clipboard_ttl_seconds` | `int` | `120` | Auto-clear extracted one-time codes from the clipboard after this many seconds. |
| `otp_active_device_only` | `bool` | `true` | Copy extracted OTP codes only to the currently active device clipboard. |
| `parcel_live_updates` | `bool` | `true` | Promote DHL and parcel tracking notifications to Android 18 Live Updates. |
| `flight_live_updates` | `bool` | `true` | Promote flight boarding, gate, and delay notifications to Android 18 Live Updates. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.otp_parcel_extractor_actions` | Recent extracted items, digests, or draft suggestions |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `otp_parcel_extractor.run` | Run OTP & Parcel Extractor on current notification queue |

## Events

- `cevlon.otp_parcel_extractor_completed`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → OTP & Parcel Extractor**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`otp-parcel-extractor`), Hub API, and Fleet Sync.

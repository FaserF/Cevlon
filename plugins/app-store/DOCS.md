# Native App Store

## Overview

Unified Google TV-style native App Store combining Google Play intents, F-Droid, GitHub Releases, Windows WinGet, remote fleet installs, and an optional opt-in gplayapi power-user backend.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `app-store` |
| **Schema Version** | `2.1` |
| **Kind** | `virtual_app` |
| **Integration Type** | `virtual_app` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `internal` |
| **Availability** | `core_os` |
| **Removable** | No (core OS) |
| **Engine** | `native:app-store` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `virtual_app`, `home_shelves`, `search_provider` |

## Prerequisites & Setup

1. Core OS plugin: pre-enabled and protected from removal.
2. Standard sources (Google Play intents, F-Droid, GitHub Releases, and WinGet on Windows) work out of the box without credentials.
3. Keep `enable_gplayapi` disabled unless you explicitly accept Google Play ToS risk (`gplayapi_tos_accepted: true`).

## Power-User Backend Warning (`gplayapi`)

> **WARNING — Terms of Service Risk**
>
> The optional `gplayapi` backend (`enable_gplayapi`) uses an **unofficial Google Play Store Protobuf API client** (`com.auroraoss:gplayapi`).
> Automated or third-party access to Google Play APIs may violate Google's Terms of Service and can result in **rate limiting, session revocation, or account suspension**.
>
> - It is **strictly disabled by default** (`enable_gplayapi: false`, `gplayapi_tos_accepted: false`).
> - **Both** `enable_gplayapi` and `gplayapi_tos_accepted` must be explicitly enabled before any `gplayapi` request is allowed.
> - Default auth mode is `anonymous` (Aurora token dispenser). Use a Google account (`google_account`) only at your own risk via the encrypted plugin secret vault.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Show the unified App Store view, home shelves, and global app search provider. |
| `enable_play_intents` | `bool` | `true` | Open Google Play via market:// deep links with HTTPS fallback and track Play update notices. |
| `enable_fdroid` | `bool` | `true` | Search and check updates for open-source Android apps from F-Droid. |
| `enable_github_releases` | `bool` | `true` | Discover and download the latest APK or desktop installer assets directly from GitHub Releases. |
| `enable_gplayapi` | `bool` | `false` | Optional unofficial Google Play API client. Strictly disabled unless ToS warning is also accepted. |
| `gplayapi_tos_accepted` | `bool` | `false` | Acknowledge that unofficial Google Play API access may violate Google Terms of Service. |
| `gplayapi_auth_mode` | `str` | `anonymous` | Choose "anonymous" for Aurora dispenser sessions or "google_account" for vault credentials. |
| `prefer_silent_installer` | `bool` | `true` | Escalate APK/split installs via Shizuku, Root, or Loopback ADB before falling back to PackageInstaller prompts. |
| `enable_winget_desktop` | `bool` | `true` | Allow sanitized winget CLI installations and updates on Windows Desktop. |

## Secrets

| Key | Description |
| :--- | :--- |
| `gplay_email` | Optional email used only when gplayapi_auth_mode is set to google_account. |
| `gplay_aas_token` | Optional AAS token stored in the encrypted vault for power-user gplayapi logins. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `sensor.app_store_state` | Active status and summary metadata for Native App Store |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `app_store.open` | Launch Native App Store on the active surface |

## Events

- `cevlon.app_store_opened`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Native App Store**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`app-store`), Hub API, and Fleet Sync.

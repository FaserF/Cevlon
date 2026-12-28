# Launcher OTA Updates

## Overview

Checks and installs Cevlon self-updates from GitHub Releases with SHA-256 verification, channels, auto-update, silent install, and multi-version changelogs across Android, Desktop, and Web.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `update-source-launcher-ota` |
| **Schema Version** | `2.1` |
| **Kind** | `update_source` |
| **Integration Type** | `core_system` |
| **IoT Class** | `local_polling` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:update-source-launcher-ota` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `update_source` |

## Prerequisites & Setup

1. Works out of the box against official Cevlon GitHub Releases and verified `SHA256SUMS.txt` checksums.
2. On Android, allow **Install unknown apps** when prompted; on Windows, silent installs use Inno Setup `/VERYSILENT`.
3. Optionally set `custom_repo` (`owner/repo`) or `custom_feed_url` for signed self-hosted release feeds.

## Key Features

- **Channels**: `stable` (default), `beta` (pre-releases/RCs), `dev` (nightly/dev builds). Switching to `dev` automatically sets `check_interval_hours` to `4` (user-overridable).
- **Check Cadence**: Default `24h` + deferred check ~30s after launch. Configurable: `0` (manual), `4`, `6`, `12`, `24`.
- **3-Tier Auto-Update**:
  - `check_notify` (default): Notify via OS notification + in-app badge.
  - `background_download`: Download and verify SHA-256/signing key in background, then prompt to install.
  - `auto_install`: Stage verified update and silently install when idle or on exit (Android: Shizuku/Root; Windows: Inno Setup `/VERYSILENT` with 10s cancellable countdown toast).
- **Playback Deferral**: Suppresses heads-up alerts and automatic restarts while media playback is active.
- **Multi-Version Changelog**: Aggregates all releases between the installed and target version into categorized sections (*Highlights*, *Features*, *Fixes*, *Breaking*).
- **Custom Overrides**: Optional `custom_repo` (`owner/repo`) and `custom_feed_url` (signed Sparkle `appcast.xml` for Desktop).

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Check GitHub Releases (or a custom feed) for Cevlon updates. |
| `channel` | `list(stable\|beta\|dev)` | `stable` | Choose stable (default), beta (pre-releases/RCs), or dev (nightly builds; automatically switches checks to every 4h). |
| `check_interval_hours` | `list(0\|4\|6\|12\|24)` | `24` | Periodic background check cadence (0 = manual, default 24h on stable, 4h auto-selected on dev). |
| `auto_update_policy` | `list(check_notify\|background_download\|auto_install)` | `check_notify` | Choose check_notify (notify only), background_download (verify & stage), or auto_install (silent install when idle/on exit). |
| `silent_install` | `bool` | `true` | Use Shizuku/Root on Android or Inno Setup /VERYSILENT on Windows after signature and SHA-256 verification. |
| `notify_mode` | `list(os_and_badge\|in_app_only\|silent)` | `os_and_badge` | Control whether OS notifications and in-app badges are shown (os_and_badge, in_app_only, silent). |
| `defer_during_playback` | `bool` | `true` | Never interrupt active media playback with heads-up alerts or automatic restarts. |
| `custom_repo` | `str` | `""` | Optional owner/repo override for self-hosted forks or test channels. |
| `custom_feed_url` | `str` | `""` | Optional signed appcast.xml feed override (Windows Desktop). |
| `include_prerelease` | `bool` | `false` | Legacy compatibility flag mapped to beta/dev channels when channel is not set explicitly. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `update.cevlon_app` | Installed/latest/skipped Cevlon app & Hub version, progress, and release notes (installed_version, latest_version, skipped_version, in_progress, release_summary, release_url, auto_update, can_backup, supported_features) |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `update.check` | Trigger an immediate update check across this provider |
| `update.install` | Install an available update (fields: item_id: str, version?: str, backup?: bool) |
| `update.skip` | Skip the currently offered version (fields: item_id: str) |
| `update.clear_skipped` | Clear a previously skipped version (fields: item_id: str) |
| `update.release_notes` | Fetch full release notes markdown for an update item (fields: item_id: str) |

## Events

- `cevlon.update_available`
- `cevlon.update_installed`
- `cevlon.update_skipped`

## Hub REST API (HA Update Parity)

- `GET /api/v1/updates/items` — Returns items plus HA-compatible `entity_state` (`installed_version`, `latest_version`, `skipped_version`, `in_progress`, `release_summary`, `release_url`, `auto_update`, `can_backup`, `supported_features`).
- `POST /api/v1/updates/check` — Trigger immediate check across update providers.
- `POST /api/v1/updates/items/{item_id}/install` — Install update with optional `{"backup": true, "version": "..."}`.
- `POST /api/v1/updates/items/{item_id}/skip` / `/clear-skip` — Skip or un-skip the offered version.
- `GET /api/v1/updates/items/{item_id}/release-notes` — Retrieve full release notes markdown.

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Launcher OTA Updates**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`update-source-launcher-ota`), Hub API, and Fleet Sync.

---
title: "ADB Settings & UI Crawler Reference"
description: "FaserfConfigReceiver broadcast commands, full store parity, telemetry, and exhaustive UI crawler."
group: "Operations & Reference"
order: 70
---

# ADB Settings & UI Crawler Reference

Every launcher, tuning, ecosystem, OTA, dream/screensaver, cinema/MPV, phone-link, private-DNS, appearance, and plugin setting can be inspected, modified, reset, exported, or tested over ADB via `FaserfConfigReceiver` (protected by `android.permission.DUMP`).

## Quick CLI (`scripts/adb_ctl.py`)

```bash
python3 scripts/adb_ctl.py ping
python3 scripts/adb_ctl.py telemetry
python3 scripts/adb_ctl.py manifest
python3 scripts/adb_ctl.py routes
python3 scripts/adb_ctl.py list-settings
python3 scripts/adb_ctl.py get ota_channel
python3 scripts/adb_ctl.py set ota_channel dev
python3 scripts/adb_ctl.py reset ota_channel
python3 scripts/adb_ctl.py navigate settings --sub section_cinema
python3 scripts/adb_ctl.py action plugins.list
python3 scripts/adb_ctl.py state telemetry
python3 scripts/adb_ctl.py export-config --path /sdcard/cevlon-export.json
python3 scripts/adb_ctl.py import-config --path /sdcard/cevlon-export.json --mode replace
python3 scripts/adb_ctl.py crawl --profile auto --mode exhaustive --destructive-phase --out .e2e-out-crawl
```

## Base Broadcast Command

```bash
adb shell am broadcast \
  -n de.fabiseitz.launcher/app.flick.tv.FaserfConfigReceiver \
  -a de.fabiseitz.launcher.CONFIG_CMD \
  --es cmd <command> [extras...]
```

Responses are returned inline in `data="..."` (`result=1` = success, `result=0` = error). Secret keys (`*_token`, `*_password`, `*_api_key`) are redacted as `[REDACTED]` on read.

## Direct Commands

| `cmd` | Extras | Description |
|---|---|---|
| `set` / `get` / `reset` | `--es key <k> [--es value <v>]` | Manage any key across tuning, launcher, ecosystem, phone_prefs, wallpaper, ota, dream, cinema, phone_link, private_dns, appearance |
| `apply_json` | `--es json '{...}'` | Batch-update keys across all stores |
| `list_settings` | — | List every setting spec with store, type, range, default, and live value |
| `control` | `--es json '<base64-or-json>'` | Dispatch structured `ControlRequest` (`navigate`, `action`, `state`, `manifest`, `settings.*`, `logs`) |
| `telemetry_ping` | — | Fast `<50ms` state delta ping (`eventSeq`, `overlay`, `tab`, `topActivity`, `deltaErrors`, `deltaWarns`) |
| `telemetry_snapshot` | — | Full telemetry ring buffer + recent warnings/errors |
| `telemetry_reset` | — | Reset telemetry delta baseline counters |
| `open_overlay` | `--es target <route> [--es sub <s>]` | Open any registered `EcosystemOverlay` route (or close) |
| `export_full_config` | `--es path <p> [--es format json\|zip]` | Export complete launcher configuration bundle |
| `import_full_config` | `--es path <p> [--es mode merge\|replace]` | Restore complete launcher configuration bundle |
| `setup_status` / `setup_show` / `setup_step` / `setup_skip` / `setup_complete` / `setup_reset` | `--es step <s>` / `--ez permanent true` | Control first-run setup wizard |
| `ambilight_status` / `ambilight_calibrate` / `ambilight_restore` | — | Ambilight diagnostics & calibration |
| `eye_care_status` / `eye_care_test_break` / `eye_care_cinema_pause` / `snooze_list` / `snooze_clear` | `--es topic <t>` | Eye-care & snooze controls |
| `dump_config` / `dump_logs` / `dump_log_counts` / `dump_errors` | — | Redacted config and structured log dumps |

## Extended Stores (`store=...`)

| Store | Keys |
|---|---|
| `tuning` | `ambilight_*`, `smart_feed_*`, `ui_text_scale`, `ui_compact` |
| `launcher` | `navigation_sound`, `large_text`, `compact_tiles`, `show_*`, `clock24` |
| `ecosystem` | HA/MQTT/Media Hub URLs, layout, `apps_only_mode`, `form_factor_override`, etc. |
| `phone_prefs` | `phone_icon_shape`, `phone_themed_icons`, `phone_grid_cols`, `phone_grid_rows`, `phone_auto_dpi_grid`, `phone_dock_slots`, ... |
| `wallpaper` | `wallpaper_source_mode`, `wallpaper_interval_seconds` |
| `ota` | `ota_channel`, `ota_check_interval_hours`, `ota_auto_update_policy`, `ota_silent_install`, `ota_notify_mode`, `ota_defer_during_playback` |
| `dream` | `dream_ken_burns`, `dream_oled_shift`, `dream_layout_mode`, `dream_reddit_subs`, `dream_show_*`, `dream_energy_saver`, `dream_calendar_lookahead_hours` |
| `cinema` | `cinema_dolby_vision_enabled`, `cinema_hdr_to_sdr`, `cinema_match_frame_rate`, `cinema_match_resolution`, `cinema_audio_passthrough`, `cinema_max_volume`, `cinema_subtitle_scale`, `cinema_shader_preset`, `cinema_ambient_lighting`, `cinema_debug_logging`, `cinema_trailer_backend` |
| `phone_link` | `phone_link_enabled`, `phone_link_auto_clipboard`, `phone_link_hub_url` |
| `private_dns` | `pdns_tile_mode` (`OFF_ON`, `OFF_ON_AUTO`, `CYCLE_ALL`) |
| `appearance` | `selected_theme_id`, `active_profile_id`, `language` (`system`/`en`/`de`), `theme` (`dark`/`light`/`system`) |

## Extended `cmd=control` Actions & State Scopes

- **Telemetry**: `ui.ping_state`, `ui.telemetry.snapshot`, `ui.telemetry.reset` (state scope: `telemetry`)
- **Plugins**: `plugins.list`, `plugins.set_enabled`, `plugins.set_platform_enabled`, `plugins.configure`, `plugins.reset`, `plugins.uninstall` (state scope: `plugins`)
- **Notifications & Keys**: `notif_hide.list/add/remove/sweep`, `button_mapper.status/set_enabled/reset`, `pdns.toggle/set_tile_mode`, `aod.toggle`
- **Wellbeing, Profiles & Wizard**: `eye_care.status/test_break/cinema_pause`, `snooze.list/clear`, `profiles.list/select`, `setup.status/show/step/skip/complete/reset`
- **Backup**: `config.export_full`, `config.import_full`, `config.backup_now`, `config.backup_status`

## Multi-Signal Android Phone & TV UI Crawler

`scripts/android_ui_crawler.py` (and upstream `faserf-ctl crawl`) clicks/activates routes, tabs, settings sections, and unique controls while deduplicating repeated list items.

- **Phone (`--profile phone`)**: taps each unique clickable/checkable node.
- **TV (`--profile tv`)**: sweeps D-pad to detect `FOCUS_TRAP` and presses `DPAD_CENTER`.
- **Signals**: `CRASH`, `ANR`, `ERROR_LOG`, `STUB`, `NO_OP`, `FOCUS_TRAP`, plus `EXTERNAL_INTENT` (auto-returns to app).
- **Destructive phase (`--destructive-phase`)**: snapshots via `export_full_config`, exercises deferred destructive controls last, and restores via `import_full_config` in `finally`.
- **Allowlist**: `e2e/crawl_allowlist.json`.
- **CI integration**: `.github/workflows/e2e.yml` invokes `scripts/verify_android_e2e.sh` for both `android-phone-e2e` and `android-tv-e2e` (`smoke` ~90s on PR/main; `exhaustive` ~270s + destructive restore + strict fail on `crash,anr,stub,no_op` on release tags).

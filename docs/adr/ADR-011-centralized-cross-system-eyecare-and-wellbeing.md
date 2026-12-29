# ADR-011: Centralized Cross-System Eye Care & Wellbeing Suite

- **Status:** Accepted
- **Date:** 2026-12-29
- **Deciders:** FaserF / Cevlon Platform

## Context

Previously, Eye Care and Wellbeing controls were fragmented across Android (`MindfulSessionTracker` + `WellbeingReminderSync` running duplicate reminder loops), Desktop (unwired idle check, no circadian display filter), Web (missing UI, broken JSON keys), and Hub (`wellbeing_routes.py` expecting `reminder_type`/`minutes` while clients sent `kind`/`snooze_minutes`, sharding mobile auth by `X-Device-Id`, and resetting all screen time when acking one reminder).

## Decision

1. **Hub v2 SSoT (`server/hermes_hub/wellbeing_{models,ha,routes}.py`):**
   - Canonical `WellbeingConfigV2` schema (aligned with `FaserF/repo-template/shared/notifications/wellbeing-reminder.schema.json`) with fresh-install Opt-In defaults (`preset: "off"`, 1-click `"calm_defaults"` -> `"relaxed"`), v1->v2 migration clamping legacy nagging defaults to calm `"standard"`, and per-device-class overrides (`phone`, `tv`, `desktop`, `web`).
   - Canonical `_auth_uid()` (never sharding by `X-Device-Id`), per-reminder `ack_baseline_minutes` isolation, cross-device SSE + LiveSync broadcasts (`config_updated`, `cinema_pause`, `ack`, `snooze`, `heartbeat`), 60s TTL-cached HA context (`sun.sun`, presence, cinema, meeting, CO2, humidity), and 30-day rolling local analytics (`DATA_DIR/wellbeing_history.json`).
2. **Single Calm-First Reminder Engine (`repo-template` `WellbeingReminderEngine`):**
   - Retires duplicate `MindfulSessionTracker` reminder firing on Android.
   - Enforces daily caps, natural-break grace on TV, configurable snooze (`5/10/15/30m`), and strictly opt-in firm escalation (`NAGGING` / `CRITICAL_OVERLAY`).
   - Keeps the 20-20-20 peripheral corner dot strictly **Android TV only**.
3. **OS-First Display Filters Across All Platforms:**
   - **Android Phone:** Native Night Display / Extra Dim (`WRITE_SECURE_SETTINGS`) -> safe overlay fallback.
   - **Android TV:** Shizuku-first then Root `SurfaceFlinger` color matrix -> in-window/overlay fallback + HDR/cinema/sensitive-package pause + HA Bias Light.
   - **Windows Desktop:** Built-in Windows Night Light toggle (HKCU CloudStore `bluelightreductionstate` with reversible snapshot & `ms-settings:nightlight` fallback; **no Win32 gamma ramp**) + in-app Compose tint + Win32 idle/fullscreen detection.
   - **Linux Desktop:** Optional `sct` + Compose tint + `xprintidle`.
   - **Web / PWA:** Non-interactive CSS circadian tint/dim/wind-down overlay auto-pausing on Cinema Pause or fullscreen video.
4. **Unified Settings & Quick Controls:**
   - Mounted inside Settings (aligned with ADR-006, alongside Focus & DND) plus compact Quick Controls across Web header, Desktop header, and Android Control Center.
   - `source-wellbeing` remains a thin notification-mesh adapter with `broadcast_dismiss: true`.

## Consequences

- Single calm, customizable, cross-device Wellbeing experience with zero duplicate prompts.
- Real OS-level filters and instant cross-device Ack / Snooze / 2h Cinema Pause synchronization.
- Local-only 30-day analytics with export and reset (zero cloud telemetry).

---
title: "Android Automation Tasks"
description: "Automation intents and Android automation integration examples."
group: "Smart Home"
order: 44
---

# Android 16–18 Automation (`AppFunctions`) & App Tasks Guide

Cevlon integrates natively with Android 16–18's **Automation** (`AppFunctionService`) and **App Tasks** (`shortcuts.xml` capabilities + `LocusId`) so the system's Default Digital Assistant (e.g., Google / Gemini) can invoke launcher actions safely and predictably.

## Architecture

- **`FaserfSystemAppFunctionService`** (`android.app.appfunctions.AppFunctionService`, API 36+)
  - Exported in `AndroidManifest.xml` with `android.permission.BIND_APP_FUNCTION_SERVICE` and `<action android:name="android.app.appfunctions.AppFunctionService" />`.
  - Translates incoming `ExecuteAppFunctionRequest` `GenericDocument` parameters to JSON, invokes `LauncherAppFunctionsBridge.executeFunction(...)`, and returns `ExecuteAppFunctionResponse` (`PROPERTY_RETURN_VALUE`) or typed `AppFunctionException` codes (`ERROR_FUNCTION_NOT_FOUND`, `ERROR_INVALID_ARGUMENT`, `ERROR_DENIED`, `ERROR_CANCELLED`).
- **`FaserfLauncherAppFunctionService`** (internal `exported="false"`)
  - Retained for in-process `LocalBinder` callers and API < 36 intent dispatch.
- **`LauncherAppTasksCatalog` & `LauncherAppFunctionsBridge`**
  - Single registry defining 14 tool specs with JSON parameter schemas, risk tiers, and Magic Cue `LocusId` tags.

## Tool Catalog & Risk-Tiered Confirmation

| Tool ID | Risk Tier | Description | Confirmation |
| --- | --- | --- | --- |
| `ha.toggle_entity` | `LOW` | Toggle Home Assistant light/switch/cover/script | Immediate |
| `ha.activate_scene` | `LOW` | Activate Home Assistant scene | Immediate |
| `ha.get_status` | `LOW` | Compact summary of active lights & entities | Immediate |
| `ha.set_climate` | `MEDIUM` | Set target temperature (°C) on climate entity | Required (`confirmed=true`) |
| `routine.execute` | `MEDIUM` | Run configured launcher automation routine | Required (`confirmed=true`) |
| `media.control` | `LOW` | Playback: `play`, `pause`, `play_pause`, `next`, `prev` | Immediate |
| `media.search` | `LOW` | Open Media Hub search for movies/series/music | Immediate |
| `jellyfin.play_pick` | `LOW` | Search/open a Jellyfin pick | Immediate |
| `tv.remote_action` | `LOW` | Open TV remote or send command | Immediate |
| `hermes.ask_assistant` | `LOW` | Open Hermes / Jarvis assistant with prompt | Immediate |
| `wellbeing.manage` | `LOW` | Acknowledge, snooze, or check wellbeing reminder | Immediate |
| `dns.toggle_private_dns` | `HIGH` | Switch Private DNS / ShieldDNS protection mode | Required (`confirmed=true`) |
| `launcher.open_surface` | `LOW` | Open surface (`settings`, `music`, `cinema`, `tv_remote`, `hermes`) | Immediate |
| `launcher.search_apps` | `LOW` | Open universal launcher search | Immediate |

Unconfirmed `MEDIUM` / `HIGH` calls fail closed with `SecurityException("confirmation_required:<functionId>")` (mapped to `AppFunctionException.ERROR_DENIED`).

## App Tasks (`shortcuts.xml` Capabilities)

`app/src/main/res/xml/shortcuts.xml` declares static shortcuts plus four `<capability>` entries:

- `actions.intent.OPEN_APP_FEATURE` → `faserf-app://{feature}`
- `actions.intent.PLAY_MEDIA` → `faserf-app://music?q={query}`
- `actions.intent.GET_THING` → `faserf-app://settings?q={query}`
- `actions.intent.SET_SETTING` → `faserf-app://private_dns?mode={mode}`

Dynamic shortcuts and `LocusId` context hints (`locus:smarthome`, `locus:media`, `locus:hermes`, `locus:routines`, `locus:tv_remote`, `locus:wellbeing`, `locus:security`) are published by `LauncherAppFunctionsBridge.publishDynamicShortcuts(context)`.

## Pixel Setup & Verification

1. Open **Settings → Apps → Cevlon → Automation**.
2. Verify **Default digital assistant** (e.g., Google) shows **Allowed**.
3. Use `LauncherAppFunctionsBridge.openAndroidAutomationSettings(context)` to jump straight to App Info / Automation settings.

## Cross-Platform Native Notification Policy

All surfaces consume `de.faserf.notify.NotificationSurfacePolicy` (`repo-template/android-packages/notify-core`):

- **Android Mobile**: Native OS notifications only (with Android 16–18 `promotedShortText` chip support). Custom `WindowManager` overlays and edge dots are disabled.
- **Windows Desktop**: Native WinRT Toast first; custom escalation overlay only if native delivery fails on a critical escalation.
- **Web PWA**: Service Worker `showNotification` + Badging API (`setAppBadge` / `clearAppBadge`); in-app overlay is suppressed when `Notification.permission === "granted"`.
- **Android TV**: Keeps custom overlay and peripheral edge dot (no interactive mobile notification shade).

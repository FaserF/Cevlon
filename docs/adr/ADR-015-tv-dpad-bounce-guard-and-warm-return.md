# ADR-015: TV D-Pad Bounce Guard, DreamActivity Fix, `:ambilight` Isolation & Warm-Return Optimization

- **Status:** Accepted
- **Date:** 2026-12-31

## Context

Live MCPHub ADB diagnostics on a 2 GB RAM, 32-bit Android 11 TCL Smart TV Pro (`de.fabiseitz.launcher` v0.12.0) identified the root causes of intermittent double D-pad jumps and slow Back-to-Home transitions:

1. **Double D-Pad / 2-row jumps:** `VolumeInputDebouncer` only covered volume keys; `TvVerticalDpadPacer` used 115 ms wall-clock cooldown (bypassed after 550–1,750 ms blocking GC stalls); `focusRowTarget` committed `activeRowKey` before scroll completion; `TvFocusSurface` chained duplicate `.clickable` + `.focusable`; and `LauncherAccessibilityService` traversed Compose semantics on every launcher `TYPE_WINDOW_CONTENT_CHANGED`, causing `AccessibilityDelegate` log storms and GC churn.
2. **DreamActivity crash killing Home:** Running `HermesTvDreamService` in `:dream` triggered Android 11's `ClassCastException: BinderProxy cannot be cast to DreamService$DreamActivityCallback` inside `main`, causing `ActivityTaskManager` to force-finish `MainActivity` every time the screensaver started.
3. **Slow Back-to-Home & GC pressure:** `MainActivity.onStop()` immediately tore down `runtime`/`homeAssistant`/`bridge`/`ecosystem` sockets, `stateNotNeeded="true"` dropped saved Home state on kill, `onTrimMemory` cleared Coil cache and `ActiveHomeBackdropHolder`, and `ScreenCaptureService` ran MediaProjection/ImageReader inside the main UI process.

## Decision

1. **Keep Dream components in-process (`feature/hermes-jarvis`):** Remove `android:process=":dream"` from `DreamActivity`, `HermesTvDreamService`, and `HermesChargingAmbientDreamService` for API 30 compatibility, and guard `DreamProcessExitScheduler` so `Process.killProcess` never terminates the main launcher process.
2. **Strict 220 ms hardware D-pad guard & single-flight row focus (`feature/ha-mqtt-bridge`, `app`):** Add `DpadInputDebouncer` (220 ms tap / 200 ms held-repeat checking both hardware `eventTime` and wall-clock deltas) in `LauncherAccessibilityService.onKeyEvent`; skip self-package `TYPE_WINDOW_CONTENT_CHANGED` traversal; remove redundant `.focusable()` from `TvFocusSurface`; upgrade `TvVerticalDpadPacer` to 220 ms/200 ms + `eventTimeMs` + bounded single-flight transition lock; align `GoogleTvTopTabs` `downGuard` to 220 ms.
3. **Isolate `:ambilight`, keep `:bridge` co-located:** Run `ScreenCaptureService` and `CapturePermissionActivity` in `android:process=":ambilight"` with `AmbilightIpcBridge`. Keep `HaMqttBridgeService` and `LauncherAccessibilityService` in the main process to preserve `oom_adj = 200` LMK protection on 2 GB TVs and zero-copy `NotificationListener`/`ButtonMapper`/`FleetUpdate` wiring.
4. **20 s TV warm-return grace & cache retention (`app`):** Replace `stateNotNeeded="true"` with `alwaysRetainTaskState="true"`, add `TvWarmReturnPolicy` (20 s interactive TV teardown grace window; skip redundant resume hydration on warm return), defer `syncCinemaVault()` on TV past idle, retain `ActiveHomeBackdropHolder` across trim on TV, and skip Coil memory-cache trimming on `SOFT_BACKGROUND`.

## Consequences

- Android 11 screensaver activation no longer kills `MainActivity`, eliminating forced cold restarts on Back-to-Home.
- Rapid BT/IR/CEC D-pad bounces and post-stall bursts advance strictly 1 item/row per press.
- Quick app switches (e.g., SmartTube/Settings -> Home) stay warm with active backdrop and Home icons cached in RAM.
- Covered by unit tests (`DreamIpcAndProcessTest`, `DpadInputDebouncerTest`, `AmbilightIpcBridgeTest`, `TvWarmReturnPolicyTest`).

## Addendum (2027-01-01): EyeCare Blue-Light Lag & Bridge Notification Churn

- **Root cause:** `MainActivity.onStart()` skipped `eyeCare.setLauncherForeground(true)` at cold boot while `eyeCare` initialized lazily 6s later, leaving the fullscreen `TYPE_APPLICATION_OVERLAY` (`FaserF EyeCare Filter`) mounted over `MainActivity` and forcing GLES compositing on Mali-G31 (`GPU p95 = 4950ms`). Additionally, `EyeCarePrivilegedShell` lacked a `LoopbackAdbClient` fallback and parcel return-code verification; `HybridEyeCareDriver` set `FLAG_HARDWARE_ACCELERATED` and pre-API-31 `alpha = 0.78f` on the flat-color TV overlay; and `HaMqttBridgeNotificationHelper` re-enqueued identical `NOTIF_ID = 4201` notifications every 60s.
- **Fix:**
  - Track `isLauncherActivityForeground` on `FaserfEcosystemHost` and sync it into `EyeCareEcosystemCoordinator` at `start()`.
  - Extract `EyeCareTvRoutingPolicy` (`HARDWARE` / `IN_WINDOW` / `SYSTEM_OVERLAY` / `OFF`), skip redundant 30s `driver.apply` and `UsageStatsManager` sampling on TV launcher foreground, serialize routing off-main, and add verified `LoopbackAdbClient` Tier-2 fallback in `EyeCarePrivilegedShell`.
  - Upstream in `FaserF/repo-template` (`HybridEyeCareDriver`): omit `FLAG_HARDWARE_ACCELERATED` and `ValueAnimator` redraws on TV, use `alpha = 1.0f` below API 31 (avoids double-alpha plane blend), and short-circuit no-op `removeOverlay()`.
  - Deduplicate `HaMqttBridgeNotificationHelper.updateNotification()` by state/host/count/companion/locale key to stop 60s `notification_enqueue` spam.
- **Tests:** `EyeCareTvRoutingPolicyTest`, `HaMqttBridgeNotificationTextTest`, `TvWarmReturnPolicyTest` (deprecated `TRIM_MEMORY_COMPLETE` warning removed), upstream `TvHardwareColorDriverTest`.

## Addendum (2027-01-01): Duplicate Inputs in Launcher, Media Apps & Volume via A11y Key Filter Stall

- **Root cause (live ADB on TCL Smart TV Pro):** `TCL_RC902V_U1` sends strictly 1 `ACTION_DOWN` and 1 `ACTION_UP` per tap. However, `LauncherAccessibilityService` statically requested `FLAG_REQUEST_FILTER_KEY_EVENTS` (routing every TV key through `system_server` `AccessibilityInputFilter` -> app main thread) while subscribing to `TYPE_WINDOW_CONTENT_CHANGED` (120 ms) and calling synchronous `rootInActiveWindow?.findFocus(FOCUS_INPUT)` every 150 ms on foreign apps (e.g., third-party media players). Full `AccessibilityNodePrefetcher` tree walks blocked main thread for 549–1,438 ms and triggered 40 MB+ GC pauses (`2.038s` concurrent GC, `Slow dispatch 1113ms/8686ms`). Delayed `ACTION_DOWN` release (`>= 400ms` `KeyRepeatTimeout`) caused `InputDispatcher` to synthesize `repeatCount = 1..4` at 50 ms intervals **after** `AccessibilityInputFilter`, producing 2–3x duplicate D-pad and Volume steps bypassing `DpadInputDebouncer` / `VolumeInputDebouncer`.
- **Fix:**
  - Add `AccessibilityKeyFilterPolicy` (`feature/ha-mqtt-bridge`) so `FLAG_REQUEST_FILTER_KEY_EVENTS` is requested dynamically only when Button Mapper recording is active or at least one enabled rule binds a hardware `keyCode`/`scanCode` (pure OEM package-intercept rules do not filter keys).
  - Update `launcher_accessibility_config.xml`: subscribe only to `typeWindowStateChanged|typeViewFocused`, drop static `flagRequestFilterKeyEvents` and `flagRetrieveInteractiveWindows` (keep `android:canRequestFilterKeyEvents="true"`).
  - Move `findFocus(AccessibilityNodeInfo.FOCUS_INPUT)` (direct query, no `rootInActiveWindow` tree prefetch) and browser URL inspection onto a single-threaded background executor (`launcher-a11y-bg`) with 200 ms coalescing and `isLikelyEditableClass` fast-path filtering; sync key-filter flag from `ButtonMapperStore.save`/`invalidateCache` and `ButtonMapperEngine.startRecording`/`stopRecording`.
- **Tests:** `AccessibilityKeyFilterPolicyTest`.

# ADR-016: Professional Notifications, Grouped Sub-Notifications & Opt-In Transit Live Updates

- **Status:** Accepted
- **Date:** 2027-01-01

## Context

Real-world Android phone feedback surfaced four structural UX gaps in Cevlon's notification stack:

1. **Missing Telegram & third-party messages during Focus:** `NotificationDigestCoordinator` cancelled every `PASSIVE_MIRROR` notification held by Focus (`heldByFocus == true`) directly from the OS shade, making Telegram/WhatsApp/Reddit vanish instead of letting native Android DND silence them. Furthermore, `sweepActiveNotifications` skipped `PASSIVE_MIRROR` apps, so active notifications never reached the Notification Center.
2. **Flat, truncated summaries with no sub-notifications:** Scheduled Focus Summaries and Central Updater notifications posted a single collapsed card with truncated previews (`72`–`80` chars) and zero per-app/per-update child sub-notifications, while single notifications were redundantly wrapped in an outer `Cevlon · 2 ^` group summary.
3. **Fragmented Notification Center:** `LauncherNotificationHub.inbox` (HA, Central Updater, Launcher OTA, Hermes, MQTT) was invisible inside the Phone `AiNotificationHubScreen`, which also lacked full `MessagingStyle`/`InboxStyle`/`BigTextStyle` extraction, expandable sub-notification rows, and inline replies.
4. **Always-on S-Bahn Live Updates:** `TransitLiveUpdateNotifier` automatically promoted a persistent Live Update for every imminent departure inside `walkMinutes + 15` minutes all day long instead of tracking opt-in trips or weekday commute windows.

## Decision

- **Non-Destructive Focus Handling (`NotificationDigestCoordinator`):** Add `cancelShadeDuringFocus: Boolean = false` to `NotificationDigestConfig` and a pure `shouldCancelFromShade(...)` policy. Third-party apps in `PASSIVE_MIRROR` stay visible in the shade during Focus (silenced by OS DND), while still being recorded with `heldByFocus = true` for Focus Summaries. `sweepActiveNotifications` now ingests all active third-party notifications. `onOsNotificationRemoved` flips `activeInShade = false` while retaining 24h history.
- **Full Rich Content Extraction (`NotificationDigestCoordinator` + `EncryptedNotificationDigestStore`):** Extract `MessagingStyle` messages (with `conversationTitle`), `InboxStyle` (`EXTRA_TEXT_LINES`), `EXTRA_BIG_TEXT`, and `EXTRA_SUB_TEXT` into `CapturedNotificationItem.detailLines` (deduplicated and merged on key-collapse/re-post, capped at 12 lines × 400 chars). Increase heuristic preview line budget to `8 × 220` chars and fix singular/plural EN/DE narrative grammar.
- **Native Grouped Sub-Notifications & Single-Item Unwrapping:**
  - `SilentDigestNotifier.postScheduledSummary`: single cluster posts one standalone rich `BigTextStyle` card with direct `"Open app"` action; 2+ clusters post up to 4 per-app child notifications (`SCHEDULED_SUMMARY_GROUP_KEY`, `GROUP_ALERT_SUMMARY`) plus one summary parent.
  - `FleetUpdateNotificationBuilder` + `LauncherUpdateNotifier`: single update posts one standalone rich `BigTextStyle` card (version transition + changelog snippet + `"Update"` action via `ACTION_UPDATE_SINGLE`); 2+ updates post individual child sub-notifications (`FLEET_CHILD_ID_BASE`, overflow card if `> 4`) plus one summary parent (`InboxStyle` + `"Update all"`). Single OTA notices suppress redundant group summary wrappers. Both OTA and Central Updater upsert into `LauncherNotificationHub.inbox`.
- **Unified Expandable Notification Center (`AiNotificationHubScreen`, `AiNotificationHubDetailsComponents`, `NotificationCenterDrawer`):** Surface `LauncherNotificationHub.inbox` alongside full-swept OS clusters, show expandable `UnifiedHubInboxCard` and `SubNotificationItemRow` entries with full untruncated `detailLines`, `Live`/`Focus` status pills, per-item dismiss, and inline reply wired to `MessagingNotificationBridge.sendInlineReply`.
- **Opt-In Transit Live Updates (`TransitLiveUpdatePolicy` + `TransitLiveUpdateStore`):** Default mode is `PINNED_ONLY` (explicitly tracked departures only via the Transit Live Board `"Track live"` toggle), with optional `COMMUTE_HOURS` (weekday 06:30–09:30 / 16:30–19:30, DND-aware) and `OFF`. Every Transit Live Update includes a direct `"Stop tracking"` (`transit:stop_live`) action handled in `NotificationActionReceiver`.

## Consequences

- Telegram, WhatsApp, and other mirrored apps remain visible in the Android shade during Focus while still populating the Focus Summary and Notification Center.
- Users receive clean native Android expandable groups modeled after Google apps / Home Assistant Companion with full version transitions, changelogs, message threads, and direct per-item actions.
- Transit Live Updates no longer spam the shade for every passing S-Bahn; users opt in per trip or enable weekday commute hours in Settings.
- All modified and new files remain `<= 500` lines and depend only on published `de.faserf:*:12.7.0` APIs.

# ADR-010: Refined Liquid Glass, TV D-Pad Guard, Smart Charset Decoding & Trampoline-Free Notifications

- **Status:** Accepted
- **Date:** 2026-12-29

## Context

Live Phone and TV feedback surfaced recurring structural issues:

1. Central radial glow blobs in `FaserfWidgetSurface`, competing accent colors, clipped/empty smart widgets, raw `Surface` Discover cards, and overlapping translucent phone menus.
2. TV left-channel-gutter D-Pad Up/Down trapped by `FlickScreen`'s root row-jump interceptor, plus unfocusable `.clickable()` controls and loud hero carousel auto-advancing.
3. Android 12+ notification trampoline blocks and missing `faserf://` manifest scheme breaking `"Open Updater"` and notification action buttons.
4. ISO-8859-1 / Windows-1252 RSS feeds (e.g. Golem.de) producing mojibake (`Saint-Jï¿½rï¿½me`, `fï¿½r`), non-uniform Settings search/row heights, and monochrome icon synthesis falling back to full color on WhatsApp/badge icons.

## Decision

Centralize every reusable fix in `FaserF/repo-template` and enforce invariants via CI unit tests in `FaserF/Cevlon`:

- **Surface & Widgets (`widget-ui`):** Replace central radial glow with subtle top-edge sheen + specular 1dp rim; harmonize controls to Material You `primaryContainer`/`secondaryContainer`; use `FlowRow` in `FaserfWidgetActionBar`; tighten compact header budget.
- **Icons & Launch Transitions (`compose-designsystem`):** Fix `MonochromeIconSynthesizer` internal-contrast detection and empty native `<monochrome>` fallback in `AdaptiveAppIconRenderer`; honor `themedIcons && themedDrawerIcons` in App Drawer; centralize `PixelAppLaunchTransitions` and `FaserfModalOverlayScrim`.
- **Charset & EN/DE Text (`faserf-common`):** Introduce `SmartCharsetDecoder` (BOM + `Content-Type` + XML/meta prolog detection, Latin-1 -> Windows-1252 upgrade, XML prolog normalization) and expand `NewsXmlUtils.decodeEntities`, wired into RSS/reader/enricher pipelines with `SmartCharsetDecoderTest`.
- **Settings (`settings-ui`):** Add scroll-collapsing top `PixelSearchPill` across root and sub-pages and uniform `heightIn(min = 56.dp)` row geometry.
- **Notifications (`notify-android` + `app`):** Resolve URI/routine notification actions directly via `PendingIntent.getActivity` (no trampoline), register `faserf://` in `AndroidManifest.xml` and `EcosystemDeepLinkRouter`, use explicit `MainActivity` intents in `LauncherUpdateNotifier`, and guard with `NotificationActionRoutingTest`.
- **TV D-Pad & Carousel (`app`):** Suppress root vertical row-jump while `gutterFocused || reorderingChannelId != null`, wire explicit gutter `FocusRequester` chains, add silent 15s `HeroWallpaperBrowseState.autoAdvance`, fix unfocusable `.clickable` controls, and guard with `TvDpadFocusAuditTest` and `TvChannelGutterFocusTest`.
- **Cevlon Hub & Web:** Apply distinct frosted backdrop scrim (`0.80f -> 0.76f`) on `PhoneMinusOneDashboard`, typographic news/monogram fallbacks, mutual-exclusion overlay dismissal in `PixelPhoneShell`, and `.faserf-liquid-glass` utility in `web/src/index.css`.

## Consequences

- Shared UI, charset, notification, and transition fixes propagate automatically to all `FaserF/repo-template` consumers.
- CI unit tests block future regressions in TV D-Pad focusability, channel gutter navigation, notification routing, and RSS encoding.

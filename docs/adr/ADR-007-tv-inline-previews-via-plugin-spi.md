# ADR-004: TV-Mode Inline Previews via Plugin SPI

- **Status:** Accepted
- **Date:** 2026-12-29
- **Deciders:** FaserF / Cevlon Platform

## Context

Leanback/TV browsing benefits from quick visual previews when dwelling on hero banners or media cards, without introducing distracting auto-play on desktop/mobile browsers or hardcoding third-party streaming vendors into the core shell.

## Decision

1. **TV-Only Scope (`isTv` Gate):**
   - `TvInlinePreviewCard` is strictly a NO-OP when `!isTv` (no `<video>` elements, no preview timers, no network calls on desktop/mobile web).
   - Default enabled on TV layouts for the `faserf_default` opt-in preset, with user controls for toggle, dwell speed (`fast`, `normal`, `relaxed`), and max resolution (`480p`, `720p`, `1080p`).
2. **Single-Active Coordinator:**
   - `TvInlinePreviewCoordinator` enforces a single active muted `<video muted playsInline>` instance at a time, applies dwell debounce (`getHeroDwellMs` / `getCoverDwellMs`), respects `prefers-reduced-motion`, and auto-releases on blur/visibility change.
3. **Plugin SPI (`/api/v1/media/preview/resolve`):**
   - Backend preview resolution is dispatched through the `InlinePreviewProvider` registry keyed by `source_plugin` with storyboard frame fallbacks when direct streams are unavailable. Core shell code contains zero hardcoded third-party streaming adapters.
4. **Seamless Fullscreen Continue:**
   - Clicking/pressing Enter during an active non-trailer preview captures the current playback position and passes `startMs` through `buildFullscreenContinueUrl` into `CinemaPlayerPanel` / `VideoPlayerPanel`. Trailer previews always start fullscreen playback at `0ms`.

## Consequences

- Smooth, low-overhead TV browsing with muted previews and instant resume handoff.
- Desktop and mobile web UX remains completely unchanged.
- New media plugins can provide inline previews solely by registering a resolver in the backend SPI.

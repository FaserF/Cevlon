# ADR-017: Unified Settings Full-Bleed Slot & Responsive Row Hygiene

- **Status:** Accepted
- **Date:** 2027-01-02
- **Scope:** `FaserF/repo-template` (`v12.7.6`–`v12.7.7`), `FaserF/Cevlon` (Android Phone/TV, Desktop, Web/PWA)

## Context

Multi-surface UI/UX auditing and narrow-phone inspection of `Plugins & Updates` identified seven systemic layout defects caused by nesting full-featured hub screens inside standard settings card rows and leaving action rows unconstrained:

1. **Truncated segmented tabs** (`Upda... | Instal... | Mark...`) on narrow mobile widths.
2. **Vertically clipped hero cards** (`UpdateHeroCard`) inside nested fixed-height scroll slots.
3. **Mid-word wrapped primary buttons** (`Up/dat/e/All`) competing against un-weighted `"Pending Updates (N)"` titles in `Arrangement.SpaceBetween` rows.
4. **Multi-row uneven category chips** using wrapping `FlowRow` instead of a single horizontally scrollable strip.
5. **Duplicate sub-page chrome** — persistent `"Search Settings"` pill and account avatar stacked above inline `"Filter updates…"` search fields.
6. **Indented nested `CustomSlot` cards** (`54.dp` start offset inside `Pixel11ProEntryRow`) compressing embedded hub content.
7. **Translucent bottom mini-player bleed-through and touch leakage** obscuring list tails and allowing accidental taps behind `PhoneDockIslandPlayer`.

## Decision

### 1. Centralize Layout Contracts in `FaserF/repo-template` (`v12.7.6`–`v12.7.7`)

- Added `fullBleed: Boolean = false` to `SettingsEntry.CustomSlot` (`SettingsModels.kt`).
- Extracted `Pixel11ProTopBar.kt`: collapses the permanent search pill and account avatar on sub-pages (`!isAtRoot`) into an app-bar search toggle action, and uses compact `TopAppBar` when `hasFullBleedSlot` is true.
- Updated `Pixel11ProSettingsShell.kt` and `GoogleTvStreamerDetailPane.kt` to render `fullBleed` slots directly in `Box(Modifier.fillMaxSize())` without outer `LazyColumn` or card wrapping.
- Removed the `54.dp` start indentation for inline `CustomSlot` entries in `Pixel11ProEntryRow.kt` and omitted blank headers.
- Updated `UnifiedPluginAndUpdateHub` and `UnifiedUpdateCenter` with `BoxWithConstraints` non-truncating segmented tabs (`horizontalScroll` below `380.dp`, `softWrap = false`), single-row keyed `LazyRow` category chips, `FlowRow` hero actions (`UpdateHeroCard`), `Modifier.weight(1f)` leading titles, `maxLines = 1, softWrap = false` action buttons, and explicit `bottomContentPadding` parameters (plus `PwaManagerScreen`).
- Made `PhoneDockIslandPlayer` opaque (`surfaceContainerHigh`) with `.faserfBlockUnderlyingTouches()`, weighted its target chip, and bumped secondary controls to `32.dp`.

### 2. Adopt Across `FaserF/Cevlon` Surfaces

- Upgraded `gradle/libs.versions.toml` to `faserfRepoTemplate = "12.7.7"` (after all 4 publish jobs in `FaserF/repo-template` run `53267880642` succeeded) and bumped all 7 `@faserf/*` packages in `web/package.json` to `^12.7.7`.
- Enabled `fullBleed = true` on `plugins_updates_hub_entry` in `UnifiedFaserfSettings.kt`, removed the sibling `open_legacy_store` action so the hub owns the full viewport, wired `onOpenStore -> onOpenAiStudio` inside `UnifiedFaserfSettingsSlots.kt`, and switched `UnifiedPluginAndUpdateHub` to `Modifier.fillMaxSize()`.
- Bumped phone `LocalBottomBarInsetDp` to `104.dp` and propagated it via `bottomContentPadding` in `UnifiedFaserfSettingsSlots.kt`, `UpdatesOverlayContent.kt`, `FaserfUtilityOverlaysSection.kt`, and floating-mini-player overlay screens.
- Applied the responsive row contract (`Modifier.weight(1f)` + `Arrangement.spacedBy(...)` + `maxLines = 1, softWrap = false`, or `whitespace-nowrap shrink-0` + `focus-visible:ring-2` on Web) across Android, Desktop, and Web sheets/panels.
- Decomposed near-500L UI files (`UniversalWidgetCards.kt`, `AllAppsDrawer.kt`, `HeroWallpaperPagerControls.kt`, `PhoneAnchoredShortcutPopup.kt`, `CinemaPlayerPanel.tsx`) to maintain `<= 500` line hygiene.
- Added collision-safe `Lazy*` keys across MediaHub, Cinema, and NexScore, and added `web/src/__tests__/responsive_layout_hygiene.test.tsx` covering keyboard scrub seeking, `aria-valuetext`, `whitespace-nowrap` buttons, and `44px` touch targets.

## Consequences

- **Positive:** Eliminates nested-scroll clipping, truncated tabs, mid-word button crushes, duplicate search bars, and mini-player touch bleed-through via a single template SSoT across Phone, TV, Desktop, and Web.
- **Trade-off:** Consumers referencing `fullBleed` or `bottomContentPadding` must wait for `repo-template` Maven/Desktop-Maven publication before pushing to `main`, since local composite substitution resolves unpublished edits earlier than CI.
- **Verification:** `FaserF/repo-template` `53267880642` (4/4 jobs green); Dell build + unit tests `49e4d2e64918` (`AllLauncherButtonsDynamicAuditTest`, `EcosystemOverlayTest`, `:app-desktop:compileKotlin`, `:app:compileFullFleetDebugKotlin`) PASS; Web `tsc --noEmit`, `vitest` (68/68 + `responsive_layout_hygiene` 3/3), and `vite build` PASS.

# ADR-014: Unified Multi-Surface Media Parity v3

- **Status:** Accepted
- **Date:** 2026-12-30
- **Scope:** `:core:cinema-engine`, `:feature:cinema`, `:feature:video-hub`, `:feature:media-hub-ecosystem`, `:app-desktop`, `web/`, `server/media_hub/` (`:feature:shorts-hub` verified unchanged consumer of VideoHub/InnerTube)

## Context

Cevlon unifies Cinema, Video, Shorts, Music, and Podcasts across Android TV, Android Phone/Tablet/Foldable, Desktop (Windows/Linux), and Web PWA. A code-level gap audit against four reference repositories (enumerated with licenses in `THIRD_PARTY_NOTICES.md`) identified concrete engine, UI/UX, animation, and reliability improvements across every surface.

## Decision

1. **Cinema & Native Video (`:core:cinema-engine`, `:feature:cinema`):**
   - Bump `mpv-native.lock.json` to `formatVersion: 2` (`binaries-be4bf0d39b61`) with Linux/Windows pins and retained subtitle font AAR.
   - Add `MpvDecodeStallMonitor`, `GlCapabilities.textureNorm16` + `GpuVoPolicy` guards, mutual exclusion for passthrough/normalization/channel opts, custom subtitle font import, `CinemaStreamResilience`, and live TV tuner teardown on `onStop()`.
   - Add unified touch gestures, `SeekBurst` scrubber, HDR/contrast scrim, pure-JVM PiP `AspectPair` clamping, and TV drawer polish.

2. **Video Hub & InnerTube (`:feature:video-hub`, `:feature:shorts-hub`, `server/media_hub/`):**
   - Add `VideoPlaybackResilience`, `VideoSubtitleOverlay`, pure-JVM `CropBox` storyboard preview, and expanded InnerTube client fallback ladder + `/api/v1/video/suggest`.

3. **Clean-Room Audio Engine (`:feature:media-hub-ecosystem`, zero AGPL code copied):**
   - Re-implement USB bit-perfect mixer routing, zero-padding 16→24/32-bit PCM widener, look-ahead peak limiter, Hann-power-normalized accumulating FFT spectral verifier (`HI_RES_VERIFIED`, `LOSSLESS_VERIFIED`, `BIT_DEPTH_16_ONLY`, `UPSAMPLED`, `LOSSY_SOURCE`, `NOT_CONFIRMED`), log-band beat visualizer FFT, 180 Hz bass-preserving karaoke/spatial DSP, automix tempo planner, thermal/power budget guard, and lazy resolving data source.

4. **Music, Podcasts & Multi-Surface UX (`:feature:media-hub-ecosystem`, `server/media_hub/`, `:app-desktop`, `web/`):**
   - **Android:** `MediaWindowLayout` (landscape-first breakpoint for wide phones), `SlewRatePlaybackClock`, `MeshGradientBackground` (8s drift-and-settle), `ReplayPosterRenderer` (1080×1920 9:16 PNG), `BestPartDetector`, `BedtimeSchedulePolicy`, `SkipAffinityTracker`, `PodcastCompletionPolicy` (97%), `PortableAudioExporter` (SAF LRC/FLAC/ID3), `MusicQueueOperations` + QueueTools UI, live per-deck `ExoPlayerDiagnosticsCollector` rows (`DualDeckPlayerEngine.activeDiagnostics`) wired to Phone & TV `SignalPathAndBookmarksDialog`, `TvDevicePerfProfile` + first-key idle wake, live-wallpaper palette override hook, crossfade curve math & picker (`CrossfadeCurve`, `DualDeckPlayerEngine`, `AudioLabExtendedControls`), podcast Trim Silence chip (`PodcastPlayerView`), offline storage snapshot/budget/clear-unpinned API & UI (`MusicOfflineStorageStats`, `MusicLibraryToolsSheet`, `MusicAudioTvLabSections`), Cinema D-Pad resume-from-position prompt (`CinemaResumePromptDialog`), remappable shortcuts & chapter trickplay helpers (`CinemaShortcutMap`, `CinemaShortcutAndChapterUi`), Video 6-mode `VideoZoomMode` picker + libmpv audio delay (`-500..+500ms`), Video OLED dim scrim + 5s Up Next countdown (`VideoPlayerOledAndUpNextOverlay`), and non-blocking floating live chat overlay (`VideoFloatingLiveChatOverlay`).
   - **Server:** `podcast_dai_matcher.py` (offset-independent sliding-window SHA-256 + 5-hop validated HTTPS redirect follow) + `POST /api/v1/podcasts/dai/detect` (6 MB range-capped, public HTTPS-only), 97% completion rule, `listening_stats.py` Replay poster + peak hour, and `lyrics_aggregator.py` preferred provider selection.
   - **Desktop:** `PipeWirePassthrough` (`pw-dump` IEC958 codec probe), AltGr hotkey fix, 180 Hz bass-preserving karaoke + 3-tap `aecho` reverb, `DesktopImmersiveMusicOverlay`, `ClickArbiter`, `VideoTransformState` (zoom/rotate/flip), proportional `Canvas` SponsorBlock bar markers, OSD auto-hide, and 16:9 `LazyVerticalGrid` toggle with channel filter chip.
   - **Web:** Lazy dynamic `hls.js` + `dashjs` adaptive engine, spectral check, `WavyProgress` A/B markers + ±1s nudge, `KaraokeLyricsView` manual scroll pause + source selector, `MediaPlayerBar` artwork glow, `MediaRightDrawer` QueueTools, `ListeningStatsModal` 1080×1920 canvas Replay Poster export, `VideoGridCard` watched progress bar, `VideoPlayerPanel` chapter ticks + zoom cycle, `mediaParityHelpers.ts`, `sleepAndWatchParty.ts`, and `audioCrossfade.ts` crossfade curve selector + podcast silence detector.

5. **License & Clean-Room Boundaries:**
   - All changes in Cevlon remain `GPL-3.0-only`.
   - Zero `AGPL-3.0` code is copied from any reference repository; audio DSP, spectral verification, and UX patterns are original clean-room implementations.
   - Excluded by scope decision: ONNX MDX-Net vocal stem runtime, LibriVox free audiobooks, and AAOS car density scaling.

## Consequences

- Pure-JVM value helpers (`AspectPair`, `CropBox`, `ClickArbiter`, `VideoTransformState`, `MusicQueueOperations`, `BestPartDetector`, `BedtimeSchedulePolicy`) keep unit tests fast and Android-stub-free.
- All modified files remain `<= 500` lines; upstream names are restricted exclusively to `THIRD_PARTY_NOTICES.md` (enforced by `scripts/check-branding.py`).
- Verification spans Dell Gradle FIFO builds (`:app` both flavors, `:core:cinema-engine`, `:feature:cinema`, `:feature:video-hub`, `:feature:media-hub-ecosystem`, `:app-desktop`, plus `:feature:shorts-hub` regression tests), Web `tsc`/`vitest`/`vite build`, and Server `pytest`.

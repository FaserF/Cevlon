# ADR-009: Universal Predictive Back & Android 18 Platform Adoption

- **Status:** Accepted
- **Date:** 2026-12-29
- **Deciders:** FaserF / Cevlon Platform

## Context

Cevlon targets Android Phone, Tablet, Foldable, and Android TV/Google TV clients while staying ready for Android 17 minor releases and Android 18 preview behaviors. Previous navigation surfaces inconsistently intercepted the root back gesture (blocking the OS Back-to-Home animation), relied on ad-hoc back transitions, and coupled optional media/audio separation directly to heavy native runtimes.

## Decision

1. **SDK & Preview Target Strategy:**
   - Adopt `compileSdk 37.2` for build compilation against the latest Android 17 minor SDK surface.
   - Configure `lint.targetSdk = 38` on `:app` and `lint.targetSdk = 38` / `testOptions.targetSdk = 38` on library modules to surface Android 18 behavioral checks ahead of production `targetSdk` promotion.
2. **Live Multi-Layer Predictive Back (`PredictiveLayerPeekContainer`):**
   - Delegate in-app predictive back gestures through centralized `PredictiveLayerPeekContainer` (`de.faserf.designsystem.motion`, wrapped by `PredictiveBackScrubContainer` in `app/src/main/java/app/flick/tv/ui/PredictiveBackScrubContainer.kt` and used by surfaces such as `HaHybridAppScreen`).
   - Keep both foreground and underlying layers live during scrub progress so users peek directly at the real destination rather than static snapshots.
3. **Non-Intercepting Root Screens for OS Back-to-Home:**
   - Root launcher/home destinations must not register blocking back handlers when at root stack depth, allowing the platform Back-to-Home predictive transition to run natively.
4. **Modern Android Platform APIs:**
   - Use the system **Photo Picker** for user media selection without broad storage permissions.
   - Use Jetpack **`WindowInfoTracker`** for responsive foldable/posture and large-screen layout adaptation.
   - Use **`CredentialManager`** for unified passkey/password authentication flows with clean fallback handling.
5. **ONNX + 4-Stem DSP Audio Separation Fallback:**
   - Gate `OnnxAudioSeparationBinding` (`fullFleet` flavor, Tensor G5/NPU budget-aware) behind runtime availability checks for `ai.onnxruntime.OrtEnvironment`.
   - When ONNX Runtime or model weights are unavailable, fall back deterministically to the built-in 4-stem / mid-side DSP pipeline (`FourStemDspSeparator` / `KaraokeMode.MID_SIDE_DSP`) so karaoke and audio-separation features remain functional across all ABIs and flavors.

## Consequences

- Early visibility into Android 18 lint/test behavior without prematurely forcing Play/device `targetSdk 38` enforcement on production APKs.
- Consistent, fluid multi-layer predictive back across secondary surfaces while preserving native OS Back-to-Home on roots.
- Reduced permission surface and stronger foldable/auth readiness via Photo Picker, `WindowInfoTracker`, and `CredentialManager`.
- Guaranteed offline/cross-flavor karaoke availability via the 4-stem DSP fallback when ONNX Runtime is absent or excluded.

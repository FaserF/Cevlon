# ADR-005: Nintendo Switch CFW Companion, Standalone TV App & Optional uLaunch

- **Status:** Accepted
- **Date:** 2026-12-29

## Context

Running Cevlon on a CFW Nintendo Switch (Atmosphere / Horizon OS) cannot rely on a modern WebView for the React 19 PWA, and Horizon OS enforces strict process constraints:

- `qlaunch` (`0100000000001000`, `XorTroll/uLaunch`) runs in Applet RAM (~300–500 MB) without full hardware video decoding (`nvdec`) and breaks across major HOS firmware bumps.
- Background Atmosphere sysmodules run with tiny inner heaps (~1.5–2 MB), so TLS, YouTube cipher resolution, and heavy HTTP stacks cannot live inside them.
- Home Assistant previously relied on `ErSeraph/switch-assistant` (`00FF000053484101` / `00FF000053484102`), separate from Cevlon's unified `cevlon/device/{id}/...` MQTT control plane.

## Decision

1. **Centralize all Switch C++17 code in `FaserF/repo-template/switch-ulaunch/`**, keeping `FaserF/cevlon/switch-tv/` as a thin brand theme spec (`brand-theme.json`).
2. **3-part Switch architecture:**
   - **Standalone Full-RAM TV App** (`cevlon-tv.nro` + `.nacp` + `icon.jpg` + optional signed NRO-forwarder `.nsp` built from `switchbrew/nx-hbloader` targeting `sdmc:/switch/cevlon-tv/cevlon-tv.nro` and packed/signed via `rlaphoenix/hacBrewPack` when `SWITCH_PROD_KEYS` is synced from Infisical `Jarvis-Fleet/prod`) with a 4-tab `TV_TONAL_GLASS` UI (**Home**, **Media** for Jellyfin + YouTube via Hub + `libmpv`, **Music**, **Settings** with Zero-Touch QR pairing).
   - **Dual Lean Sysmodules + HUD Overlay** replacing `switch-assistant`: `cevlon-mqtt` (`00FF000043455601`, 1.5 MB heap, self-contained MQTT 3.1.1 wire codec) + `cevlon-audio` (`00FF000043455602`, 2 MB heap, plain-HTTP PCM stream consumer via `/api/v1/switch/audio-stream`) + `cevlon-hud.ovl`. Installing automatically disables legacy `switch-assistant` boot flags.
   - **Optional `XorTroll/uLaunch` Home Menu Toggle** (`0100000000001000`): disabled by default (`exefs.nsp.disabled`), toggled cleanly from Cevlon Settings with synced `TV_TONAL_GLASS` theme tokens.
3. **Thin Cevlon Hub proxy (`/api/v1/switch/*`):** Exposes `/bootstrap` and `/audio-stream` (`ffmpeg` S16LE PCM / MP3 proxy with SSRF validation) so heavy media/YouTube logic stays server-side.
4. **Release-only CI cadence:** Zero Switch CI jobs on regular PRs/pushes. Switch host C++17 tests and `devkitA64` builds run only on **stable releases** in `.github/workflows/release.yml` (mirroring `linux-tvos` iMac builds) and manual `workflow_dispatch` via `.github/workflows/switch-tv.yml`.
5. **Native `ha-cevlon` integration:** `DEVICE_CLASS_NINTENDO_SWITCH` auto-discovers via `cevlon/device/+/discovery` (`DEFAULT_MQTT_TOPIC_PREFIX = "cevlon/device"`).

## Consequences & Proof

- Near-zero bloat in `FaserF/cevlon` and zero PR CI slowdown.
- One unified MQTT contract across Android, Desktop, and Nintendo Switch.
- Verified via `pytest switch-ulaunch/tests/test_switch_ulaunch.py` (incl. host C++17 unit tests), `server/tests/test_switch_routes.py`, and `ha-cevlon/tests/test_nintendo_switch.py`.

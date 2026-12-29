# Cevlon TV for Nintendo Switch (CFW)

This directory contains **only the thin brand theme specification** (`brand-theme.json`). All Switch C++17 source code, Atmosphere sysmodules, HUD overlay, `libmpv` TV app, build scripts, and host tests live centrally in **`FaserF/repo-template/switch-ulaunch/`**.

## What the Release Pack Contains

1. **Standalone TV App (`cevlon-tv.nro` + `.nacp` + optional signed `.nsp`)** — 4-tab `TV_TONAL_GLASS` UI: **Home** (Switch games + homebrew + Continue Watching) · **Media** (Jellyfin + YouTube via Hub -> `libmpv`) · **Music** (in-app + background playback during games) · **Settings** (Zero-Touch QR Pairing, Sysmodule Installer, Optional uLaunch Home Menu Toggle).
2. **Atmosphere Sysmodules & Overlay** (replaces `ErSeraph/switch-assistant` completely):
   - `00FF000043455601` — `cevlon-mqtt` (1.5 MB inner heap, `cevlon/device/{id}/...` MQTT discovery/telemetry/commands)
   - `00FF000043455602` — `cevlon-audio` (2 MB inner heap, background PCM audio streaming from `/api/v1/switch/audio-stream`)
   - `switch/.overlays/cevlon-hud.ovl` — In-game notifications & music/power HUD
3. **Optional `XorTroll/uLaunch` Pack** (`0100000000001000`) — **disabled by default**. Toggle cleanly in Cevlon TV -> Settings -> *Use uLaunch as Home Menu*.

## Quick Setup

1. Extract `Cevlon-Switch-Standalone-v*.zip` (and optionally `Cevlon-Switch-uLaunch-v*.zip`) to the root of your Switch SD card.
2. Launch **Cevlon TV** from Homebrew Menu (or install the optional `.nsp` when built with `SWITCH_PROD_KEYS`).
3. Open **Settings -> Zero-Touch QR Pairing** to link with your Cevlon Hub (`:8198`) and auto-populate MQTT settings.
4. Run **Settings -> Install / Update Sysmodules** (automatically disables legacy `switch-assistant` sysmodules `00FF000053484101` / `00FF000053484102`), then reboot.
5. In Home Assistant, **Cevlon** (`ha-cevlon`) auto-discovers the console via `cevlon/device/+/discovery`.

## Release Cadence

- Zero Switch CI overhead on normal commits/PRs.
- Built & tested automatically only on **stable releases** (mirroring `linux-tvos` iMac builds) via `.github/workflows/release.yml`, or manually via `.github/workflows/switch-tv.yml`.

## License

- Theme specification & uLaunch integration: **GPL-2.0** (matching upstream **XorTroll/uLaunch**).
- Cevlon repository: **GPL-3.0-only**.

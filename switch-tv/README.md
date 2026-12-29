# Cevlon TV for Switch (Theme Specification)

This directory contains **only the theme metadata specification** (`brand-theme.json`) for the external **XorTroll/uLaunch** overlay that styles Nintendo Switch as a **Cevlon Hub** companion.

> [!NOTE]
> No compiled Switch binaries (`.nro` / `.nsp`), `apply_overlay.sh` scripts, or bundled uLaunch assets live in this repository directory. Build artifacts and overlay packages are produced/managed externally alongside [XorTroll/uLaunch](https://github.com/XorTroll/uLaunch).

## Contents

- `brand-theme.json` — Theme identity, version, author, GPL-2.0 license, and dark-glass accent (`#38BDF8`) consumed by external uLaunch overlay tooling.

## External Setup Summary

1. Install [XorTroll/uLaunch](https://github.com/XorTroll/uLaunch) on your Switch.
2. Apply your external Cevlon overlay bundle built from `brand-theme.json`.
3. Configure your external overlay's `sdmc:/config/cevlon/config.json` with your Hub, Home Assistant, and Jellyfin URLs and tokens.

## License

- Theme specification (`brand-theme.json`): **GPL-2.0** (matching upstream **XorTroll/uLaunch**).
- Cevlon repository: **GPL-3.0-only**.

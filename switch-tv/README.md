# Cevlon TV for Switch

## Overview

Cevlon TV is a custom theme and overlay for **XorTroll/uLaunch** that transforms your Nintendo Switch into a **Cevlon Hub** experience. This project integrates **Home Assistant**, **Jellyfin**, and **Cevlon Hub** directly into the uLaunch environment.

### Features

- **Cevlon TV Theme**: Dark glass UI with accent color `#38BDF8`.
- **Home Assistant Integration**: Toggle states, fetch entity statuses.
- **Jellyfin Integration**: View and interact with media items.
- **Standalone Launcher**: Optional standalone `cevlon-tv.nro` for direct use.
- **uManager Toggle**: One-click toggle for uLaunch replacement.

### Setup

1. **Install uLaunch** (from [XorTroll/uLaunch](https://github.com/XorTroll/uLaunch))
2. **Apply Overlay**

   ```bash
   cd /sdmc/config/cevlon
   ./apply_overlay.sh
   ```

3. **Configure `config.json`**
   Edit `sdmc:/config/cevlon/config.json` with your Hub/HA/Jellyfin URLs and tokens.

### Credits & Thanks

- **XorTroll/uLaunch** ([GPL-2.0 License](https://github.com/XorTroll/uLaunch)) for the base launcher.
- **Cevlon Team** for the Hub and UI inspiration.

### Standalone vs. uLaunch Replacement

- **Standalone (`cevlon-tv.nro`)**
  - Runs as an alternative launcher alongside the stock HOME Menu.
  - No uLaunch dependencies.

- **uLaunch Replacement (`Cevlon-Switch-Launcher-uLaunch-v<VER>.zip`)**
  - Replaces the uLaunch environment with the Cevlon theme.
  - Includes `uManager` for one-click toggling between uLaunch and standalone.

### License

This project is licensed under **GPL-3.0-only** and includes the **XorTroll/uLaunch** theme under **GPL-2.0**.

### Troubleshooting

- Ensure `SWITCH_PROD_KEYS` is set for `.nsp` builds.
- Verify `sdmc:/config/cevlon/config.json` contains valid Hub/HA/Jellyfin URLs and tokens.
- If using the standalone `.nro`, ensure it is placed in `sdmc:/switch/` or `sdmc:/atmosphere/contents/`.

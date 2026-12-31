---
title: "Linux TV OS"
description: "Minimal Wayland HDMI TV OS image, Debian packages, and companion remote."
group: "Platforms"
order: 24
---

# Cevlon Linux TV OS Installation Guide

## Overview

This guide provides instructions for installing Cevlon on Linux-based TV devices, including Raspberry Pi, mini-PCs, and other x86_64 platforms. Cevlon is designed to run in **Always-on TV OS mode**, **HDMI-only kiosk mode**, or as a **desktop application**.

## Prerequisites

- A compatible device (x86_64 or ARM64)
- At least 4GB RAM (8GB recommended for smooth operation)
- 16GB+ storage (SSD recommended)
- HDMI monitor or TV
- Network connection

## Installation Methods

### 1. Universal x86_64 PC Image

1. **Download the latest image** from the [Cevlon releases page](https://github.com/FaserF/Cevlon/releases) (look for the `x86_64` `.img.zst` asset if published for your release):

   ```bash
   # Replace <tag> and <asset> with the published release asset name
   wget https://github.com/FaserF/Cevlon/releases/download/<tag>/cevlon-x86_64.img.zst
   ```

2. **Write the image to a USB drive** using BalenaEtcher or `dd`:

   ```bash
   zstdcat cevlon-x86_64.img.zst | sudo dd of=/dev/sdX bs=4M status=progress && sync
   ```

   Replace `/dev/sdX` with your USB device.

3. **Boot from the USB drive** and follow the on-screen instructions.

### 2. Existing Debian/Ubuntu Linux

#### Mode Toggle

- **HDMI-only kiosk**: Run in fullscreen mode with no desktop environment.
- **Always-on TV OS**: Enable TV-specific optimizations.
- **Desktop App**: Run as a traditional desktop application.

#### Installation

1. **Download and install the latest `.deb` package** from the [Cevlon releases page](https://github.com/FaserF/Cevlon/releases) (when published for your release):

   ```bash
   # Replace <tag> and <version> with the published release
   wget https://github.com/FaserF/Cevlon/releases/download/<tag>/cevlon_<version>_amd64.deb
   sudo dpkg -i cevlon_<version>_amd64.deb
   ```

2. **Launch Cevlon**:

   ```bash
   cevlon-launcher
   ```

### 3. Home Assistant Hub & OIDC Integration

Cevlon runs its backend hub (`ghcr.io/faserf/cevlon-hub:latest`, port `:8198`) as a self-hosted Docker container or thin Home Assistant Add-on wrapper (`ha-cevlon`), and connects to Home Assistant Core via REST/WebSocket and optional `hass-oidc-server` SSO:

1. Start the Hub container using `docker/stack/compose.yaml` (or the Home Assistant Add-on repository) and configure `HASS_URL` and `HASS_TOKEN` in your `.env`.
2. Optionally enable SSO with `OIDC_ENABLED=true`, `OIDC_ISSUER_URL=https://ha.example.com/oidc`, and `OIDC_CLIENT_ID` (see [SETUP.md](../SETUP.md#home-assistant-oidc-sso-configuration)).
3. Open `http://<your-hub-ip>:8198` (or Home Assistant Ingress when deployed via the add-on).

### 4. Windows Couch TV Mode

1. **Download the Windows installer** (`cevlon-windows-x64` artifact) from the [Cevlon releases page](https://github.com/FaserF/Cevlon/releases).
2. **Run the installer** and follow the prompts, then enable **Force 10-ft TV Mode** in Settings.

### 5. Nintendo Switch (CFW Companion)

- Download the `.nro` companion package from the [releases page](https://github.com/FaserF/Cevlon/releases).
- Launch via **Title-Override mode** (hold `R` while launching a game for full RAM access; Applet mode is memory-limited). See [ADR-005](adr/ADR-005-nintendo-switch-cfw-companion-and-ulaunch.md) for architecture and optional `uLaunch` toggle details.

## Post-Installation

- **Companion Remote**: Connect to `http://<your-device-ip>:8765` on your local network.
- **TV OS Settings**: Adjust display settings for optimal 10-ft viewing.

## Troubleshooting

- **No display output?** Ensure HDMI is connected and the device is set to the correct input.
- **Performance issues?** Disable unnecessary plugins in the Cevlon settings.
- **Network connectivity?** Verify your firewall allows traffic on ports `80`, `443`, and `8765`.

## Support

For issues or questions, visit the [Cevlon GitHub repository](https://github.com/FaserF/cevlon) or open a [GitHub Discussion](https://github.com/FaserF/cevlon/discussions).

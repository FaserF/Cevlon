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

1. **Download the image**:

   ```bash
   wget https://github.com/FaserF/cevlon/releases/download/v0.8.9/cevlon-x86_64.img.zst
   ```

2. **Write the image to a USB drive** using BalenaEtcher or `dd`:

   ```bash
   sudo dd if=cevlon-x86_64.img.zst of=/dev/sdX bs=4M status=progress && sync
   ```

   Replace `/dev/sdX` with your USB device.

3. **Boot from the USB drive** and follow the on-screen instructions.

### 2. Existing Debian/Ubuntu Linux

#### Mode Toggle

- **HDMI-only kiosk**: Run in fullscreen mode with no desktop environment.
- **Always-on TV OS**: Enable TV-specific optimizations.
- **Desktop App**: Run as a traditional desktop application.

#### Installation

1. **Download and install the `.deb` package**:

   ```bash
   wget https://github.com/FaserF/cevlon/releases/download/v0.8.9/cevlon_0.8.9_amd64.deb
   sudo dpkg -i cevlon_0.8.9_amd64.deb
   ```

2. **Launch Cevlon**:

   ```bash
   cevlon-launcher
   ```

### 3. Home Assistant OS (cevlon Add-on)

1. **Install via HACS**:
   - Navigate to **HACS** > **Integrations** > **Add-on Store**.
   - Search for `cevlon` and install.

2. **Manual installation**:
   - Add the following to your `configuration.yaml`:

     ```yaml
     cevlon:
       enabled: true
     ```

   - Restart Home Assistant.

### 4. Windows Couch TV Mode

1. **Download the Windows installer**:

   ```bash
   wget https://github.com/FaserF/cevlon/releases/download/v0.8.9/cevlon-windows-x64.exe
   ```

2. **Run the installer** and follow the prompts.

### 5. Nintendo Switch (Major/On-Demand)

- Download the `.nro` or `.nsp` file from the [releases page](https://github.com/FaserF/cevlon/releases).
- Transfer the file to your Switch using **On-Demand** or **Major** mode.

## Post-Installation

- **Companion Remote**: Connect to `http://<your-device-ip>:8765` on your local network.
- **TV OS Settings**: Adjust display settings for optimal 10-ft viewing.

## Troubleshooting

- **No display output?** Ensure HDMI is connected and the device is set to the correct input.
- **Performance issues?** Disable unnecessary plugins in the Cevlon settings.
- **Network connectivity?** Verify your firewall allows traffic on ports `80`, `443`, and `8765`.

## Support

For issues or questions, visit the [Cevlon GitHub repository](https://github.com/FaserF/cevlon) or open a [GitHub Discussion](https://github.com/FaserF/cevlon/discussions).

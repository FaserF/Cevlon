# Screenshots Guide

Contributors updating README or website screenshots should use an isolated test device or virtual Android emulator without personal accounts, private hosts, or live notifications.

## Screenshot Sets

### 1. Android Phone (`docs/assets/screenshots/phone-*.webp`)

| File | Screen |
| :--- | :--- |
| `phone-home.png` | Main phone home screen |
| `phone-settings.png` | Unified Settings |
| `phone-store-plugins.png` | Store Hub & Plugins |
| `phone-hermes-apps.png` | Apps grid |
| `phone-integrations.png` | Integrations Hub |
| `phone-tv-remote.png` | TV Remote |
| `phone-media.png` | Unified Media Hub |
| `phone-music.png` | Music Hub |

### 2. Android TV (`docs/assets/screenshots/tv-*.webp`, `docs/screenshots/*.webp`)

TV captures rendered with fictional profiles and sample Home Assistant / app data (upstream base `alphasixtyfive/flick-tv`, commit `c0c99c1`).

### 3. Web Hub (`docs/assets/screenshots/web-*-dark.webp`)

Dark-mode captures rendered from demo fixture data (`web-overview-dark`, `web-media-dark`, `web-smarthome-dark`, `web-hermes-dark`, `web-settings-dark`).

## Updating Screenshots

1. Use an isolated test device or emulator with sample data only.
2. Wait for images and animations to settle before capturing.
3. Inspect each image visually before committing to confirm crisp layout and no sensitive data.
4. Run `python3 scripts/check-privacy.py` and keep filenames consistent across `README.md`, `.website.yml`, and `docs/`.

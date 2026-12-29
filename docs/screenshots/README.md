# Screenshots Guide

Contributors updating README or website screenshots should use an isolated test device or virtual Android emulator without personal accounts, private hosts, or live notifications.

## Screenshot Sets

### 1. Android Phone (`docs/assets/screenshots/phone-*.webp`)

| File | Screen |
| :--- | :--- |
| `phone-home.webp` | Main phone home screen |
| `phone-settings.webp` | Unified Settings |
| `phone-store-plugins.webp` | Store Hub & Plugins |
| `phone-hermes-apps.webp` | Apps grid |
| `phone-integrations.webp` | Integrations Hub |
| `phone-tv-remote.webp` | TV Remote |
| `phone-media.webp` | Unified Media Hub |
| `phone-music.webp` | Music Hub |

### 2. Android TV (`docs/assets/screenshots/tv-*.webp`, `docs/screenshots/*.webp`)

TV captures rendered with fictional profiles and sample Home Assistant / app data (upstream base `alphasixtyfive/flick-tv`, commit `c0c99c1`).

### 3. Web Hub (`docs/assets/screenshots/web-*-dark.webp`)

Dark-mode captures rendered from demo fixture data (`web-overview-dark`, `web-media-dark`, `web-smarthome-dark`, `web-hermes-dark`, `web-settings-dark`).

## Updating Screenshots

1. Use an isolated test device or emulator with sample data only.
2. Wait for images and animations to settle before capturing.
3. Inspect each image visually before committing to confirm crisp layout and no sensitive data.
4. Run `python3 ../repo-template/scripts/check_private_data.py` and keep filenames consistent across `README.md`, `.website.yml`, and `docs/`.

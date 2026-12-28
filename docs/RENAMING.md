---
title: "Renaming & Identity Guide"
description: "Single source of truth via app-identity.json."
group: "Operations & Reference"
order: 74
---

# Renaming & Project Logo SSOT (`app-identity.json`)

Project branding, version, GitHub repository link, GitHub Pages URL (auto-derived or manually overridden), GHCR image path, and all platform logos are centralized in [`app-identity.json`](../app-identity.json) and synchronized by `FaserF/repo-template`.

## 1. Edit the Single Source of Truth

Update [`app-identity.json`](../app-identity.json) at the repository root:

- `displayName`, `shortName`, `subtitle`, `description` — UI titles, HTML `<title>`, PWA manifest, Android `app_name`, Desktop window/tray labels, `.website.yml` `site.title`
- `slug`, `serviceId`, `exeName`, `artifactPrefix`, `uriScheme` — Service IDs, Windows `.exe`/`.ico`/installer names, custom URI scheme
- `repoSlug` (e.g. `FaserF/cevlon`) & `branch` — Auto-derives `repoUrl`, `releasesUrl`, `changelogUrl`, and default `pagesUrl` (`https://<owner>.github.io/<repo>/`)
- `pagesUrl` / `customDomain` — Optional manual overrides for GitHub Pages URL (`customDomain` forces base path `/`)
- `imageRepo` — GHCR container path (e.g. `ghcr.io/faserf/cevlon-hub`)
- `packageId` — Android `applicationId` (kept as `de.fabiseitz.launcher` for seamless OTA upgrades)
- `version` & `versionCode` — Canonical SemVer & Android `versionCode` (auto-bumped by `reusable-release.yml`)
- `logo.source` — Single transparent master PNG (`assets/logo.png`, 1024×1024 RGBA)
- `logo.targets` — Generated minimal icon sets for Web/PWA/Favicon, Desktop/Tray, Android Adaptive/TV Banner, and Docs/GitHub Pages
- `sync` — Metadata files and `# @identity:<field>` workflow markers kept in sync automatically

## 2. Synchronize & Verify Locally

Run the centralized `FaserF/repo-template` script:

```bash
python3 path/to/repo-template/scripts/sync_project_identity.py --root .
python3 path/to/repo-template/scripts/sync_project_identity.py --root . --check
```

- **Releases (`reusable-release.yml`)**: Automatically bumps `app-identity.json`, runs `sync_project_identity.py`, and stages updated files.
- **GitHub Pages (`reusable-website.yml`)**: Automatically resolves `pagesUrl`/`customDomain` from `app-identity.json` and replaces placeholder PWA/favicon icons with the real transparent logo assets.

## 3. Optional Runtime Overrides (No Rebuild Required)

Set environment variables on Docker Compose / Kubernetes / HA Add-on:

- `APP_DISPLAY_NAME`, `APP_SHORT_NAME`, `APP_SUBTITLE`, `APP_DESCRIPTION`
- `APP_SLUG`, `APP_SERVICE_ID`, `APP_IMAGE_REPO`, `APP_REPO_SLUG`, `APP_REPO_URL`, `APP_PAGES_URL`
- `APP_PACKAGE_ID`, `APP_MDNS_SERVICE`

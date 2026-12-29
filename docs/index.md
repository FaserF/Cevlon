---
title: Cevlon Documentation
description: Modular smart home, media, and cross-device control hub for Android TV, Android Phones, Windows Desktop, and Web PWA.
group: Start Here
order: 1
---

<div class="wt-doc-hero">
  <p><strong>Cevlon</strong> (<code>GPL-3.0-only</code>) unites {{plugins.summary}}, <strong>{{virtual_apps.total}} Virtual Apps</strong>, native <code>libmpv</code> Cinema, multi-provider Music, encrypted Cast, and Home Assistant control across Android TV, Smartphones, Windows Desktop, and Web PWA.</p>
  <div class="wt-doc-hero__actions">
    <a class="wt-doc-btn wt-doc-btn--primary" href="https://faserf.github.io/Cevlon/demo/">Try Live Demo</a>
    <a class="wt-doc-btn" href="https://faserf.github.io/Cevlon/store/">Browse {{plugins.total}} Plugins</a>
    <a class="wt-doc-btn" href="https://github.com/FaserF/Cevlon/blob/main/SETUP.md">Setup Guide</a>
  </div>
</div>

## Real UI Across Devices

<div class="wt-doc-shots">
  <figure>
    <img src="assets/screenshots/tv-home.webp" alt="Cevlon Android TV home screen with apps dock and wallpaper" loading="lazy" />
    <figcaption>Android TV — 10-ft D-Pad dock, wallpaper &amp; profiles</figcaption>
  </figure>
  <figure>
    <img src="assets/screenshots/web-overview-dark.webp" alt="Cevlon React 19 Web Hub overview" loading="lazy" />
    <figcaption>Web Hub — React 19 PWA &amp; Home Assistant Ingress</figcaption>
  </figure>
</div>

<div class="wt-doc-shots wt-doc-shots--phone">
  <figure>
    <img src="assets/screenshots/phone-home.webp" alt="Cevlon Android phone home launcher" loading="lazy" />
    <figcaption>Phone Home (M3)</figcaption>
  </figure>
  <figure>
    <img src="assets/screenshots/phone-store-plugins.webp" alt="Cevlon plugin store on Android phone" loading="lazy" />
    <figcaption>Store &amp; Plugins</figcaption>
  </figure>
  <figure>
    <img src="assets/screenshots/phone-tv-remote.webp" alt="Cevlon TV remote on Android phone" loading="lazy" />
    <figcaption>TV Remote</figcaption>
  </figure>
</div>

## Start Here

<div class="wt-doc-grid">
  <a class="wt-doc-card" href="https://github.com/FaserF/Cevlon/blob/main/SETUP.md">
    <span class="wt-doc-card__badge">Quickstart</span>
    <span class="wt-doc-card__title">Setup Guide</span>
    <span class="wt-doc-card__desc">Standalone vs. Docker Hub, hardware recommendations, HA OIDC SSO, and ADB bootstrap.</span>
  </a>
  <a class="wt-doc-card" href="https://faserf.github.io/Cevlon/docs/features-and-virtual-apps/">
    <span class="wt-doc-card__badge">{{virtual_apps.total}} Apps</span>
    <span class="wt-doc-card__title">Features &amp; Virtual Apps</span>
    <span class="wt-doc-card__desc">Complete catalog of Core &amp; Hermes domain apps, TV dock, overlays, and deep links.</span>
  </a>
  <a class="wt-doc-card" href="https://github.com/FaserF/Cevlon/blob/main/ARCHITECTURE.md">
    <span class="wt-doc-card__badge">Architecture</span>
    <span class="wt-doc-card__title">Module &amp; System Map</span>
    <span class="wt-doc-card__desc">Shared Android/Desktop/Server architecture, Mermaid topology, and security boundaries.</span>
  </a>
  <a class="wt-doc-card" href="https://faserf.github.io/Cevlon/docs/reference/plugins-catalog/">
    <span class="wt-doc-card__badge">Live · {{plugins.total}}</span>
    <span class="wt-doc-card__title">Plugins Catalog</span>
    <span class="wt-doc-card__desc">Auto-generated index of all {{plugins.total}} plugins ({{plugins.core_os}} core OS, {{plugins.default_on}} default-on, {{plugins.opt_in}} opt-in).</span>
  </a>
</div>

## Explore by Area

- **Platforms:** [Native Android Capabilities](native-android-capabilities.md) · [Windows Desktop](windows-desktop.md) · [Linux TV OS](linux-tv-os.md) · [Web PWA & Server Hub](web-and-server-hub.md)
- **Media & Cast:** [Cinema, Music, Video & Encrypted Cast](cinema-music-video-cast.md) · [Streaming & FFmpeg Offload](STREAMING_OFFLOAD.md) · [Screensaver & Dynamic Wallpapers](screensaver-and-dynamic-wallpaper.md)
- **Smart Home:** [Home Assistant Examples](home-assistant-examples.md) · [Home Assistant Protocol](home-assistant-protocol.md) · [Android Automation Tasks](ANDROID_AUTOMATION_APP_TASKS.md) · [Kids Profiles](kids-profiles.md)
- **Plugins & Integrations:** [Plugins Standard & Store Hub](plugins.md) · [Integrations & Interfaces](integrations-and-interfaces.md) · [Virtual Sub-Apps & PWA Host](virtual-subapps-pwa.md) · [Plugin Architecture](plugin-architecture.md) · [Plugin Developer Guide](plugin-developer-guide.md) · [Plugin SPI Reference](plugin-spi-reference.md) · [MCPHub Domain Gateway](MCPHUB_DOMAIN_GATEWAY.md)
- **Operations & Reference:** [ADB Settings Reference](adb-settings.md) · [Backup & Restore](backup.md) · [Themes](themes.md) · [Renaming Guide](RENAMING.md) · [Live Plugins Catalog](reference/plugins-catalog.md)

## Dynamic Documentation Guarantee

Plugin counts, Virtual App counts, plugin availability splits, individual plugin docs (`plugins/*/DOCS.md`), config schemas, secret specs, and the [Built-In Plugins Catalog](reference/plugins-catalog.md) are generated directly from repository manifests during every website build — zero manual count updates required.

## License & Credits

Licensed under **GPL-3.0-only** ([LICENSE](https://github.com/FaserF/Cevlon/blob/main/LICENSE), [THIRD_PARTY_NOTICES.md](https://github.com/FaserF/Cevlon/blob/main/THIRD_PARTY_NOTICES.md)). Built on upstream [alphasixtyfive/flick-tv](https://github.com/alphasixtyfive/flick-tv) and maintained by [@FaserF](https://github.com/FaserF).

# ADR-003: Unified Plugins, Updates Hub, and Flexible 5-Group Settings

- **Status:** Accepted
- **Date:** 2026-12-29
- **Deciders:** FaserF / Cevlon Platform

## Context

Previously, plugin management, extensions, and update engines were fragmented across multiple API prefixes (`/api/v1/launcher/plugins/*`, `/api/v1/system-plugins/*`, `/api/v1/extensions/*`), standalone routes (`/plugins`, `/updates`), and a hardcoded 7-item feature list inside Settings.

## Decision

1. **Template Centralization (`repo-template`):**
   - Canonical Settings groups, plugin settings mount policy, and shared contracts live in `@faserf/ui-core` (`settings-pillars.ts`, `plugin-settings.ts`, `tv-inline-preview.ts`).
2. **Unified 5-Group Settings Layout:**
   - Top-level Settings pillars are `general`, `appearance`, `connections`, `plugins_updates` (with live pending update badge), and `advanced` (plus optional `os_settings` on native platforms).
   - Legacy standalone routes (`/plugins`, `/updates`) redirect directly to `settings` with `pillar = "plugins_updates"` and tab `"installed"` / `"updates"`.
3. **Embedded 3-Tab Plugins & Updates Hub:**
   - Settings hosts `PluginsAndUpdatesHub` containing `updates`, `installed`, and `marketplace` tabs, reusing `UpdatesHubPanel` and `PluginsSyncView`.
4. **3-Tier `PluginSettingsFacet` & Trust Policy:**
   - Plugins declare typed settings entries (`toggle`, `single_choice`, `slider`, `text_input`, `secret_input`, `list_input`, `action`, `status_pill`) rendered dynamically by `PluginSettingsRenderer`.
   - `enforcePluginMountPolicy` protects `os_settings` from community plugins, clamps community ordering to `>= 100`, namespaces entry IDs as `plugin:<slug>:<id>`, and displays a subtle `"Plugin"` badge for community entries.
5. **Hard API Cutover:**
   - All client calls target unified `/api/v1/plugins/*` and `/api/v1/updates/*`. Legacy `/api/v1/launcher/plugins/*`, `/api/v1/system-plugins/*`, and `/api/v1/extensions/*` paths are removed from client code.

## Consequences

- Single cohesive mental model for users across Web, Desktop, and Android surfaces.
- Community plugins extend Settings safely without risking OS-level controls or colliding IDs.
- Zero duplicate legacy endpoints to maintain on the frontend.

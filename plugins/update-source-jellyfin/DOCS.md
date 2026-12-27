# Jellyfin Updates

Native `update_source` plugin for the modular FaserF Update Engine v2.

## Description

Monitors Jellyfin plugin updates (and optional Jellyfin Server release checks) across all configured Jellyfin servers. Installed plugin updates are marked `RESTART_REQUIRED` unless auto-restart is enabled, and non-HA items are exported loop-safely to Home Assistant `update.*` entities.

# DBF Transit

## Overview

Self-hosted DBF live departure boards, GPS nearby station discovery (`POST /_geolocation`), platform-change & cancellation alerts, and unified **Transit** Virtual App provider.

When paired with the **Bahn-Vorhersage** plugin, both consolidate automatically inside the single **Transit** Virtual App — no manual provider selection required.

## Prerequisites & Setup

1. Deploy or point to your own self-hosted DBF instance (no silent fallback to public servers is used).
2. Enter its URL in `api_base_url` (for example your own server URL or manually enter `https://dbf.finalrewind.org`).
3. Optionally set `data_source` (`auto` uses IRIS with automatic ambiguous-station code resolution; or specify e.g. `efa=MVV`, `hafas=BVG` for regional buses/trams/S-Bahn).
4. Add comma-separated favorite station names in `favorite_stations` (optional `:walkMin` suffix, e.g. `Zorneding:6, München Hbf:10`).

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Enable DBF Transit plugin. |
| `api_base_url` | `url` | `""` | Self-hosted DBF server base URL (required). |
| `data_source` | `str` | `"auto"` | DBF backend (`auto`, `efa=MVV`, `hafas=BVG`, etc.). |
| `favorite_stations` | `str` | `""` | Comma-separated favorite stations with optional `:walkMin`. |
| `walk_time_minutes` | `int(1,45)` | `5` | Default walking time in minutes. |
| `auto_location_enabled` | `bool` | `true` | Automatically detect nearest station via device GPS. |

## Credits & Acknowledgments

- **DBF / DB-Infoscreen** by **Daniel Friesel (derf)** — [finalrewind.org/projects/db-fakedisplay](https://finalrewind.org/projects/db-fakedisplay/) · [dbf.finalrewind.org](https://dbf.finalrewind.org)
- **ha-db_infoscreen** patterns — [faserf.github.io/ha-db_infoscreen](https://faserf.github.io/ha-db_infoscreen/)
- Deep-link routing opens **Google Maps** directly in transit/walking mode with matching departure timestamps.

## Diagnostics & Troubleshooting

- Inspect plugin health via **Store → Installed Plugins → DBF Transit**.
- If no server URL is configured, the Transit Virtual App and widgets show a direct setup shortcut instead of querying any public endpoint.

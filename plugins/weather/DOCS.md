# Weather & Air Quality

## Overview

Open-Meteo forecast, European AQI, hourly timeline, and frost/heat/storm warning plugin backed by weather-core.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `weather` |
| **Schema Version** | `2.1` |
| **Kind** | `system_feature` |
| **Integration Type** | `core_system` |
| **IoT Class** | `cloud_polling` |
| **Quality Scale** | `internal` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:weather` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub |
| **Facets** | `connector_interface` |

## Prerequisites & Setup

1. Backed by pure-JVM `de.faserf:weather-core` (no API key required for Open-Meteo).
2. Set location coordinates or city under **Settings → Weather & Clock** or via `weather.set_location`.
3. Cached readings stay valid for 10 minutes with exponential backoff on transient failures.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Enable Open-Meteo forecast, AQI, and weather warnings. |
| `fahrenheit` | `bool` | `false` | Display temperatures in Fahrenheit instead of Celsius. |
| `refresh_interval_minutes` | `int(5,60)` | `10` | Minutes between automatic weather refreshes. |

## Secrets

This plugin does not require stored secrets.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `weather.cevlon_home` | Current WMO condition label, temperature, humidity, wind, and hourly slots |
| `sensor.cevlon_weather_temperature` | Rounded ambient temperature in configured unit |
| `sensor.cevlon_weather_aqi` | European Air Quality Index reading when available |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `weather.refresh` | Refresh forecast and AQI reading for the configured location |
| `weather.set_location` | Update active location label or coordinates (fields: location: str) |

## Events

- `cevlon.weather_updated`
- `cevlon.weather_warning_active`

## Hub REST API (System Plugin Control)

- `GET /api/v1/system-plugins/weather/state` — Retrieve live entity state snapshot.
- `POST /api/v1/system-plugins/weather/actions/{action}` — Invoke any action listed above.

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Weather & Air Quality**.
- If an expected entity or action is unavailable, confirm the plugin is enabled and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop, Web PWA / Hub.
- Managed via **Store → Installed Plugins** (`weather`), Hub API, and Fleet Sync.

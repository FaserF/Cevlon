# Instant Answers & Converters

Calculator, Unit/FX Converter, Open-Meteo Weather, Frankfurter live FX, Free Dictionary, World Clock, and Direct URL open.

## Setup

Enabled by default as a built-in `core_system` companion plugin for `universal-search`.
No manual installation is required; adjust toggles under Settings -> Universal Search.

## Entities & State

Contributes active provider status to `sensor.cevlon_search_providers`.

## Actions & Services

- `search.query`: Queries this provider extension using the active `SearchPluginRegistry`.

## Diagnostics & Troubleshooting

- Verify the plugin slug is not listed in `disabled_providers`.
- Check `sensor.cevlon_search_providers` in Diagnostics if results do not appear.

## Configuration

Configure options via `config.yaml` or the Universal Search settings panel.

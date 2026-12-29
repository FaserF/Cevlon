# Bahn-Vorhersage

## Overview

A→B rail journey planner featuring machine-learning **transfer reliability scores** (`transferScore`), delay probability distributions (`departureDelayPrediction` / `arrivalDelayPrediction`), and cached station autocomplete.

When paired with **DBF Transit**, both consolidate seamlessly inside the unified **Transit** Virtual App — Bahn-Vorhersage supplies routing and ML reliability scores while DBF enriches leg 1 with live platform changes, real-time delays, and cancellations.

## Prerequisites & Setup

1. To avoid overloading community servers, this plugin defaults to an empty URL (`api_base_url = ""`) with **no silent fallback**.
2. Enter your own self-hosted Bahn-Vorhersage instance URL — or manually enter `https://bahnvorhersage.de` if you accept their fair-use guidelines.
3. Configure optional routing defaults (`only_regional`, `bike_carriage`, `min_transfer_minutes`).

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Enable Bahn-Vorhersage plugin. |
| `api_base_url` | `url` | `""` | Base URL of your Bahn-Vorhersage API server (required). |
| `only_regional` | `bool` | `false` | Default to regional trains only (`RE`, `RB`, `S`, bus). |
| `bike_carriage` | `bool` | `false` | Require bicycle carriage support by default. |
| `min_transfer_minutes` | `int(0,60)` | `0` | Minimum transfer buffer in minutes (`0` = server default). |

## Credits & Acknowledgments

- **Bahn-Vorhersage** — [bahnvorhersage.de](https://bahnvorhersage.de) · [gitlab.com/bahnvorhersage](https://gitlab.com/bahnvorhersage)
- Thank you to the Bahn-Vorhersage open-source team for delay prediction models, open datasets, and the routing/ML architecture.
- Journey deep-links open **Google Maps** directly in transit mode with the exact departure or arrival time window.

## Diagnostics & Troubleshooting

- Inspect plugin health via **Store → Installed Plugins → Bahn-Vorhersage**.
- If the configured server returns a DB rate-limit error, the Transit Virtual App surfaces the message clearly and continues serving live DBF station boards when configured.

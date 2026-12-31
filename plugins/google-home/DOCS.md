# Google Home & Gemini

## Overview

Google Home structures, devices, Matter commissioning, companion relay for TV/Desktop, and Gemini for Home natural-language control, automations, and Home Brief.

## Metadata

| Field | Value |
| :--- | :--- |
| **Slug** | `google-home` |
| **Schema Version** | `2.1` |
| **Kind** | `hybrid` |
| **Integration Type** | `hub` |
| **IoT Class** | `local_push` |
| **Quality Scale** | `platinum` |
| **Availability** | `default_on` |
| **Removable** | Yes |
| **Engine** | `native:google-home` |
| **Platforms** | Android TV, Android Phone & Tablet, Windows Desktop |
| **Facets** | `virtual_app`, `home_shelves`, `connector_interface`, `search_provider` |

## Prerequisites & Setup

1. On Android phones with Google Play Services, create an Android OAuth 2.0 Client ID in Google Cloud Console and enter it in `google_oauth_client_id`.
2. Android TV and Windows Desktop consume rooms and devices via relay from a paired phone or via Home Assistant fallback (`enable_ha_fallback`).
3. Optionally provide `gemini_llm_api_key` to escalate complex natural-language queries.

## Architecture: Phone SDK vs TV/Desktop Relay

Google's **Home APIs SDK** (`play-services-home`) runs on Android phones and tablets with Google Play Services and requires an OAuth 2.0 client registered in Google Cloud Console. Android TV and Windows Desktop consume live rooms, devices, automations, and camera events over the launcher's `PluginRelayRouter` (`googlehome` namespace) from a paired Phone, and dispatch remote commands back to it.

## OAuth 2.0 Setup

1. Create an Android OAuth 2.0 Client ID in Google Cloud Console matching your app's package name and SHA-1 signing fingerprint.
2. Enable the **HomeGraph / Home APIs** for your project and configure the OAuth consent screen.
3. Enter the Client ID in the `google_oauth_client_id` secret field inside the Plugin Store.
4. To compile with live `HomeClient` bindings, pass `-Pcevlon.enableGoogleHomeSdk=true` during the Gradle build.

## Gemini for Home Features

- **Ask Home:** Query live state in DE or EN (e.g., *"Welche Lichter sind an?"* / *"Which lights are on?"*).
- **Multi-Device Commands & Exceptions:** *"Alle Lichter außer Küche aus"* / *"Turn off all lights except kitchen"*, *"Wohnzimmer auf 30%"*.
- **Help Me Create Automations:** *"Abends um 22 Uhr Wohnzimmer aus und Haustür verriegeln"* creates a validated automation draft.
- **Home Brief & Event Search:** Summarizes active lights, unlocked locks, and camera events (*"Wurden heute Pakete geliefert?"*).
- **Optional LLM Escalation:** Provide `gemini_llm_api_key` to escalate ambiguous queries to an OpenAI-compatible endpoint; local deterministic parsing remains the fallback.

## Configuration Options

| Key | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `enabled` | `bool` | `true` | Show Google Home rooms, devices, automations, and Gemini for Home controls. |
| `enable_native_sdk` | `bool` | `true` | Use Google Play Services Home APIs and shortcuts on Android phones and tablets. |
| `enable_companion_relay` | `bool` | `true` | Sync structures, devices, and camera events between Phone, Android TV, and Desktop. |
| `enable_ha_fallback` | `bool` | `true` | Fall back to Home Assistant entities when the Phone relay is unreachable. |
| `enable_gemini_voice` | `bool` | `true` | Enable microphone Ask Home input and Gemini VOICE, LIVE, and CAMERA_LENS handoff. |
| `enable_gemini_automations` | `bool` | `true` | Build validated automation drafts from natural-language prompts in EN and DE. |
| `enable_camera_brief` | `bool` | `true` | Display summarized camera events and natural-language event search. |
| `enable_matter_commissioning` | `bool` | `true` | Expose the Add Device button using Google Play Services Matter commissioning. |
| `source_mode` | `list` | `merged` | Smart home source filter: `merged`, `google_home`, or `home_assistant`. |

## Secrets

| Key | Description |
| :--- | :--- |
| `google_oauth_client_id` | Android OAuth 2.0 client ID for Google Home APIs authorization. |
| `gemini_llm_api_key` | Optional API key for OpenAI-compatible Gemini query escalation. |

Secrets are stored encrypted via Android Keystore, Windows DPAPI, or Hub environment variables.

## Entities & State

| Entity | State & Attributes |
| :--- | :--- |
| `binary_sensor.google_home_ready` | Live availability state of Google Home & Gemini |

## Actions & Services

| Action | Description |
| :--- | :--- |
| `google_home.open` | Open Google Home & Gemini surface |
| `google_home.refresh` | Refresh cached state for Google Home & Gemini |

## Events

- `cevlon.google_home_updated`

## Diagnostics & Troubleshooting

- Inspect plugin health via `GET /api/v1/system-plugins/diagnostics/state` or **Store → Installed Plugins → Google Home & Gemini**.
- If an expected entity or action is unavailable, confirm the plugin is enabled, check required vault secrets, and verify connectivity from the active surface.
- For Hub-backed plugins, check `GET /api/health` and ensure upstream errors are not masked by stale browser caches.

## Usage

- Available on: Android TV, Android Phone & Tablet, Windows Desktop.
- Managed via **Store → Installed Plugins** (`google-home`), Hub API, and Fleet Sync.

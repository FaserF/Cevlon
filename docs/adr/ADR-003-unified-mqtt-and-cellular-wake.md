# ADR-002: Unified MQTT Control Plane & Zero-Socket Cellular Push-Wake

- **Status:** Accepted
- **Date:** 2026-12-29

## Context

Android clients previously maintained up to 5–6 concurrent persistent sockets (`PhoneLinkService` WS, `FlickBridgeClient` WS, `HaEventStream` WS, `HaRemoteSettingsWsClient` WS, `ServerHandoffClient` WS, plus `HaMqttBridgeService` MQTT) with 20s–30s keepalive pings across two always-on Foreground Services. On smartphones this prevented radio RRC-Idle / deep Doze states and drained battery rapidly.

Both Android (`HaMqttBridgeService`) and the Cevlon Hub (`MediaHubMqttCompanion`) already connect to the Home Assistant OS Mosquitto broker.

## Decision

1. **Single MQTT Control Plane (`cevlon/` hard switch):** Consolidate background telemetry, presence (LWT), Phone Link RPC/events, Handoff/Clipboard, and per-device Hermes alerts/commands onto one HA OS Mosquitto connection under the `cevlon/` topic prefix (clean break; no legacy `faserf/` fallback listener).
2. **AES-256-GCM Payload Encryption:** Encrypt sensitive MQTT topics (`link/{rpc_req,rpc_res,event}`, `handoff/{in,out,ack}`, `clipboard`, `hermes/{alert,cmd,wake}`) using RFC 5869 `HKDF-SHA256` (`salt="cevlon-mqtt-aead-v1"`, `info=topic`) + `AES-256-GCM` with `AAD=topic` and a `±300s` replay guard. Shared codec lives in `de.faserf.common.MqttPayloadCrypto` and `server/common/mqtt_crypto.py`.
3. **Zero-Socket Cellular Wake (Phones):** In `MqttClientManager`, when discharging on cellular and UnifiedPush/ntfy is registered, disconnect MQTT cleanly (0 persistent sockets). Incoming ntfy/UnifiedPush wakes handle pure alerts locally and trigger a bounded 60s MQTT wake burst (`requestWakeBurst`) only for interactive RPC/handoff/sync. When UnifiedPush is not registered, fall back to `300s` cellular MQTT keepalive.
4. **Shared Server MQTT Bus:** Introduce `server/common/mqtt_bus.py` (`CevlonMqttBus`, auto-discovering HA Supervisor `/services/mqtt` or `MQTT_HOST`) used by both `media_hub` and `hermes_hub`. When an RPC target is offline/sleeping on MQTT, `hermes_hub/mobile_link.py` triggers `wake_mobile_device()` (ntfy).
5. **Foreground-Only HA WebSockets & On-Demand PhoneLinkService:** Gate `HaEventStream`, `HaRemoteSettingsWsClient`, `FlickBridgeClient`, and fallback `ServerHandoffClient` WS with `ForegroundSocketGate` (15s grace disconnect after last Activity stops). Run `PhoneLinkService` strictly on-demand (active `MediaProjection` or standalone non-MQTT mode).

## Consequences & Proof

- Steady-state Android Phone drops from 2 Foreground Services + 5–6 sockets to 1 Foreground Service + 1 MQTT socket on Wi-Fi, and **0 persistent sockets** on cellular with UnifiedPush.
- Standalone Docker hubs without MQTT continue working via WebSocket/REST fallback.
- Verified via `MqttPayloadCryptoTest`, `MqttClientManagerSleepTest`, `ForegroundSocketGateTest`, and `server/tests/test_mqtt_bus_and_crypto.py` + `mobile_link` / `handoff` / `notify` / `wave4` pytest suites.

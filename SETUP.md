# Setup Guide — Cevlon

**Cevlon** (`de.fabiseitz.launcher`, `GPL-3.0-only`) runs across **Android TV / Google TV (Android 8.0+)**, **Android Phones & Tablets**, **Windows 10/11 Desktop**, and **Docker / Home Assistant Add-on (`ha-cevlon`)** (`:8198`).

---

## Recommended Setup

For the full connected experience, pair **Cevlon** with the **10 core direct-interface pillars** below. All endpoints use sanitized `*.example.com` placeholders — replace them with your own LAN, reverse-proxy, or mesh-VPN hostnames.

| # | Component | Role & Capabilities | Interface / Protocol | Example Endpoint | Notes |
| :---: | :--- | :--- | :--- | :--- | :--- |
| 1 | **Cevlon Hub (`cevlon-hub` / `ha-cevlon`)** | Unified Web PWA, Gateway (`:8198`), Media Hub (`:8199`), Hermes Hub (`:8091`), TV Studio & OTA feed | HTTP / WebSocket | `https://cevlon.example.com` | Use `faserf_default` preset (`docker/stack/compose.yaml` or HA Add-on) |
| 2 | **Home Assistant Core** | Entity control, dashboards, TV screensaver, routines & TV notifications | REST, WebSocket Protocol 1 | `https://ha.example.com:8123` | Create a dedicated non-admin user & long-lived access token |
| 3 | **Home Assistant OIDC Server (`hass-oidc-server`)** | Unified OAuth 2.1 / OIDC SSO (`RS256` JWKS) using existing HA accounts | OIDC / PKCE S256 (`/api/v1/auth/oidc/*`) | `https://ha.example.com/oidc` | Powers Web PWA login, Central Account Sync & MCP auth |
| 4 | **MQTT Broker (Mosquitto)** | Device telemetry, HA Auto-Discovery sensors, switches & media controls | MQTT (`:1883`) / MQTTS (`:8883`) | `mqtt.example.com` | Enable TLS (`8883`) outside isolated LANs |
| 5 | **Jellyfin (or Emby) & Seerr** | Multi-server `libmpv` HDR/DV Cinema, Live TV EPG, Music & 1-click/4K requests | REST, Quick Connect, UDP `:7359` | `https://jellyfin.example.com` / `https://seerr.example.com` | Supports multiple servers in the encrypted vault |
| 6 | **Hermes AI Hub** | Multi-thread AI chat, Agora Council, hybrid RAG memory, briefings & webhooks | HTTP / WebSocket / A2A | `https://hermes.example.com` | Pairs with `hermes-ai` plugin and `HUB_ENABLE_HERMES=true` |
| 7 | **OmniRoute** | OpenAI-compatible LLM routing (`auto/smart`, `auto/coding`, `auto/fast`) | HTTP `/v1` | `https://omniroute.example.com/v1` | Fallback chat, summarization & smart launcher suggestions |
| 8 | **MCPHub & Domain Gateway (`gemini-mcp-guard`)** | Aggregated MCP tool gateway with OIDC `RS256` auth & read/write domain scoping | Streamable-HTTP MCP (`:3009`) | `https://mcphub.example.com/mcp` | See [MCPHub Domain Gateway](docs/MCPHUB_DOMAIN_GATEWAY.md) |
| 9 | **Tailscale / Headscale Mesh VPN** | Encrypted zero-config peer networking across Hub, HA, media & mobile/TV devices | WireGuard Mesh | `https://vpn.example.com` | Enables remote Cast, TV Remote & Hub access without open ports |
| 10 | **OpenWrt, ShieldDNS & Paperless-ngx** | Router status & Wake-on-LAN, DNS ad-blocking/DoT auto-switch & OCR document archive | REST / UDP WoL / DoT | `https://dns.example.com` / `https://paperless.example.com` | Share Sheet uploads PDFs directly to Paperless-ngx |

### Home Assistant OIDC SSO Configuration

Cevlon Hub delegates OIDC PKCE (`S256`) and `RS256` JWKS verification to `faserf_addon_sdk.addon_auth`, pairing directly with **`hass-oidc-server`** on Home Assistant:

```env
OIDC_ENABLED=true
OIDC_PROVIDER_NAME=Home Assistant SSO
OIDC_ISSUER_URL=https://ha.example.com/oidc
OIDC_CLIENT_ID=cevlon-hub
OIDC_CLIENT_SECRET=<stored-in-secret-env>
OIDC_SCOPES=openid profile email groups
```

- Discovery & routes: `GET /api/v1/auth/oidc/config`, `GET /api/v1/auth/oidc/login`, `GET /api/v1/auth/oidc/callback`.
- If `OIDC_ISSUER_URL` is omitted while `HA_URL` and `OIDC_CLIENT_ID` are set, the Hub automatically derives `<HA_URL>/oidc`.
- Restrict access optionally with `OIDC_ALLOWED_EMAILS` or `OIDC_ALLOWED_GROUPS`.

---

## Minimum Generic Setup

Cevlon works with **zero external backends**. Start minimal and enable connectors only as needed:

| Layer | Requirement | Preset | What Works Immediately |
| :--- | :--- | :--- | :--- |
| **Client Only (No Server)** | 1 Android TV, Android Phone, or Windows PC | `minimal_standalone` | Local launcher UI, wallpapers, kids profiles, themes, local routines, Video Bridge, Soundscapes, NexScore offline, Generic PWA Host & local App Store |
| **Optional Single-Container Hub** | `docker compose -f docker-compose.example.yml up -d` | `default` | Web PWA (`:8198`), encrypted config backups, Plugin Fleet Sync, Cast receiver, Together Rooms & Setup Wizard (no HA/OIDC/Jellyfin/AI required) |

Enable **Settings → Hide unavailable features** to conceal unconfigured integrations cleanly.

---

## Hardware Recommendations

Generic sizing guidelines for the two primary always-on targets (**Minimum** vs. **Recommended**):

| Target | Specification | Minimum | Recommended |
| :--- | :--- | :--- | :--- |
| **Self-Hosted Hub Server** | Architecture / CPU | 2 vCPU (`arm64` or `x86_64`) | 4 vCPU (`arm64` or `x86_64`) |
| **Self-Hosted Hub Server** | Memory (RAM) | 2 GB RAM (Hub only) | 8–16 GB RAM (Hub + HA + Jellyfin + AI gateways) |
| **Self-Hosted Hub Server** | Storage | 16 GB SSD / eMMC | 64–256 GB NVMe SSD (plus separate media array for Jellyfin) |
| **Self-Hosted Hub Server** | Network | 100 Mbps Ethernet | 1 Gbps Ethernet (+ optional mesh VPN) |
| **Self-Hosted Hub Server** | Runtime & Extras | Docker / Compose or HA OS | Docker with SSD swap disabled; optional iGPU/hardware transcoding if serving remote Jellyfin streams |
| **Android TV / Google TV** | SoC / ABI | 32-bit `armeabi-v7a` quad-core (`tv-armv7` APK) | 64-bit `arm64-v8a` SoC (`arm64` APK) |
| **Android TV / Google TV** | Memory (RAM) | 2 GB RAM | 3–4 GB RAM (smooth 10-ft UI + live Ambilight + EPG) |
| **Android TV / Google TV** | Storage | 8 GB flash (2 GB free) | 16–32 GB flash (offline downloads, shaders, wallpaper cache) |
| **Android TV / Google TV** | Display & Audio | HDMI 2.0, 4K60 SDR | HDMI 2.1, auto frame-rate (AFR), HDR10/HLG/Dolby Vision, AC3/EAC3/DTS/TrueHD passthrough |
| **Android TV / Google TV** | Network & OS | Wi-Fi 5, Android TV 8.0+ | Gigabit Ethernet or Wi-Fi 6, Android TV 11+ / Google TV |

---

## 1. Install on Android TV & Smartphones

1. Download the right signed APK from [GitHub Releases](https://github.com/FaserF/cevlon/releases/latest) (verify with `SHA256SUMS.txt`):
   - `Cevlon-v*-arm64.apk` — **Recommended**: Phones, tablets & modern 64-bit Android TV
   - `Cevlon-v*-arm64-fullfleet.apk` — Optional: SMS/call fleet automation & `gplayapi` Store backend
   - `Cevlon-v*-tv-armv7.apk` — Legacy 32-bit Android TV (`leanback required="true"`)
2. Install via Android's installer or ADB: `adb install Cevlon-v*-arm64.apk`.
3. Open **Cevlon** from the app list, then select it as Android's default **Home** app.
4. Check Home, Back, app launch, and return with your remote or gestures. Keep the stock launcher installed so you can switch back anytime. Root and accessibility services are **not required**.

> Updates must use the same signing certificate as the installed app. Unsigned CI artifacts are for inspection only.

### Runtime Configuration via ADB

Inject MQTT, Home Assistant, or ecosystem settings dynamically via `FaserfConfigReceiver` (protected by `android.permission.DUMP`):

```bash
adb shell am broadcast \
  -n de.fabiseitz.launcher/app.flick.tv.FaserfConfigReceiver \
  -a de.fabiseitz.launcher.CONFIG_CMD \
  --es cmd apply_json \
  --es json '{"mqtt_host":"<broker-ip>","mqtt_port":1883,"ha_url":"http://<ha-host>:8123"}'
```

See [ADB Settings Reference](docs/adb-settings.md) for all commands (`get`, `set`, `reset`, `list_settings`, `ambilight_*`, `eye_care_*`, `open_overlay`).

---

## 2. Install on Windows Desktop

1. Download `Cevlon-windows-x64.exe` (Inno Setup admin installer registering `cevlon://`, legacy `faserf-app://`, and optional **`CevlonService`** headless background supervisor) or `Cevlon-windows-{x64,arm64}-portable.zip` from [Releases](https://github.com/FaserF/cevlon/releases/latest).
2. Run the app; `libmpv-2.dll` and Vulkan loader are bundled. Credentials are encrypted via Windows **DPAPI**.
3. See [Windows Desktop Guide](docs/windows-desktop.md) for `CevlonService`, HDR matching, `XInput` gamepads, hotkeys, remote MCP (`:8000/mcp`), and Cast setup.

---

## 3. Deploy the Unified Web PWA & Backend Hub

On first start, `HUB_SESSION_SECRET` is automatically generated and saved at `/data/.session_secret`.

### Docker Compose Quickstart

```bash
mkdir -p ./data/import
cp runtime-config/server-config.example.yaml ./data/import/server-config.yaml
# Optional: edit preset / integration URLs using ${ENV_VAR} references for secrets
docker compose -f docker-compose.example.yml up -d
```

Verify health with `curl -fsS http://127.0.0.1:8198/api/health`. For full sanitized multi-service Compose stacks (`cevlon-hub`, `hermes`, `mcphub`, `omniroute`, `headscale`, `agx`, `gemini-mcp-guard`), see [`docker/README.md`](docker/README.md).

### Built-in Presets

| Preset ID | Purpose |
| :--- | :--- |
| `minimal_standalone` | Lightweight launcher with local controls only; hides unconfigured integrations |
| `default` | Balanced starter with Media Hub, Smart Home, and webhooks enabled |
| `faserf_default` | Full ecosystem including Hermes AI, agents, OmniDesk, and automation templates |

Reference templates live in [`runtime-config/server-config.example.yaml`](runtime-config/server-config.example.yaml) and [`runtime-config/server-config.faserf.example.yaml`](runtime-config/server-config.faserf.example.yaml).

### One-Time Server Bootstrap Config Lifecycle

1. Place `server-config.yaml`, `server-config.yml`, or `server-config.json` in `/data/import/`.
2. On startup the Hub validates the schema, expands `${ENV_VAR}` references, and merges non-secret defaults into persistent `/data` state served via `GET /api/v1/client-bootstrap`.
3. The consumed file is moved atomically to `/data/import/processed/<stem>.<timestamp>.imported.<ext>` (or `.failed.<ext>` with a sibling `.failed.error.txt` on error).
4. Clients (Web PWA, Desktop, Android TV/Phone) also expose a dismissible **First-Run Setup Wizard**, preset switcher, and a toggle to hide unavailable features in **Settings**.

For Home Assistant Add-on (`ha-cevlon`) deployment and all `HUB_ENABLE_*` / `OIDC_*` flags, see [Web PWA & Unified Server Hub](docs/web-and-server-hub.md).

---

## 4. Build from Source

```bash
# Android unit tests & per-ABI release builds
./gradlew --no-daemon testStandardDebugUnitTest testFullFleetDebugUnitTest
./gradlew --no-daemon -PtvOnly=true -PtargetAbi=armeabi-v7a assembleStandardRelease
./gradlew --no-daemon -PtvOnly=false -PtargetAbi=arm64-v8a assembleStandardRelease assembleFullFleetRelease

# Windows / Compose Desktop
./gradlew --no-daemon :app-desktop:test :app-desktop:jar

# Web PWA & Python Hub
cd web && npm install && npx tsc --noEmit && npm run build && npm test
pytest server/tests
```

---

## 5. Core Household Setup

### Updates & TV Studio

- Open **Settings → System & Updates** to track signed OTA releases across Android, Windows, and Hub (digest, package ID, version, and signing certificate verified before install).
- Open **TV Studio** in the Web Hub or app to customize TV Home rows, focus ordering, and dock layouts centrally.

### Home Screen, Profiles & Kids Mode

- **TV:** Press **OK** to open an app or Continue Watching item; hold **OK** for options (**Move**, App info, Uninstall, Hide from Continue Watching).
- **Weather & Continue Watching:** Pick a city in **Clock & weather** (Open-Meteo) and grant TV-listings access for Continue Watching.
- **Virtual Apps & Store:** Launch via drawer, TV dock, or `faserf-app://` / `cevlon://` deep links. See [Features & Virtual Apps](docs/features-and-virtual-apps.md).

### Profiles & Kids Mode

Add a 4-digit parent PIN on adult profiles before adding child profiles, assign allowed apps, and optionally monitor a Home Assistant TV standby entity. See [Kids Profiles](docs/kids-profiles.md).

### Wallpapers & Screensaver

Pick built-in 4K wallpapers, local folders (up to 500 JPEG/PNG/WebP items), or HTTP(S) image links under **Settings → Wallpaper & style**. See [Screensaver & Dynamic Wallpapers](docs/screensaver-and-dynamic-wallpaper.md).

### Home Assistant, Google Home & Connectors

- **Home Assistant (Direct REST / MQTT / WS):** Create a dedicated non-admin Home Assistant user and long-lived access token. Enter the server URL and token in **Settings → Smart Home & Devices** (stored encrypted on device).
- **TV Connection (WebSocket Protocol 1):** Pair with a 6-digit code in **Settings → Home Assistant → TV connection → Pair TV** for rich TV notifications, action buttons, and header status text. See [Home Assistant Protocol](docs/home-assistant-protocol.md) and [Examples](docs/home-assistant-examples.md).
- **Other Connectors:** Configure Tailscale, OpenWrt/WoL, ShieldDNS, Private DNS, Paperless-ngx, DBF Departures, FinanceHub, MailHub, AegisBot, and Cloud Phone inside **Integrations** or **Settings**. See [Integrations & Interfaces](docs/integrations-and-interfaces.md).

### Themes, Backup & Restore

- **Themes:** Switch between `Midnight`, `Graphite`, and `Warm`, or import/export custom JSON palettes. See [Themes](docs/themes.md).
- **Backup & Restore:** Save/restore a ZIP archive under **Settings → Device → Backup & restore** (excludes PINs, tokens, pairing keys, and folder grants). See [Backup Format](docs/backup.md).
- **Legacy migration (`<= 0.2.32`):** Export a backup ZIP from the legacy Flick TV app, install **Cevlon**, restore the ZIP, re-select photo folders, reconnect Home Assistant, and switch Android's default Home app before removing the old package.

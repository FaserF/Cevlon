#!/usr/bin/env node
/**
 * Cevlon Live Demo Fixture & Data Generator.
 * Parses real Kotlin sources and plugins/repository.json into synthetic,
 * privacy-safe JSON fixtures for the centralized Multi-Device Demo Studio.
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, "..");

const readText = (rel) => {
  const full = path.join(ROOT, rel);
  return fs.existsSync(full) ? fs.readFileSync(full, "utf-8") : "";
};

function parsePlugins() {
  const raw = readText("plugins/repository.json");
  if (!raw) return [];
  const repo = JSON.parse(raw);
  return (repo.plugins || []).map((p) => {
    const cfg = readText(`plugins/${p.slug}/config.yaml`);
    const verMatch = cfg.match(/^version:\s*["']?([^\n"']+)/m);
    const coreProtected = Boolean(p.core_protected === true || p.removable === false);
    const rawAvail = String(p.availability || "").trim().toLowerCase();
    const isOptIn = !coreProtected && (rawAvail === "opt_in" || (rawAvail !== "default_on" && p.default_enabled === false));
    const availability = coreProtected ? "core_os" : (isOptIn ? "opt_in" : "default_on");
    return {
      slug: p.slug,
      name: p.name,
      version: verMatch ? verMatch[1].trim() : p.version,
      description: p.description,
      engine: p.engine,
      kind: p.kind || "virtual_app",
      category: p.category || "system",
      virtualAppId: p.virtual_app_id || "",
      platforms: p.platforms || [],
      platformCapabilities: p.platform_capabilities || {},
      companionRequirements: p.companion_requirements || [],
      facets: p.facets || [],
      builtin: Boolean(p.builtin),
      defaultEnabled: !isOptIn,
      availability,
      presetDefaults: p.preset_defaults || {
        minimal_standalone: availability !== "opt_in",
        default: availability !== "opt_in",
        faserf_default: true,
      },
      coreProtected,
      removable: !coreProtected && Boolean(p.removable !== false),
      channel: p.channel || "stable",
      hasDocs: readText(`plugins/${p.slug}/DOCS.md`).trim().length > 0,
    };
  });
}

function buildTvSlots() {
  return [
    { slot: 1, name: "Settings", primary: "VirtualApps.LAUNCHER_PKG", fallbacks: [], virtual: true },
    { slot: 2, name: "Media", primary: "VirtualApps.CINEMA_PKG", fallbacks: ["Jellyfin", "Emby", "Netflix"], virtual: true },
    { slot: 3, name: "Music", primary: "VirtualApps.MUSIC_PKG", fallbacks: ["Spotify", "YT Music"], virtual: true },
    { slot: 4, name: "Video", primary: "VirtualApps.VIDEO_PKG", fallbacks: ["SmartTube", "Morphe", "ReVanced"], virtual: true },
    { slot: 5, name: "Disney+", primary: "com.disney.disneyplus", fallbacks: [], virtual: false },
    { slot: 6, name: "Prime", primary: "com.amazon.amazonvideo.livingroom", fallbacks: [], virtual: false },
    { slot: 7, name: "Store", primary: "VirtualApps.PLAY_STORE_PKG", fallbacks: ["F-Droid", "GitHub"], virtual: true },
    { slot: 8, name: "Hermes", primary: "VirtualApps.HERMES_PKG", fallbacks: [], virtual: true },
    { slot: 9, name: "ZDF", primary: "com.zdf.android.mediathek", fallbacks: [], virtual: false },
    { slot: 10, name: "ARD", primary: "de.swr.avp.ard.tv", fallbacks: [], virtual: false },
  ];
}

function parseVideoTiers(layoutKt) {
  const tiers = [];
  const re = /\/\/\s*(Tier\s+\d+:\s*[^\n]+)\n([\s\S]*?)(?=\/\/\s*Tier|\n\s*\))/g;
  let m;
  while ((m = re.exec(layoutKt)) !== null) {
    const pkgs = [...m[2].matchAll(/"([^"]+)"/g)].map((x) => x[1]);
    tiers.push({ tier: m[1].trim(), packages: pkgs });
  }
  return tiers;
}

function buildVirtualApps() {
  return [
    { id: "settings", name: "Settings", deepLink: "faserf-app://settings", summary: "Unified OS, Launcher, Cinema, Cast, Store & Plugin settings." },
    { id: "tv_remote", name: "Remote", deepLink: "faserf-app://tv_remote", summary: "Dual-transport companion (:8765 WS + Wireless ADB)." },
    { id: "media", name: "Media", deepLink: "faserf-app://media", summary: "Cinema (libmpv), Video Bridge, Streaming, Live TV EPG & Seerr." },
    { id: "music", name: "Music", deepLink: "faserf-app://music", summary: "Spotify, YT Music, Jellyfin/Emby, SoundCloud & Radio." },
    { id: "shorts", name: "Shorts", deepLink: "faserf-app://shorts", summary: "Vertical feed for Shorts, Reels & TikTok with focus limits." },
    { id: "hermes", name: "Hermes", deepLink: "faserf-app://hermes", summary: "AI Command Center & launcher for domain apps." },
    { id: "agents", name: "Agents", deepLink: "faserf-app://agents", summary: "Antigravity fleet monitor, chat, quota failover & AVF node." },
    { id: "integrations", name: "Plugins", deepLink: "faserf-app://integrations", summary: "Connected servers, home/network/cloud connectors & extensions." },
    { id: "updates", name: "Updates", deepLink: "faserf-app://updates", summary: "OTA release notes, SHA-256 verification & channels." },
    { id: "store", name: "Store", deepLink: "faserf-app://store", summary: "F-Droid, GitHub Releases, WinGet, Play intents & plugins." },
    { id: "messaging_hub", name: "Messages", deepLink: "faserf-app://messaging-hub", summary: "Unified WhatsApp, Telegram & Signal inbox." },
    { id: "google_home", name: "Google Home", deepLink: "faserf-app://google-home", summary: "Merged Home Assistant + Google Home, Matter & Gemini." },
    { id: "virtual_android", name: "Cloud Phone", deepLink: "faserf-app://virtual-android", summary: "Remote virtual Android stream & notification bridge." },
    { id: "chats", name: "Chats", deepLink: "faserf-app://hermes/chats", summary: "Specialist AI threads with ActionReceipt Undo." },
    { id: "monitor", name: "Monitor", deepLink: "faserf-app://hermes/monitor", summary: "Docker/Komodo stacks, cron actions & vitals." },
    { id: "automations", name: "Routines", deepLink: "faserf-app://routines", summary: "Visual Routine Studio & cross-device schedules." },
    { id: "news", name: "News", deepLink: "faserf-app://hermes/news", summary: "Personalized briefing feed & reader view." },
    { id: "coding_fleet", name: "Coding", deepLink: "faserf-app://agents?tab=coding", summary: "Coding fleet shortcut inside Agents Hub." },
    { id: "team_agora", name: "Agora", deepLink: "faserf-app://agents?tab=agora", summary: "Council & Kanban inside Agents Hub." },
    { id: "knowledge_memory", name: "Memory", deepLink: "faserf-app://hermes/memory", summary: "Hybrid RAG search, OpenWiki & ActionReceipts." },
    { id: "finance", name: "Finance", deepLink: "faserf-app://hermes/finance", summary: "Portfolio X-Ray, cashflow & Beleg-OCR." },
    { id: "nexscore", name: "NexScore", deepLink: "faserf-app://nexscore", summary: "29 games, Jackbox QR controller & deals hub." },
    { id: "omnidesk", name: "OmniDesk", deepLink: "faserf-app://hermes/omnidesk", summary: "8000 Hz keyboard, Desk Glow & Ambilight tuning." },
    { id: "pwa_host", name: "Web Apps", deepLink: "faserf-app://hermes/pwa", summary: "Generic PWA Host for self-hosted web panels." },
  ];
}

function buildWebHubFixtures(plugins) {
  const nowSec = Math.floor(Date.now() / 1000);
  const optInCount = plugins.filter((p) => p.availability === "opt_in").length;
  const threads = [
    {
      thread_id: "thr-smarthome",
      title: "Smart Home & Media",
      topic_slug: "smarthome",
      specialist_slug: "media",
      badge: "Home & Media",
      unread_count: 1,
      pinned_card: {
        badge: "Synthetic Demo",
        title: "Living Room Media Deck",
        lead: "Zero private data — simulated Jellyfin, Spotify & HA status.",
        metrics: [
          { label: "Active Mode", value: "TV 10-ft" },
          { label: "Cast Security", value: "AES-256-GCM" },
        ],
      },
      updated_at: nowSec,
    },
    {
      thread_id: "thr-code",
      title: "Cevlon Architecture Notes",
      topic_slug: "code",
      specialist_slug: "launcher",
      badge: "GPL-3.0",
      unread_count: 0,
      updated_at: nowSec - 120,
    },
  ];
  const messages = {
    "thr-smarthome": [
      { msg_id: "m-1", thread_id: "thr-smarthome", role: "user", content: "Show living room media and lights summary.", created_at: nowSec - 180 },
      { msg_id: "m-2", thread_id: "thr-smarthome", role: "assistant", content: "Living Room TV is idle on the home dock. Floor Lamp is at 45% warm white and Cinema Bias Light is ready for libmpv HDR playback.", resolved_by: "demo-assistant", actions: [{ id: "act-scene", label: "Activate Cinema Scene", callback_data: "scene:cinema" }], created_at: nowSec - 170 },
    ],
    "thr-code": [
      { msg_id: "m-3", thread_id: "thr-code", role: "assistant", content: `Loaded ${plugins.length} modular plugins (${optInCount} opt-in). Standalone-ready with 3 presets (GPL-3.0-only).`, resolved_by: "demo-assistant", created_at: nowSec - 120 },
    ],
  };

  const syncPlugins = plugins.map((p) => ({
    id: p.slug, slug: p.slug, name: p.name, version: p.version, description: p.description,
    engine: p.engine, kind: p.kind, category: p.category, virtual_app_id: p.virtualAppId,
    platforms: p.platforms, platform_capabilities: p.platformCapabilities,
    companion_requirements: p.companionRequirements, facets: p.facets, builtin: p.builtin,
    enabled: p.defaultEnabled, default_enabled: p.defaultEnabled, availability: p.availability,
    preset_defaults: p.presetDefaults, core_protected: p.coreProtected, removable: p.removable, channel: p.channel,
  }));

  const setupPayload = {
    ok: true, setup_completed: true, instance_name: "Cevlon Demo", preset: "default", default_locale: "en",
    multi_user_enabled: false, allow_local_auth: true, telegram_auth: false, local_auth: true,
    integrations: { home_assistant: "", jellyfin: "", seerr: "", omniroute: "" },
    smarthome: { entities: {} },
  };

  return {
    "GET /api/health": {
      status: "ok", service: "cevlon-web-preview",
      features: { media: true, hermes: true, webhooks: true, calls: false, finance: false, ocr: false, shop: false, switchcraft: false, morphe: false, nexscore: true },
      upstreams: { home_assistant_demo: { ok: true, status: 200 }, cinema_libmpv_demo: { ok: true, status: 200 }, music_hub_demo: { ok: true, status: 200 }, cast_ecdh_demo: { ok: true, status: 200 } },
    },
    "GET /api/v1/setup": setupPayload,
    "POST /api/v1/setup": { ok: true, config: setupPayload },
    "GET /api/v1/client-bootstrap": {
      ok: true, schema_version: 2, preset: "default", instance_name: "Cevlon Demo", default_locale: "en",
      capabilities: { media: true, hermes: true, webhooks: true, calls: false, finance: false, ocr: false, shop: false, switchcraft: false, morphe: false, nexscore: true },
      client_defaults: { common: { pwa_host_enabled: true }, web: { hide_unavailable_features: false } },
      smarthome_entities: {}, automation_templates: [], updated_at: nowSec,
    },
    "GET /api/v1/launcher/plugins/sync": {
      synced: true, last_synced_at: new Date(nowSec * 1000).toISOString(), updated_at_ms: nowSec * 1000,
      tombstones: {}, plugins: syncPlugins,
      pwa_apps: [{ id: "demo-docs", name: "Cevlon Docs", url: "https://faserf.github.io/cevlon/docs/", category: "docs" }],
    },
    "GET /api/v1/switchcraft/status": { enabled: false, available: false, companion_required: "local_windows_agent", windows_agent_online: false, mode: "remote_relay" },
    "GET /api/v1/nexscore/status": { online: true, enabled: true, pdfReady: false, decksAvailable: ["truth-or-dare", "would-you-rather", "charades"] },
    "GET /api/v1/morphe/status": { enabled: false, available: false, storage_mode: "local", has_feed_token: false, mode: "remote_relay" },
    "GET /api/agents": { agents: [{ id: "hermes-demo", status: "ready", mode: "synthetic" }] },
    "GET /api/updates/status": { channel: "stable", installed: "demo", latest: "demo", update_available: false },
    "GET /api/backups/list": { backups: [{ id: "demo-backup-01", created_at: "2026-12-20", size_kb: 42 }] },
    "GET /api/playback/state": { active_deck: "music-hub", provider: "Spotify / Jellyfin Demo Mix", title: "Midnight Skyline", artist: "Synthetic Synthwave Collective", playing: true, sponsorblock_skipped: 2, cast_target: "Living Room TV" },
    "GET /api/topology": { nodes: [{ id: "tv", role: "Android TV 10-ft", status: "online" }, { id: "phone", role: "Smartphone M3", status: "online" }, { id: "desktop", role: "Windows x64", status: "standby" }] },
    "POST /api/chat": { reply: "Demo reply: all controls in this sandbox run locally in your browser with synthetic data." },
    "GET /api/v1/chats/threads": { threads },
    "GET /api/v1/threads": { threads },
    "GET /api/v1/chats/threads/thr-smarthome/messages": { messages: messages["thr-smarthome"] },
    "GET /api/v1/chats/threads/thr-code/messages": { messages: messages["thr-code"] },
    "POST /api/v1/chats/threads/thr-smarthome/actions": {
      ok: true, requires_confirmation: false, confirm_token: null, resolved_by: "demo-scene",
      message: { msg_id: "m-act", thread_id: "thr-smarthome", role: "assistant", content: "Demo Cinema Scene triggered: Floor Lamp dimmed to 15%, Bias Light enabled.", created_at: nowSec },
    },
  };
}

function main() {
  const layoutKt = readText("feature/launcher-ux/src/main/java/de/faserf/launcherux/DefaultAppLayoutPolicy.kt");
  const plugins = parsePlugins();
  const virtualApps = buildVirtualApps();
  const coreSix = virtualApps.slice(0, 6);
  const slots = buildTvSlots();
  const videoTiers = parseVideoTiers(layoutKt);
  const coreOsCount = plugins.filter((p) => p.availability === "core_os").length;
  const optInSlugs = plugins.filter((p) => p.availability === "opt_in").map((p) => p.slug);
  const defaultOnCount = plugins.length - coreOsCount - optInSlugs.length;

  const launcherData = {
    brand: "Cevlon",
    notice: `100% synthetic demo data — ${plugins.length} modular plugins (${coreOsCount} core OS, ${defaultOnCount} default-on, ${optInSlugs.length} opt-in) & 3 presets (GPL-3.0-only).`,
    presets: [
      { id: "minimal_standalone", label: "Minimal", summary: "Local launcher, Generic PWA Host & core controls — zero external services." },
      { id: "default", label: "Default", summary: "Media Hub, Smart Home & webhooks ready (opt-in plugins off)." },
      { id: "faserf_default", label: "Full Fleet", summary: `Enables Hermes AI, agents & all ${optInSlugs.length} opt-in plugins.` },
    ],
    pluginSummary: {
      total: plugins.length,
      coreOs: coreOsCount,
      defaultOn: defaultOnCount,
      optIn: optInSlugs.length,
      optInSlugs,
    },
    wallpapers: [
      { name: "Deep Current", file: "flick-deep-current-4k.jpg", ambilight: "rgba(56, 189, 248, 0.34)" },
      { name: "Midnight Ribbon", file: "flick-midnight-ribbon-4k.jpg", ambilight: "rgba(129, 140, 248, 0.34)" },
      { name: "Ember Arc", file: "flick-ember-arc-4k.jpg", ambilight: "rgba(251, 146, 60, 0.32)" },
      { name: "Twilight Islands", file: "flick-twilight-floating-islands-4k.jpg", ambilight: "rgba(45, 212, 191, 0.32)" },
    ],
    cinemaItems: [
      { title: "Glass Horizon", subtitle: "Sci-Fi · 2h 14m · Synthetic Jellyfin Demo", badges: ["4K HDR10+", "AFR 23.976Hz", "FSRCNNX GLSL", "TrueHD Atmos"], progress: 42 },
      { title: "Deep Current", subtitle: "Documentary · 52m · Synthetic Emby Demo", badges: ["4K Dolby Vision", "BT.2390", "EAC3 5.1", "Direct Play"], progress: 68 },
      { title: "Signal Zero", subtitle: "Thriller · 1h 48m · Offline Sync Ready", badges: ["1080p HEVC", "Anime4K Fast", "AC3", "Skip Intro"], progress: 19 },
    ],
    musicTracks: [
      { title: "Midnight Skyline", artist: "Synthetic Synthwave", provider: "Spotify Demo", gradient: "linear-gradient(135deg,#0ea5e9,#6366f1)", lyrics: ["Neon rain falls across the glass", "Living room lights fade into blue", "Midnight skyline calling home"] },
      { title: "Glass Horizon", artist: "Cinema Ambient Trio", provider: "Jellyfin Demo", gradient: "linear-gradient(135deg,#10b981,#0f766e)", lyrics: ["Echoes drift through open halls", "Frames align at twenty-four", "Quiet bass beneath the stars"] },
      { title: "Ember Frequencies", artist: "Open Sound Collective", provider: "YT Music Demo", gradient: "linear-gradient(135deg,#f97316,#db2777)", lyrics: ["Warm analog hum on the wall", "Evening scene begins to glow", "Turn down the noise, let it flow"] },
      { title: "Lo-Fi Living Room", artist: "Focus Radio 24/7", provider: "SoundCloud Demo", gradient: "linear-gradient(135deg,#8b5cf6,#3b82f6)", lyrics: ["Raindrops tap the studio pane", "Soft vinyl crackle fills the room", "Slow rhythms carry through the night"] },
    ],
    hermesPrompts: [
      { label: "Movie night mode", reply: "Dimmed Floor Lamp to 15% and enabled Cinema Bias Light (75%). ActionReceipt #R-104 logged." },
      { label: "Summarize home state", reply: "Living Room climate 21.5 °C, Patio Door closed, Google TV idle on Home Dock." },
      { label: "Check plugin health", reply: `${plugins.length} modular plugins loaded (${coreOsCount} core OS, ${defaultOnCount} default-on, ${optInSlugs.length} opt-in).` },
      { label: "Start evening briefing", reply: "Synthetic news digest queued for TV & Phone with zero external API calls." },
    ],
    coreSix,
    virtualApps,
    tvTabs: ["For You", "Cinema", "Home Assistant", "Hermes AI", "Apps & Plugins"],
    slots: slots.length ? slots : coreSix.map((v, i) => ({ slot: i + 1, name: v.name, primary: v.id, fallbacks: [], virtual: true })),
    videoTiers,
    musicProviders: ["Spotify", "YouTube Music", "Jellyfin / Emby", "SoundCloud", "Radio"],
    haEntities: [
      { id: "floor_lamp", name: "Floor Lamp", domain: "light", room: "Living Room", on: true, brightness: 45, detail: "45% Warm" },
      { id: "cinema_bias", name: "Cinema Bias Light", domain: "light", room: "Cinema", on: false, brightness: 0, detail: "Standby" },
      { id: "climate_living", name: "Living Room Climate", domain: "climate", room: "Living Room", on: true, detail: "21.5 °C" },
      { id: "tv_living", name: "Living Room Google TV", domain: "media_player", room: "Cinema", on: true, detail: "Home Dock" },
      { id: "scene_cinema", name: "Cinema Night Scene", domain: "scene", room: "Cinema", on: false, detail: "Dim Lights" },
      { id: "door_patio", name: "Patio Door Sensor", domain: "sensor", room: "Hallway", on: false, detail: "Closed" },
    ],
    plugins,
  };

  const fixtureOut = {
    scenarios: ["living_room", "cinema_night", "kids_mode"],
    initialState: { scenario: "living_room" },
    fixtures: buildWebHubFixtures(plugins),
    launcherData,
  };

  const demoDir = path.join(ROOT, "demo-site");
  fs.mkdirSync(demoDir, { recursive: true });
  fs.writeFileSync(path.join(demoDir, "demo-fixture.json"), `${JSON.stringify(fixtureOut)}\n`, "utf-8");
  fs.writeFileSync(path.join(demoDir, "demo-data.json"), `${JSON.stringify(launcherData)}\n`, "utf-8");
  console.log(`Generated Cevlon demo fixtures (${virtualApps.length} virtual apps, ${launcherData.slots.length} slots, ${videoTiers.length} video tiers, ${plugins.length} plugins: ${coreOsCount} core, ${defaultOnCount} default-on, ${optInSlugs.length} opt-in).`);
}

main();

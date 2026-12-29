#!/usr/bin/env node
/**
 * Cevlon Live Demo Fixture & Data Generator.
 * Parses real plugins/repository.json + audited VirtualAppRegistry SSoT into
 * privacy-safe synthetic JSON fixtures for the real React 19 SPA live demo.
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { buildMediaFixtures } from "./demo_fixtures_media.mjs";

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

function buildVirtualApps() {
  // Exact SSoT mirror of repo-template VirtualAppRegistry.kt (15 Core + 10 Hermes = 25, + 2 plugin sub-apps = 27)
  return [
    { id: "settings", group: "core", name: "Settings", deepLink: "cevlon://settings", legacyLink: "faserf-app://settings", summary: "Unified OS, Launcher, Cinema, Cast, Store & Plugin settings." },
    { id: "tv_remote", group: "core", name: "Remote", deepLink: "cevlon://tv_remote", legacyLink: "faserf-app://tv_remote", summary: "Dual-transport companion (:8765 WS + Wireless ADB)." },
    { id: "media", group: "core", name: "Media", deepLink: "cevlon://media", legacyLink: "faserf-app://media", summary: "Cinema (libmpv), Video Bridge, Live TV EPG & Seerr." },
    { id: "music", group: "core", name: "Music", deepLink: "cevlon://music", legacyLink: "faserf-app://music", summary: "Gapless dual-deck audio, synced lyrics & Cast Queue." },
    { id: "shorts", group: "core", name: "Shorts", deepLink: "cevlon://shorts", legacyLink: "faserf-app://shorts", summary: "Vertical feed for Shorts, Reels & TikTok with focus limits." },
    { id: "hermes", group: "core", name: "Hermes", deepLink: "cevlon://hermes", legacyLink: "faserf-app://hermes", summary: "AI Command Center & launcher for domain apps." },
    { id: "agents", group: "core", name: "Agents", deepLink: "cevlon://agents", legacyLink: "faserf-app://agents", summary: "Antigravity fleet monitor, chat, quota failover & AVF node." },
    { id: "integrations", group: "core", name: "Plugins", deepLink: "cevlon://integrations", legacyLink: "faserf-app://integrations", summary: "Connected servers, home/network/cloud connectors & extensions." },
    { id: "updates", group: "core", name: "Updates", deepLink: "cevlon://updates", legacyLink: "faserf-app://updates", summary: "OTA release notes, SHA-256 verification & channels." },
    { id: "store", group: "core", name: "Store", deepLink: "cevlon://store", legacyLink: "faserf-app://store", summary: "F-Droid, GitHub Releases, WinGet, Play intents & plugins." },
    { id: "messaging_hub", group: "core", name: "Messages", deepLink: "cevlon://messaging-hub", legacyLink: "faserf-app://messaging-hub", summary: "Unified WhatsApp, Telegram & Signal inbox." },
    { id: "google_home", group: "core", name: "Google Home", deepLink: "cevlon://google-home", legacyLink: "faserf-app://google-home", summary: "Merged Home Assistant + Google Home, Matter & Gemini." },
    { id: "virtual_android", group: "core", name: "Cloud Phone", deepLink: "cevlon://virtual-android", legacyLink: "faserf-app://virtual-android", summary: "Remote virtual Android stream & notification bridge." },
    { id: "nexscore", group: "core", name: "NexScore", deepLink: "cevlon://nexscore", legacyLink: "faserf-app://nexscore", summary: "29 games, Jackbox QR controller, deals & career." },
    { id: "transit", group: "core", name: "Transit", deepLink: "cevlon://transit", legacyLink: "faserf-app://transit", summary: "Live departures, GPS nearby & connection planner." },
    { id: "chats", group: "hermes", name: "Chats", deepLink: "cevlon://chats", legacyLink: "faserf-app://chats", summary: "Specialist AI threads with ActionReceipt Undo." },
    { id: "monitor", group: "hermes", name: "Monitor", deepLink: "cevlon://monitor", legacyLink: "faserf-app://monitor", summary: "Docker/Komodo stacks, cron actions & vitals." },
    { id: "automations", group: "hermes", name: "Routines", deepLink: "cevlon://routines", legacyLink: "faserf-app://routines", summary: "Visual Routine Studio & cross-device schedules." },
    { id: "news", group: "hermes", name: "News", deepLink: "cevlon://news", legacyLink: "faserf-app://news", summary: "Personalized briefing feed & reader view." },
    { id: "coding_fleet", group: "hermes", name: "Coding", deepLink: "cevlon://agents?tab=coding", legacyLink: "faserf-app://agents?tab=coding", summary: "Coding fleet shortcut inside Agents Hub." },
    { id: "team_agora", group: "hermes", name: "Agora", deepLink: "cevlon://agents?tab=agora", legacyLink: "faserf-app://agents?tab=agora", summary: "Council & Kanban inside Agents Hub." },
    { id: "knowledge_memory", group: "hermes", name: "Memory", deepLink: "cevlon://knowledge_memory", legacyLink: "faserf-app://knowledge_memory", summary: "Hybrid RAG search, OpenWiki & ActionReceipts." },
    { id: "finance", group: "hermes", name: "Finance", deepLink: "cevlon://finance", legacyLink: "faserf-app://finance", summary: "Portfolio X-Ray, cashflow & Beleg-OCR." },
    { id: "omnidesk", group: "hermes", name: "OmniDesk", deepLink: "cevlon://omnidesk", legacyLink: "faserf-app://omnidesk", summary: "8000 Hz keyboard, Desk Glow & Ambilight tuning." },
    { id: "pwa_host", group: "hermes", name: "Web Apps", deepLink: "cevlon://pwa_host", legacyLink: "faserf-app://pwa_host", summary: "Generic PWA Host for self-hosted web panels." },
    { id: "switchcraft", group: "plugin", name: "SwitchCraft", deepLink: "cevlon://switchcraft", legacyLink: "faserf-app://switchcraft", summary: "Optional Windows packaging, WinGet & Intune sub-app." },
    { id: "morphe", group: "plugin", name: "Morphe", deepLink: "cevlon://integrations", legacyLink: "faserf-app://integrations", summary: "Optional managed APK patching sub-app." },
  ];
}

function buildWebHubFixtures(plugins, media) {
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
        lead: "Interactive demo — toggle lights, play Glass Horizon, or test gapless music.",
        metrics: [
          { label: "Active Mode", value: "Adaptive UI" },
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
      { msg_id: "m-2", thread_id: "thr-smarthome", role: "assistant", content: "Living Room Lamp is on (warm white), Cinema Bias Light is active for HDR playback, and Glass Horizon S01E01 is queued with seamless Up-Next preloading.", resolved_by: "demo-assistant", actions: [{ id: "act-scene", label: "Activate Movie Time Scene", callback_data: "scene:cinema" }], created_at: nowSec - 170 },
    ],
    "thr-code": [
      { msg_id: "m-3", thread_id: "thr-code", role: "assistant", content: `Loaded ${plugins.length} modular plugins (${optInCount} opt-in) and 25 core+Hermes Virtual Apps (+2 plugin sub-apps).`, resolved_by: "demo-assistant", created_at: nowSec - 120 },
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

  const smarthomeEntities = {
    living_room_light: "light.living_room_lamp",
    cinema_bias_light: "light.cinema_bias_light",
    reading_light: "light.reading_light",
    desk_light: "light.desk_light",
    living_room_climate: "climate.living_room",
    movie_time_scene: "scene.movie_time",
    power_watts: "sensor.living_room_power",
    weather: "weather.home",
    tv_remote: "remote.living_room_tv",
  };

  const setupPayload = {
    ok: true, setup_completed: true, instance_name: "Cevlon Demo", preset: "default", default_locale: "en",
    multi_user_enabled: false, allow_local_auth: true, telegram_auth: false, local_auth: true,
    integrations: { home_assistant: "https://demo.invalid", jellyfin: "https://demo.invalid", seerr: "", omniroute: "" },
    smarthome: { entities: smarthomeEntities },
  };

  return {
    ...media.fixtures,
    "GET /api/health": {
      status: "ok", service: "cevlon-web-demo",
      features: { media: true, hermes: true, webhooks: true, calls: false, finance: false, ocr: false, shop: false, switchcraft: false, morphe: false, nexscore: true },
      upstreams: {
        living_room_google_tv: { ok: true, status: 200 },
        home_assistant_demo: { ok: true, status: 200 },
        jellyfin_demo_vault: { ok: true, status: 200 },
        hermes_assistant: { ok: true, status: 200 },
      },
    },
    "GET /api/v1/setup": setupPayload,
    "POST /api/v1/setup": { ok: true, config: setupPayload },
    "GET /api/v1/client-bootstrap": {
      ok: true, schema_version: 2, preset: "default", instance_name: "Cevlon Demo", default_locale: "en",
      capabilities: { media: true, hermes: true, webhooks: true, calls: false, finance: false, ocr: false, shop: false, switchcraft: false, morphe: false, nexscore: true },
      client_defaults: { common: { pwa_host_enabled: true }, web: { hide_unavailable_features: false } },
      smarthome_entities: smarthomeEntities,
      automation_templates: [{ id: "tpl-cinema", name: "Movie Night Bias Light", trigger: "media.play", action: "scene.movie_time" }],
      updated_at: nowSec,
    },
    "GET /api/smarthome/ecosystem": {
      ok: true,
      entities: smarthomeEntities,
      states: {
        living_room_light: "on",
        cinema_bias_light: "on",
        reading_light: "off",
        desk_light: "on",
        living_room_climate: "21.5 °C",
        movie_time_scene: "off",
        power_watts: "184 W",
        weather: "18 °C · Clear",
      },
    },
    "GET /api/v1/launcher/plugins/sync": {
      synced: true, last_synced_at: new Date(nowSec * 1000).toISOString(), updated_at_ms: nowSec * 1000,
      tombstones: {}, plugins: syncPlugins,
      pwa_apps: [{ id: "demo-docs", name: "Cevlon Docs", url: "https://faserf.github.io/Cevlon/docs/", category: "docs" }],
    },
    "GET /api/v1/launcher/backups": { backups: [{ id: "demo-backup-01", device: "default", created_at: "2026-12-28T19:40:00Z", size_kb: 42 }] },
    "GET /api/v1/launcher/backups/devices": { devices: ["default", "living-room-tv"] },
    "GET /api/v1/updates/items": { items: [] },
    "GET /api/v1/updates/check": { ok: true, available: false },
    "GET /api/updates/status": { channel: "stable", installed: "0.10.2-dev0", latest: "0.10.2-dev0", update_available: false },
    "GET /api/backups/list": { backups: [{ id: "demo-backup-01", created_at: "2026-12-28", size_kb: 42 }] },
    "GET /api/v1/automations/flows": {
      flows: [
        { id: "flow-cinema", name: "Cinema Night", enabled: true, trigger: "Cinema playback started", action: "Dim Floor Lamp to 15% & enable Bias Light" },
        { id: "flow-goodnight", name: "Good Night", enabled: true, trigger: "23:30 daily", action: "Turn off living room lights & pause TV" },
      ],
    },
    "GET /api/v1/automations/store": { templates: [] },
    "GET /api/v1/notifications": { items: [] },
    "GET /api/dnd/config": { active: false, schedule_enabled: false },
    "GET /api/v1/switchcraft/status": { enabled: false, available: false, companion_required: "local_windows_agent", windows_agent_online: false, mode: "remote_relay" },
    "GET /api/v1/nexscore/status": { online: true, enabled: true, pdfReady: false, decksAvailable: ["truth-or-dare", "would-you-rather", "charades"] },
    "GET /api/v1/morphe/status": { enabled: false, available: false, storage_mode: "local", has_feed_token: false, mode: "remote_relay" },
    "GET /api/agents": { agents: [{ id: "hermes-demo", status: "ready", mode: "synthetic" }] },
    "GET /api/v1/fleet/status": { nodes: [{ id: "living-room-tv", status: "online", role: "Android TV 10-ft" }, { id: "pixel-phone", status: "online", role: "Smartphone M3" }] },
    "GET /api/topology": { nodes: [{ id: "tv", role: "Android TV 10-ft", status: "online" }, { id: "phone", role: "Smartphone M3", status: "online" }, { id: "desktop", role: "Windows x64", status: "standby" }] },
    "GET /api/v1/chats/threads": { threads },
    "GET /api/v1/threads": { threads },
    "GET /api/v1/chats/threads/thr-smarthome/messages": { messages: messages["thr-smarthome"] },
    "GET /api/v1/chats/threads/thr-code/messages": { messages: messages["thr-code"] },
    "POST /api/v1/chats/threads/thr-smarthome/actions": {
      ok: true, requires_confirmation: false, confirm_token: null, resolved_by: "demo-scene",
      message: { msg_id: "m-act", thread_id: "thr-smarthome", role: "assistant", content: "Demo Movie Time scene triggered: Floor Lamp dimmed to 15%, Cinema Bias Light enabled.", created_at: nowSec },
    },
    "GET /api/scrum/state": { columns: ["backlog", "in_progress", "review", "done"], tasks: [] },
    "GET /api/scrum/ideas": { ideas: [] },
  };
}

function main() {
  const plugins = parsePlugins();
  const virtualApps = buildVirtualApps();
  const coreApps = virtualApps.filter((v) => v.group === "core");
  const hermesApps = virtualApps.filter((v) => v.group === "hermes");
  const pluginSubapps = virtualApps.filter((v) => v.group === "plugin");
  const coreOsCount = plugins.filter((p) => p.availability === "core_os").length;
  const optInSlugs = plugins.filter((p) => p.availability === "opt_in").map((p) => p.slug);
  const defaultOnCount = plugins.length - coreOsCount - optInSlugs.length;
  const media = buildMediaFixtures(Math.floor(Date.now() / 1000));

  const launcherData = {
    brand: "Cevlon",
    notice: `100% synthetic demo data — ${coreApps.length + hermesApps.length} Virtual Apps (${coreApps.length} Core + ${hermesApps.length} Hermes), ${plugins.length} modular plugins (${coreOsCount} core OS, ${defaultOnCount} default-on, ${optInSlugs.length} opt-in) & 3 presets (GPL-3.0-only).`,
    presets: [
      { id: "minimal_standalone", label: "Minimal", summary: "Local launcher, Generic PWA Host & core controls — zero external services." },
      { id: "default", label: "Default", summary: "Media Hub, Smart Home & webhooks ready (opt-in plugins off)." },
      { id: "faserf_default", label: "Full Fleet", summary: `Enables Hermes AI, agents & all ${optInSlugs.length} opt-in plugins.` },
    ],
    pluginSummary: { total: plugins.length, coreOs: coreOsCount, defaultOn: defaultOnCount, optIn: optInSlugs.length, optInSlugs },
    virtualAppSummary: { total: coreApps.length + hermesApps.length, core: coreApps.length, hermes: hermesApps.length, pluginSubapps: pluginSubapps.length },
    wallpapers: [
      { name: "Deep Current", file: "flick-deep-current-4k.webp", ambilight: "rgba(56, 189, 248, 0.34)" },
      { name: "Midnight Ribbon", file: "flick-midnight-ribbon-4k.webp", ambilight: "rgba(129, 140, 248, 0.34)" },
      { name: "Ember Arc", file: "flick-ember-arc-4k.webp", ambilight: "rgba(251, 146, 60, 0.32)" },
      { name: "Twilight Islands", file: "flick-twilight-floating-islands-4k.webp", ambilight: "rgba(45, 212, 191, 0.32)" },
    ],
    virtualApps,
    cinemaItems: media.cinemaItems,
    musicTracks: media.musicTracks,
    videoItems: media.videoItems,
    plugins,
  };

  const fixtures = buildWebHubFixtures(plugins, media);
  fs.mkdirSync(path.join(ROOT, "demo-site"), { recursive: true });
  fs.writeFileSync(path.join(ROOT, "demo-site", "demo-data.json"), `${JSON.stringify(launcherData)}\n`, "utf-8");
  fs.writeFileSync(
    path.join(ROOT, "demo-site", "demo-fixture.json"),
    `${JSON.stringify({ fixtures, initialState: { likes: ["trk-midnight-1"] }, scenarios: ["living_room", "cinema_night", "kids_mode"] })}\n`,
    "utf-8",
  );
  console.log(`Generated Cevlon demo fixtures (${coreApps.length}+${hermesApps.length}=${coreApps.length + hermesApps.length} virtual apps, +${pluginSubapps.length} plugin sub-apps, ${plugins.length} plugins: ${coreOsCount} core, ${defaultOnCount} default-on, ${optInSlugs.length} opt-in).`);
}

main();

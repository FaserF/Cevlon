// SPDX-License-Identifier: GPL-3.0-only
import {
  buildInAppDeepSearchItems,
  evaluateLocalInstantAnswer,
  fetchLiveInstantAnswer,
  looksLikeMathExpression,
  parseDirectUrl,
  rankSearchState,
  SearchPluginRegistry,
  UniversalSearchPersonalizer,
  type SearchScopeId,
  type UniversalSearchItem,
  type UniversalSearchState,
} from "@faserf/universal-search";
import { apiFetch } from "./api";

export {
  buildInAppDeepSearchItems,
  evaluateLocalInstantAnswer,
  fetchLiveInstantAnswer,
  looksLikeMathExpression,
  parseDirectUrl,
  rankSearchState,
  SearchPluginRegistry,
  UniversalSearchPersonalizer,
  type SearchScopeId,
  type UniversalSearchItem,
  type UniversalSearchState,
};

export const webSearchPersonalizer = new UniversalSearchPersonalizer({
  storageKey: "cevlon_search_habits_v1",
  apiBaseUrl: typeof window !== "undefined" ? window.location.origin : undefined,
});

export const webSearchPluginRegistry = new SearchPluginRegistry();
webSearchPluginRegistry.register({
  pluginSlug: "search-source-google",
  displayName: "Google & In-App Search",
  priority: 85,
  scopes: ["google", "ai"],
});
webSearchPluginRegistry.register({
  pluginSlug: "search-source-instant-answers",
  displayName: "Instant Answers",
  priority: 95,
  scopes: ["system"],
  supportsInstantAnswers: true,
});
webSearchPluginRegistry.register({
  pluginSlug: "search-source-local-files",
  displayName: "Files, Calendar & OS Settings",
  priority: 80,
  scopes: ["files", "settings"],
});
/**
 * Shared TypeScript mirror of `repo-template` Universal Search intelligence:
 * - Strict 4-char / 280ms debounce for external APIs (2-char / 200ms on explicit `/cmd`)
 * - Cusm bilingual DE/EN synonym & typo-tolerant scoring
 * - HA strict hidden/disabled/config/diagnostic + technical switch filtering
 * - QueryIntentRouter (Google AI vs Web vs Gemini vs HA Assist vs Hermes Chat)
 * - Media ranking (Movies/Series above single Episodes) & clean subtitle dedupe
 * - On-device habit/vector personalization synced with `/api/v1/search/signals|profile`
 */

export type WebSearchScope =
  | "all" | "apps" | "smart_home" | "scrum" | "hermes" | "integrations" | "settings" | "media" | "music" | "ai" | "google";

export type SearchActionKind = "ha_assist" | "google_ai" | "google_web" | "gemini" | "hermes_chat";

export interface ParsedWebQuery {
  raw: string;
  cleanQuery: string;
  scope: WebSearchScope;
  isExplicitCommand: boolean;
  showCommandPalette: boolean;
}

export interface SearchActionRecommendation {
  showBar: boolean;
  primary: SearchActionKind;
  actions: SearchActionKind[];
}

export const EXTERNAL_MIN_QUERY_LENGTH = 4;
export const EXTERNAL_DEBOUNCE_MS = 280;
export const EXPLICIT_EXTERNAL_MIN_QUERY_LENGTH = 2;
export const EXPLICIT_EXTERNAL_DEBOUNCE_MS = 200;

export const SLASH_COMMANDS: Array<{ command: string; scope: WebSearchScope; desc: string }> = [
  { command: "/ha", scope: "smart_home", desc: "Smart Home & Assist" },
  { command: "/scrum", scope: "scrum", desc: "Scrum board tasks" },
  { command: "/hermes", scope: "hermes", desc: "Hermes memory & wiki" },
  { command: "/wiki", scope: "hermes", desc: "OpenWiki pages" },
  { command: "/int", scope: "integrations", desc: "Configured integrations" },
  { command: "/med", scope: "media", desc: "Jellyfin & Video Hub" },
  { command: "/m", scope: "music", desc: "Music Hub tracks" },
  { command: "/set", scope: "settings", desc: "Settings & navigation" },
  { command: "/ai", scope: "ai", desc: "Ask Gemini / Hermes" },
  { command: "/g", scope: "google", desc: "Google Web Search" },
];

const COMMAND_ALIAS_MAP: Record<string, WebSearchScope> = {
  "/ha": "smart_home", "/h": "smart_home", "/home": "smart_home", "/licht": "smart_home",
  "/scrum": "scrum", "/task": "scrum", "/board": "scrum", "/kanban": "scrum",
  "/hermes": "hermes", "/wiki": "hermes", "/mem": "hermes", "/chat": "hermes",
  "/int": "integrations", "/hub": "integrations",
  "/med": "media", "/jf": "media", "/vid": "media", "/tv": "media",
  "/m": "music", "/mus": "music", "/song": "music",
  "/set": "settings", "/cfg": "settings", "/settings": "settings",
  "/ai": "ai", "/ask": "ai", "/gemini": "ai",
  "/g": "google", "/web": "google",
};

const SYNONYMS: Record<string, string[]> = {
  licht: ["light", "lamp", "lampe", "led"],
  light: ["licht", "lamp", "lampe"],
  einstellungen: ["settings", "config", "preferences"],
  settings: ["einstellungen", "config", "optionen"],
  filme: ["movies", "film", "cinema", "jellyfin"],
  movies: ["filme", "film", "cinema"],
  musik: ["music", "song", "lied", "album"],
  music: ["musik", "song", "lied"],
  scrum: ["kanban", "sprint", "task", "board", "aufgabe"],
  wiki: ["openwiki", "memory", "notiz", "wissen", "docs"],
  docs: ["documentation", "paperless", "wiki", "dokumente"],
};

const TECH_SWITCH_TOKENS = [
  "infisical", "update", "auto_update", "firmware", "reboot", "restart",
  "backup", "sync", "debug", "telemetry", "diagnostic", "watchdog",
  "heartbeat", "healthcheck", "docker", "container", "addon", "supervisor",
  "permit_join", "identify", "child_lock", "led_indicator", "beta",
];

const FRESH_WORDS = new Set([
  "wetter", "weather", "aktuell", "heute", "today", "morgen", "news", "nachrichten",
  "preis", "price", "kurs", "btc", "score", "stau", "bahn", "sbahn", "abfahrt",
  "öffnungszeiten", "jetzt", "now", "live", "2026", "2027",
]);

const HOME_WORDS = new Set([
  "schalte", "mach", "stelle", "dimme", "licht", "lampe", "heizung", "thermostat",
  "klima", "rollo", "szene", "timer", "wecker", "turn", "switch", "toggle", "lights",
]);

const COMPLEX_WORDS = new Set([
  "erkläre", "vergleiche", "warum", "schreibe", "analysiere", "plane", "debug",
  "refactor", "compare", "explain", "design", "analyze", "summarize", "summary",
]);

export function parseSearchQuery(raw: string, chipScope: WebSearchScope = "all"): ParsedWebQuery {
  const trimmed = raw.trim();
  if (!trimmed) return { raw, cleanQuery: "", scope: chipScope, isExplicitCommand: false, showCommandPalette: false };
  if (trimmed === "/") return { raw, cleanQuery: "", scope: "all", isExplicitCommand: true, showCommandPalette: true };
  if (trimmed.startsWith("/")) {
    const idx = trimmed.search(/\s/);
    const token = (idx >= 0 ? trimmed.slice(0, idx) : trimmed).toLowerCase();
    const rest = idx >= 0 ? trimmed.slice(idx + 1).trim() : "";
    const mapped = COMMAND_ALIAS_MAP[token];
    if (mapped) return { raw, cleanQuery: rest, scope: mapped, isExplicitCommand: true, showCommandPalette: false };
    return { raw, cleanQuery: trimmed, scope: chipScope, isExplicitCommand: true, showCommandPalette: true };
  }
  return { raw, cleanQuery: trimmed, scope: chipScope, isExplicitCommand: false, showCommandPalette: false };
}

export function shouldTriggerExternalSearch(parsed: ParsedWebQuery): boolean {
  if (parsed.showCommandPalette) return false;
  const len = parsed.cleanQuery.trim().length;
  if (parsed.isExplicitCommand) return len >= EXPLICIT_EXTERNAL_MIN_QUERY_LENGTH || (parsed.scope === "scrum" || parsed.scope === "hermes");
  return len >= EXTERNAL_MIN_QUERY_LENGTH;
}

export function externalDebounceMsFor(parsed: ParsedWebQuery): number {
  return parsed.isExplicitCommand ? EXPLICIT_EXTERNAL_DEBOUNCE_MS : EXTERNAL_DEBOUNCE_MS;
}

function boundedEditDistance(a: string, b: string, maxDist = 1): number {
  if (a === b) return 0;
  if (Math.abs(a.length - b.length) > maxDist) return maxDist + 1;
  let prev = Array.from({ length: b.length + 1 }, (_, i) => i);
  const curr = new Array<number>(b.length + 1);
  for (let i = 1; i <= a.length; i++) {
    curr[0] = i;
    let rowMin = curr[0];
    for (let j = 1; j <= b.length; j++) {
      const cost = a[i - 1] === b[j - 1] ? 0 : 1;
      curr[j] = Math.min(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost);
      if (curr[j] < rowMin) rowMin = curr[j];
    }
    if (rowMin > maxDist) return maxDist + 1;
    prev = [...curr];
  }
  return prev[b.length];
}

export function scoreCusmMatch(query: string, label: string, keywords = "", description = ""): number {
  const q = query.trim().toLowerCase();
  if (!q) return 0;
  const norm = label.toLowerCase();
  const kw = `${keywords} ${description}`.toLowerCase();
  const labelTokens = norm.split(/[\s\-_/.,:;()]+/).filter(Boolean);
  if (norm === q) return 128;
  if (norm.startsWith(q)) return 114;
  if (labelTokens.some((t) => t.startsWith(q))) return 104;
  if (norm.includes(q)) return 92;
  const words = q.split(/\s+/).filter(Boolean);
  for (const w of words) {
    for (const v of [w, ...(SYNONYMS[w] ?? [])]) {
      if (norm.includes(v)) return 78;
      if (kw.includes(v)) return 68;
    }
    if (w.length >= 4 && labelTokens.some((t) => t.length >= 3 && boundedEditDistance(w, t, 1) <= 1)) {
      return 64;
    }
  }
  return 0;
}

export function isSearchableHaEntity(ent: {
  entity_id: string;
  name?: string;
  hidden_by?: string | null;
  disabled_by?: string | null;
  entity_category?: string | null;
  restored?: boolean;
}): boolean {
  if (ent.restored || ent.hidden_by || ent.disabled_by) return false;
  const cat = (ent.entity_category ?? "").toLowerCase();
  if (cat === "config" || cat === "diagnostic") return false;
  const domain = ent.entity_id.split(".")[0];
  if (domain === "switch") {
    const n = (ent.name ?? "").toLowerCase();
    const id = ent.entity_id.toLowerCase();
    if (n.includes(":/") || n.includes("prod:") || n.includes("staging:")) return false;
    if (TECH_SWITCH_TOKENS.some((tok) => n.includes(tok) || id.includes(tok))) return false;
  }
  return true;
}

export function rankMediaScore(query: string, title: string, mediaType = "", seriesName = ""): number {
  const base = scoreCusmMatch(query, title, `${seriesName} ${mediaType}`);
  const t = mediaType.toLowerCase();
  const prior = t === "movie" || t === "series" ? 18 : t === "episode" ? -16 : 0;
  return Math.max(10, (base || 48) + prior);
}

export function cleanMediaSubtitle(seriesName?: string, mediaType?: string, year?: number | string | null): string {
  return [seriesName, mediaType, year ? String(year) : ""].filter((p) => Boolean(p && p.trim().toLowerCase() !== "cinema")).join(" · ");
}

export function recommendSearchActions(parsed: ParsedWebQuery, hasLocalResults: boolean, isLoading: boolean): SearchActionRecommendation {
  const clean = parsed.cleanQuery.trim();
  const showBar =
    parsed.scope === "ai" ||
    parsed.scope === "google" ||
    (parsed.isExplicitCommand && parsed.scope === "smart_home") ||
    clean.length >= EXTERNAL_MIN_QUERY_LENGTH ||
    (clean.length > 0 && !hasLocalResults && !isLoading);
  if (!showBar) return { showBar: false, primary: "google_ai", actions: [] };
  if (parsed.scope === "smart_home") return { showBar: true, primary: "ha_assist", actions: ["ha_assist", "hermes_chat"] };
  if (parsed.scope === "ai") return { showBar: true, primary: "gemini", actions: ["gemini", "ha_assist", "hermes_chat"] };
  if (parsed.scope === "google") return { showBar: true, primary: "google_web", actions: ["google_web", "google_ai"] };

  const tokens = clean.toLowerCase().split(/[\s,.;:!?]+/).filter(Boolean);
  if (tokens.some((t) => FRESH_WORDS.has(t)) || clean.toLowerCase().includes("s-bahn")) {
    return { showBar: true, primary: "google_web", actions: ["google_web", "google_ai"] };
  }
  if (tokens.some((t) => HOME_WORDS.has(t))) {
    return { showBar: true, primary: "ha_assist", actions: ["ha_assist", tokens.length >= 6 ? "hermes_chat" : "google_ai"] };
  }
  if (tokens.length >= 5 || clean.length >= 35 || tokens.some((t) => COMPLEX_WORDS.has(t))) {
    return { showBar: true, primary: "gemini", actions: ["gemini", "ha_assist", "hermes_chat"] };
  }
  return { showBar: true, primary: "google_ai", actions: ["google_ai", "google_web"] };
}

export function recordSearchSelectionSignal(item: { id: string; group: string; title: string; subtitle?: string }, query: string): void {
  try {
    const key = "cevlon_search_habits_v1";
    const raw = typeof localStorage !== "undefined" ? localStorage.getItem(key) : null;
    const data: Record<string, number> = raw ? JSON.parse(raw) : {};
    data[item.id] = (data[item.id] ?? 0) + 1;
    if (typeof localStorage !== "undefined") localStorage.setItem(key, JSON.stringify(data));
  } catch {
    // ignore storage quota errors
  }
  if (typeof fetch !== "function") return;
  void apiFetch("/api/v1/search/signals", {
    method: "POST",
    body: JSON.stringify({
      item_id: item.id,
      scope_id: item.group.toLowerCase(),
      title: item.title,
      subtitle: item.subtitle ?? "",
      query,
      hour_of_day: new Date().getHours(),
      context_mode: "home",
    }),
  }).catch(() => undefined);
}

export function readLocalHabitBoost(itemId: string): number {
  try {
    const raw = typeof localStorage !== "undefined" ? localStorage.getItem("cevlon_search_habits_v1") : null;
    if (!raw) return 0;
    const data = JSON.parse(raw) as Record<string, number>;
    return Math.min(20, (data[itemId] ?? 0) * 3);
  } catch {
    return 0;
  }
}

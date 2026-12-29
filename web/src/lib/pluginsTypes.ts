export type PluginCategory = "builtin" | "github" | "ai" | "audio";
export type PluginKind =
  | "virtual_app"
  | "interface"
  | "system_feature"
  | "media_provider"
  | "audio_provider"
  | "autonomous_assistant"
  | "notification_source"
  | "official"
  | "community";

export const PLUGIN_KIND_LABELS: Record<PluginKind, string> = {
  virtual_app: "Virtual App",
  interface: "Interface",
  system_feature: "System Feature",
  media_provider: "Media Provider",
  audio_provider: "Audio Provider",
  autonomous_assistant: "Autonomous Assistant",
  notification_source: "Notification Source",
  official: "Official",
  community: "Community",
};

export function formatPluginKindLabel(kind?: string): string | undefined {
  if (!kind) return undefined;
  const key = kind.trim().toLowerCase() as PluginKind;
  return PLUGIN_KIND_LABELS[key] ?? kind;
}

export type PluginPlatformId = "android_tv" | "android_phone" | "windows" | "web";
export type PluginAvailability = "default_on" | "opt_in";
export type PluginPlatformCapability = "native" | "remote_relay" | "unsupported";
export type PluginStoreFilter =
  | "all"
  | "virtual_apps"
  | "interfaces"
  | "system"
  | "media_audio"
  | "community_ai";

export const ALL_PLATFORMS: PluginPlatformId[] = ["android_tv", "android_phone", "windows", "web"];

export interface PluginSchemaField {
  key: string;
  label: string;
  type: string;
  default?: unknown;
  placeholder?: string;
}

export interface PluginSettingsPlacementMeta {
  target_group?: string;
  mount_mode?: string;
  order?: number;
  title?: string;
  subtitle?: string;
  icon_key?: string;
  keywords?: string[];
}

export function parsePluginSchemaMap(raw: Record<string, unknown>): Record<string, string> | undefined {
  const src =
    raw.settings_schema && typeof raw.settings_schema === "object" && !Array.isArray(raw.settings_schema)
      ? (raw.settings_schema as Record<string, unknown>)
      : raw.schema && typeof raw.schema === "object" && !Array.isArray(raw.schema)
        ? (raw.schema as Record<string, unknown>)
        : undefined;
  if (!src) return undefined;
  const out: Record<string, string> = {};
  for (const [k, v] of Object.entries(src)) out[k] = typeof v === "string" ? v : String(v ?? "str");
  return Object.keys(out).length > 0 ? out : undefined;
}

export function parsePluginPlacement(raw: unknown): PluginSettingsPlacementMeta | string | undefined {
  if (typeof raw === "string") return raw.trim() || undefined;
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) return undefined;
  const p = raw as Record<string, unknown>;
  const out: PluginSettingsPlacementMeta = {};
  if (typeof p.target_group === "string" && p.target_group.trim()) out.target_group = p.target_group.trim();
  if (typeof p.mount_mode === "string" && p.mount_mode.trim()) out.mount_mode = p.mount_mode.trim();
  if (typeof p.order === "number" && Number.isFinite(p.order)) out.order = p.order;
  if (typeof p.title === "string" && p.title.trim()) out.title = p.title.trim();
  if (typeof p.subtitle === "string" && p.subtitle.trim()) out.subtitle = p.subtitle.trim();
  if (typeof p.icon_key === "string" && p.icon_key.trim()) out.icon_key = p.icon_key.trim();
  if (Array.isArray(p.keywords)) out.keywords = p.keywords.map(String).filter(Boolean);
  return Object.keys(out).length > 0 ? out : undefined;
}

export interface PluginChangelogEntry {
  date: string;
  sha: string;
  short_sha: string;
  subject: string;
  type: string;
  commit_url?: string;
}

export interface PluginCatalogMeta {
  updated_at?: string;
  created_at?: string;
  commit_count?: number;
  changelog?: PluginChangelogEntry[];
  docs_markdown?: string;
  store_url?: string;
  docs_url?: string;
  source_url?: string;
  issues_url?: string;
  my_url?: string;
  app_link?: string;
}

export const PUBLIC_STORE_BASE = "https://faserf.github.io/Cevlon";
export const PUBLIC_REPO_BASE = "https://github.com/FaserF/Cevlon";

export function buildPluginStoreUrl(slug: string): string {
  return `${PUBLIC_STORE_BASE}/store/${encodeURIComponent(slug)}/`;
}
export function buildPluginDocsUrl(slug: string): string {
  return buildPluginStoreUrl(slug);
}
export function buildPluginSourceUrl(slug: string): string {
  return `${PUBLIC_REPO_BASE}/tree/main/plugins/${encodeURIComponent(slug)}`;
}
export function buildPluginMyLink(slug: string): string {
  return `${PUBLIC_STORE_BASE}/my/?redirect=plugin&slug=${encodeURIComponent(slug)}`;
}
export function buildPluginAppLink(slug: string): string {
  return `faserf-app://store/plugin/${encodeURIComponent(slug)}`;
}
export function buildPwaConnectUrl(origin?: string): string {
  const base = origin ?? (typeof window !== "undefined" ? window.location.origin : "");
  return `${PUBLIC_STORE_BASE}/my/?set_instance=${encodeURIComponent(base)}`;
}

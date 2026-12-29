// SPDX-License-Identifier: GPL-3.0-only
/**
 * Local bridge mirroring Wave 1D `@faserf/ui-core` contracts until the
 * updated npm version is published. Keep in sync with
 * `repo-template/frontend-template/ui-core/src/{settings-pillars,plugin-settings,tv-inline-preview}.ts`.
 */

export type UnifiedSettingsGroupId =
  | "os_settings"
  | "general"
  | "appearance"
  | "connections"
  | "plugins_updates"
  | "advanced";

export type SettingsPlatform = "android_tv" | "android_phone" | "windows_desktop" | "web_pwa";

export interface SettingsTopPillarSpec {
  id: UnifiedSettingsGroupId;
  label: string;
  iconKey: string;
  order: number;
  supportsBadge?: boolean;
  badgeCount?: number;
  legacySectionIds?: readonly string[];
}

export function getUnifiedSettingsGroupsForPlatform(
  platform: SettingsPlatform = "web_pwa",
): SettingsTopPillarSpec[] {
  const groups: SettingsTopPillarSpec[] = [];
  if (platform !== "web_pwa") {
    groups.push({ id: "os_settings", label: "System Settings", iconKey: "android_settings", order: 0 });
  }
  groups.push(
    { id: "general", label: "General", iconKey: "general", order: 1, legacySectionIds: ["launcher_settings"] },
    { id: "appearance", label: "Appearance", iconKey: "appearance", order: 2, legacySectionIds: ["in_app_settings"] },
    { id: "connections", label: "Connections", iconKey: "connections", order: 3 },
    {
      id: "plugins_updates",
      label: "Plugins & Updates",
      iconKey: "plugins_updates",
      order: 4,
      supportsBadge: true,
      legacySectionIds: ["plugins", "updates", "store_plugins", "plugins_extensions"],
    },
    { id: "advanced", label: "Advanced", iconKey: "advanced", order: 5, legacySectionIds: ["about", "updates_about"] },
  );
  return groups;
}

export const UNIFIED_WEB_SETTINGS_GROUPS: readonly SettingsTopPillarSpec[] =
  getUnifiedSettingsGroupsForPlatform("web_pwa");

export type PluginSettingsMountMode = "group_section" | "module_card" | "inline_entry";

export type PluginSettingsEntryKind =
  | "toggle"
  | "single_choice"
  | "slider"
  | "text_input"
  | "secret_input"
  | "list_input"
  | "action"
  | "status_pill";

export interface PluginSettingsChoiceOption {
  value: string;
  label: string;
}

export interface PluginSettingsPlacement {
  targetGroup: UnifiedSettingsGroupId;
  mountMode?: PluginSettingsMountMode;
  order?: number;
  sectionTitle?: string;
  iconKey?: string;
}

export interface PluginSettingsEntry {
  id: string;
  kind: PluginSettingsEntryKind;
  label: string;
  description?: string;
  value?: unknown;
  defaultValue?: unknown;
  options?: readonly PluginSettingsChoiceOption[];
  min?: number;
  max?: number;
  step?: number;
  required?: boolean;
  secret?: boolean;
  actionId?: string;
  statusTone?: "ok" | "warn" | "err" | "muted";
}

export interface PluginSettingsContribution {
  slug: string;
  displayName?: string;
  version?: string;
  isCommunityPlugin?: boolean;
  placement: PluginSettingsPlacement;
  entries: readonly PluginSettingsEntry[];
}

export interface PluginMountPolicyResult {
  allowed: boolean;
  targetGroup: UnifiedSettingsGroupId;
  originalGroup: UnifiedSettingsGroupId;
  order: number;
  isCommunityPlugin: boolean;
  blockedReasons: string[];
  contribution: PluginSettingsContribution;
}

export const PLUGIN_MOUNT_RULES = {
  allowedCommunityGroups: ["general", "appearance", "connections", "plugins_updates", "advanced"] as const,
  forbiddenGroups: ["os_settings"] as const,
  communityMinOrder: 100,
} as const;

const ALLOWED_COMMUNITY_SET = new Set<string>(PLUGIN_MOUNT_RULES.allowedCommunityGroups);
const FORBIDDEN_GROUP_SET = new Set<string>(PLUGIN_MOUNT_RULES.forbiddenGroups);

function normalizeSlug(slug: string): string {
  return slug.trim().toLowerCase().replace(/[^a-z0-9_-]+/g, "-").replace(/^-+|-+$/g, "");
}

export function namespacePluginSettingId(slug: string, id: string): string {
  const cleanSlug = normalizeSlug(slug) || "unknown";
  const cleanId = id.trim();
  const prefix = `plugin:${cleanSlug}:`;
  return cleanId.startsWith(prefix) ? cleanId : `${prefix}${cleanId}`;
}

export function enforcePluginMountPolicy(
  contribution: PluginSettingsContribution,
): PluginMountPolicyResult {
  const isCommunity = contribution.isCommunityPlugin !== false;
  const originalGroup = contribution.placement.targetGroup;
  let targetGroup: UnifiedSettingsGroupId = originalGroup;
  let order =
    typeof contribution.placement.order === "number" && Number.isFinite(contribution.placement.order)
      ? Math.trunc(contribution.placement.order)
      : PLUGIN_MOUNT_RULES.communityMinOrder;
  const blockedReasons: string[] = [];

  if (isCommunity) {
    if (FORBIDDEN_GROUP_SET.has(originalGroup) || !ALLOWED_COMMUNITY_SET.has(originalGroup)) {
      blockedReasons.push(`Community plugin cannot mount into forbidden group "${originalGroup}"`);
      targetGroup = "connections";
    }
    if (order < PLUGIN_MOUNT_RULES.communityMinOrder) {
      blockedReasons.push(`Community plugin order ${order} clamped to minimum ${PLUGIN_MOUNT_RULES.communityMinOrder}`);
      order = PLUGIN_MOUNT_RULES.communityMinOrder;
    }
  }

  return {
    allowed: blockedReasons.length === 0,
    targetGroup,
    originalGroup,
    order,
    isCommunityPlugin: isCommunity,
    blockedReasons,
    contribution: {
      ...contribution,
      isCommunityPlugin: isCommunity,
      placement: { ...contribution.placement, targetGroup, order },
      entries: contribution.entries.map((e) => ({ ...e, id: namespacePluginSettingId(contribution.slug, e.id) })),
    },
  };
}

export function mergePluginSettingsIntoGroups(
  groups: readonly SettingsTopPillarSpec[],
  contributions: readonly PluginSettingsContribution[],
): Array<SettingsTopPillarSpec & { pluginContributions: PluginSettingsContribution[] }> {
  const buckets = new Map<UnifiedSettingsGroupId, PluginSettingsContribution[]>();
  const groupIds = new Set<string>(groups.map((g) => g.id));
  for (const g of groups) buckets.set(g.id, []);

  for (const raw of contributions) {
    const res = enforcePluginMountPolicy(raw);
    const target = groupIds.has(res.targetGroup) ? res.targetGroup : "connections";
    buckets.get(target)?.push(res.contribution);
  }
  for (const list of buckets.values()) {
    list.sort((a, b) => {
      const diff = (a.placement.order ?? PLUGIN_MOUNT_RULES.communityMinOrder) - (b.placement.order ?? PLUGIN_MOUNT_RULES.communityMinOrder);
      return diff !== 0 ? diff : a.slug.localeCompare(b.slug);
    });
  }
  return groups.map((g) => ({ ...g, pluginContributions: buckets.get(g.id) ?? [] }));
}

function humanizeKey(key: string): string {
  return key.replace(/[_-]+/g, " ").replace(/\b\w/g, (c) => c.toUpperCase()).trim();
}

export function schemaOptionsToPluginSettingsEntries(
  schema: Record<string, string>,
  options: Record<string, unknown> = {},
  secrets: Record<string, unknown> = {},
): PluginSettingsEntry[] {
  return Object.entries(schema).map(([key, rawType]) => {
    const trimmed = String(rawType ?? "str").trim();
    const optional = trimmed.endsWith("?");
    const spec = optional ? trimmed.slice(0, -1).trim() : trimmed;
    const lower = spec.toLowerCase();
    const label = humanizeKey(key);
    const required = !optional;
    const value = options[key];

    if (lower === "bool" || lower === "boolean") return { id: key, kind: "toggle", label, value, required };
    if (lower === "password" || lower === "secret") {
      return { id: key, kind: "secret_input", label, value: key in secrets ? secrets[key] : value, required, secret: true };
    }
    const listMatch = /^list\((.+)\)$/i.exec(spec);
    if (listMatch) {
      const inner = listMatch[1].trim();
      if (inner.includes("|")) {
        return {
          id: key,
          kind: "single_choice",
          label,
          value,
          options: inner.split("|").map((c) => c.trim()).filter(Boolean).map((c) => ({ value: c, label: humanizeKey(c) })),
          required,
        };
      }
      return { id: key, kind: "list_input", label, value, required };
    }
    if (spec.startsWith("[") && spec.endsWith("]") || Array.isArray(value)) {
      return { id: key, kind: "list_input", label, value, required };
    }
    const rangeMatch = /^(int|float)\(\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*\)$/i.exec(spec);
    if (rangeMatch) {
      return {
        id: key,
        kind: "slider",
        label,
        value,
        min: Number(rangeMatch[2]),
        max: Number(rangeMatch[3]),
        step: rangeMatch[1].toLowerCase() === "float" ? 0.1 : 1,
        required,
      };
    }
    if (lower === "int" || lower === "float" || lower === "number") {
      return { id: key, kind: "slider", label, value, step: lower === "int" ? 1 : 0.1, required };
    }
    return { id: key, kind: "text_input", label, value, required };
  });
}

export type TvPreviewDwellMode = "fast" | "normal" | "relaxed";
export type TvPreviewSurface = "hero" | "cover";

export interface TvInlinePreviewRequest {
  id: string;
  surface?: TvPreviewSurface;
  streamUrl?: string;
  deepLink?: string;
  isTrailer?: boolean;
  startPositionMs?: number;
}

export interface TvInlinePreviewSpec {
  dwellMode?: TvPreviewDwellMode;
  enabled?: boolean;
  isTv?: boolean;
  reducedMotion?: boolean;
  onStart?: (req: TvInlinePreviewRequest) => void;
  onStop?: (id: string, handoffPositionMs: number) => void;
  setTimer?: (cb: () => void, ms: number) => unknown;
  clearTimer?: (handle: unknown) => void;
}

const HERO_DWELL_MS: Record<TvPreviewDwellMode, number> = { fast: 450, normal: 650, relaxed: 1000 };
const COVER_DWELL_MS: Record<TvPreviewDwellMode, number> = { fast: 650, normal: 900, relaxed: 1300 };

export function getHeroDwellMs(mode: TvPreviewDwellMode = "normal"): number {
  return HERO_DWELL_MS[mode];
}

export function getCoverDwellMs(mode: TvPreviewDwellMode = "normal"): number {
  return COVER_DWELL_MS[mode];
}

export function buildFullscreenContinueUrl(
  baseDeepLink: string,
  startPositionMs: number,
  isTrailer = false,
): string {
  const cleanUrl = baseDeepLink.trim();
  const pos = Math.max(0, Math.floor(Number.isFinite(startPositionMs) ? startPositionMs : 0));
  if (!cleanUrl || isTrailer || pos <= 0) return cleanUrl;
  const hashIdx = cleanUrl.indexOf("#");
  const withoutHash = hashIdx >= 0 ? cleanUrl.slice(0, hashIdx) : cleanUrl;
  const hash = hashIdx >= 0 ? cleanUrl.slice(hashIdx) : "";
  const sep = withoutHash.includes("?") ? "&" : "?";
  return `${withoutHash}${sep}startMs=${pos}${hash}`;
}

export class TvInlinePreviewCoordinator {
  private dwellMode: TvPreviewDwellMode;
  private enabled: boolean;
  private isTv: boolean;
  private reducedMotionOverride: boolean | undefined;
  private onStart?: (req: TvInlinePreviewRequest) => void;
  private onStop?: (id: string, handoffPositionMs: number) => void;
  private setTimer: (cb: () => void, ms: number) => unknown;
  private clearTimer: (handle: unknown) => void;
  private pendingTimer: unknown = null;
  private pendingRequest: TvInlinePreviewRequest | null = null;
  private activeRequest: TvInlinePreviewRequest | null = null;
  private positionMs = 0;
  private isPlaying = false;
  private detachListeners: (() => void) | null = null;

  constructor(spec: TvInlinePreviewSpec = {}) {
    this.dwellMode = spec.dwellMode ?? "normal";
    this.enabled = spec.enabled ?? true;
    this.isTv = spec.isTv ?? false;
    this.reducedMotionOverride = spec.reducedMotion;
    this.onStart = spec.onStart;
    this.onStop = spec.onStop;
    this.setTimer = spec.setTimer ?? ((cb, ms) => globalThis.setTimeout(cb, ms));
    this.clearTimer = spec.clearTimer ?? ((handle) => globalThis.clearTimeout(handle as ReturnType<typeof setTimeout>));
  }

  private isReducedMotion(): boolean {
    if (typeof this.reducedMotionOverride === "boolean") return this.reducedMotionOverride;
    return typeof window !== "undefined" && typeof window.matchMedia === "function"
      ? window.matchMedia("(prefers-reduced-motion: reduce)").matches
      : false;
  }

  configure(spec: Partial<Pick<TvInlinePreviewSpec, "dwellMode" | "enabled" | "isTv" | "reducedMotion">>): void {
    if (spec.dwellMode !== undefined) this.dwellMode = spec.dwellMode;
    if (spec.enabled !== undefined) this.enabled = spec.enabled;
    if (spec.isTv !== undefined) this.isTv = spec.isTv;
    if ("reducedMotion" in spec) this.reducedMotionOverride = spec.reducedMotion;
    if (!this.enabled || !this.isTv || this.isReducedMotion()) this.stop();
  }

  private clearPendingTimer(): void {
    if (this.pendingTimer !== null) {
      this.clearTimer(this.pendingTimer);
      this.pendingTimer = null;
    }
    this.pendingRequest = null;
  }

  requestPreview(req: TvInlinePreviewRequest): boolean {
    this.clearPendingTimer();
    if (!this.isTv || !this.enabled || this.isReducedMotion() || !req.id.trim()) {
      if (this.activeRequest) this.stop();
      return false;
    }
    if (this.activeRequest && this.activeRequest.id !== req.id) this.stop();
    if (this.activeRequest?.id === req.id && this.isPlaying) return true;
    const dwellMs = req.surface === "hero" ? getHeroDwellMs(this.dwellMode) : getCoverDwellMs(this.dwellMode);
    this.pendingRequest = req;
    this.pendingTimer = this.setTimer(() => {
      const target = this.pendingRequest;
      this.pendingTimer = null;
      this.pendingRequest = null;
      if (!target || !this.isTv || !this.enabled || this.isReducedMotion()) return;
      this.activeRequest = target;
      this.positionMs = Math.max(0, Math.floor(target.startPositionMs ?? 0));
      this.isPlaying = true;
      this.onStart?.(target);
    }, dwellMs);
    return true;
  }

  cancelFocus(id?: string): void {
    if (!id || this.pendingRequest?.id === id) this.clearPendingTimer();
    if (!id || this.activeRequest?.id === id) this.stop();
  }

  reportPositionMs(ms: number): void {
    if (this.activeRequest && Number.isFinite(ms)) this.positionMs = Math.max(0, Math.floor(ms));
  }

  captureHandoffPositionMs(): number {
    return !this.activeRequest || this.activeRequest.isTrailer ? 0 : this.positionMs;
  }

  stop(): number {
    this.clearPendingTimer();
    const handoff = this.captureHandoffPositionMs();
    const prev = this.activeRequest;
    this.activeRequest = null;
    this.isPlaying = false;
    this.positionMs = 0;
    if (prev) this.onStop?.(prev.id, handoff);
    return handoff;
  }

  getState() {
    return { activeId: this.activeRequest?.id ?? null, pendingId: this.pendingRequest?.id ?? null, request: this.activeRequest, positionMs: this.positionMs, isPlaying: this.isPlaying };
  }

  attachAutoReleaseListeners(win: (Window & typeof globalThis) | undefined = globalThis.window, doc: Document | undefined = globalThis.document): void {
    this.detachAutoReleaseListeners();
    if (!win && !doc) return;
    const onBlur = () => this.stop();
    const onVis = () => { if (doc?.hidden) this.stop(); };
    win?.addEventListener("blur", onBlur);
    doc?.addEventListener("visibilitychange", onVis);
    this.detachListeners = () => {
      win?.removeEventListener("blur", onBlur);
      doc?.removeEventListener("visibilitychange", onVis);
      this.detachListeners = null;
    };
  }

  detachAutoReleaseListeners(): void {
    this.detachListeners?.();
  }

  dispose(): void {
    this.detachAutoReleaseListeners();
    this.stop();
  }
}

let sharedCoordinator: TvInlinePreviewCoordinator | null = null;

export function getSharedTvInlinePreviewCoordinator(): TvInlinePreviewCoordinator {
  if (!sharedCoordinator) sharedCoordinator = new TvInlinePreviewCoordinator();
  return sharedCoordinator;
}

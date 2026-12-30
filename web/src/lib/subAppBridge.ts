// SPDX-License-Identifier: GPL-3.0-only
/**
 * Thin consumer wrapper delegating sub-app context resolution and badge syncing
 * to `@faserf/pwa-core`, sourcing canonical routes from `server/subapps_catalog.json`
 * (synced with `repo-template/contracts/virtual-subapps.v1.json`).
 */
import {
  clearAppBadgeCount,
  resolveSubAppContext as coreResolveSubAppContext,
  setAppBadgeCount,
  type InjectedSubAppGlobal,
  type ResolvedSubAppContext as CoreResolvedSubAppContext,
  type VirtualSubAppSpec,
} from "@faserf/pwa-core";
import catalogJson from "../../../server/subapps_catalog.json";
import { apiFetch } from "./api";
import type { AppRouteId, MediaSuiteTab } from "./routeResolver";

export type SubAppSpec = Omit<VirtualSubAppSpec, "webRoute"> & { webRoute: AppRouteId };
export type { InjectedSubAppGlobal };
export type ResolvedSubAppContext = Omit<CoreResolvedSubAppContext, "subApp"> & {
  subApp: SubAppSpec | null;
};

export interface SubAppPublicConfig {
  baseDomain: string | null;
  launcherOrigin: string | null;
  ssoEnabled: boolean;
  domains: Record<string, string>;
  links: Record<string, string>;
  activeSubAppId?: string | null;
}

const rawCatalog = catalogJson as { apps: SubAppSpec[]; pluginSubApps: SubAppSpec[] };
export const ALL_SUBAPPS: readonly SubAppSpec[] = [...rawCatalog.apps, ...rawCatalog.pluginSubApps];

export const SHARED_MEDIA_TABS: ReadonlySet<string> = new Set<string>([
  "discover", "cinema", "video", "streaming", "live_offline", "search", "library",
  "radio", "accounts", "vault", "samples", "podcasts", "tv_studio",
]);

export function findSubAppById(id?: string | null): SubAppSpec | null {
  if (!id) return null;
  const key = id.trim().toLowerCase();
  return ALL_SUBAPPS.find((a) => a.id === key) ?? null;
}

export function findSubAppBySlug(slug?: string | null): SubAppSpec | null {
  if (!slug) return null;
  const key = slug.trim().toLowerCase();
  return ALL_SUBAPPS.find((a) => a.pwaSubdomainSlug.toLowerCase() === key) ?? null;
}

export function mapSubAppMediaTab(spec: SubAppSpec): MediaSuiteTab | null {
  if (spec.webRoute !== "media") return null;
  return spec.webTab && SHARED_MEDIA_TABS.has(spec.webTab) ? (spec.webTab as MediaSuiteTab) : "discover";
}

export function resolveSubAppContext(options?: {
  hostname?: string;
  pathname?: string;
  search?: string;
  injected?: InjectedSubAppGlobal | null;
  baseDomain?: string | null;
  domains?: Record<string, string>;
}): ResolvedSubAppContext {
  const res = coreResolveSubAppContext({
    hostname: options?.hostname,
    pathname: options?.pathname,
    search: options?.search,
    injected: options?.injected,
    baseDomain: options?.baseDomain,
    subappDomains: options?.domains,
  });
  return {
    ...res,
    subApp: res.subApp ? (findSubAppById(res.subApp.id) ?? (res.subApp as SubAppSpec)) : null,
  };
}

export async function fetchSubAppConfig(): Promise<SubAppPublicConfig | null> {
  try {
    const resp = await apiFetch("./api/v1/subapps/config");
    if (!resp.ok) return null;
    return (await resp.json()) as SubAppPublicConfig;
  } catch {
    return null;
  }
}

export function syncSubAppBadge(count: number): void {
  void (count > 0 ? setAppBadgeCount(count) : clearAppBadgeCount());
}

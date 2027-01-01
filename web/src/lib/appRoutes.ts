// SPDX-License-Identifier: GPL-3.0-only
import type { AppRouteId } from "./routeResolver";
import type { UnifiedSettingsGroupId } from "./uiCoreContracts";

export type PluginsHubTab = "updates" | "installed" | "marketplace";

export interface SettingsNavigationTarget {
  route: AppRouteId;
  pillar: UnifiedSettingsGroupId;
  hubTab: PluginsHubTab;
}

/**
 * Resolves legacy standalone routes (`plugins`, `updates`) into the canonical
 * Settings pillar (`plugins_updates`) and embedded hub tab.
 */
export function resolveCanonicalRoute(rawRoute: AppRouteId | "updates"): SettingsNavigationTarget | null {
  if (rawRoute === "plugins") {
    return { route: "settings", pillar: "plugins_updates", hubTab: "installed" };
  }
  if (rawRoute === "updates") {
    return { route: "settings", pillar: "plugins_updates", hubTab: "updates" };
  }
  return null;
}

export function isRouteAllowedWhenHidden(
  route: AppRouteId,
  flags: { mediaEnabled: boolean; hermesEnabled: boolean; commsEnabled: boolean; appsEnabled: boolean },
): boolean {
  if (
    route === "home" ||
    route === "plugins" ||
    route === "switchcraft" ||
    route === "nexscore" ||
    route === "smarthome" ||
    route === "settings" ||
    route === "about" ||
    route === "routines" ||
    route === "tv_studio"
  ) {
    return true;
  }
  if (route === "media") return flags.mediaEnabled;
  if (route === "hermes") return flags.hermesEnabled;
  if (route === "comms") return flags.commsEnabled;
  if (route === "apps" || route === "antigravity") return flags.appsEnabled;
  return true;
}

export function buildEntityPills(entities?: Record<string, string>) {
  if (!entities) return [];
  return Object.entries(entities).map(([entity_id, state]) => ({
    entity_id,
    friendly_name: entity_id.split(".").pop()?.replaceAll("_", " "),
    state,
  }));
}

export function readTvPairTokenFromUrl(): string | null {
  if (typeof window === "undefined") return null;
  return new URLSearchParams(window.location.search).get("tv_pair")?.trim() || null;
}

export function clearTvPairTokenFromUrl(): void {
  if (typeof window === "undefined") return;
  const url = new URL(window.location.href);
  url.searchParams.delete("tv_pair");
  window.history.replaceState(window.history.state, "", url.toString());
}

export function resolveInitialNexScoreGuest(): { roomCode: string; guestToken: string } | null {
  if (typeof window === "undefined") return null;
  const params = new URLSearchParams(window.location.search);
  const roomCode = params.get("nexscore_room")?.trim();
  const guestToken = params.get("guest_token")?.trim();
  return roomCode && guestToken ? { roomCode, guestToken } : null;
}

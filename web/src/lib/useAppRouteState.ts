// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";
import { isEditableTarget, matchesShortcutEvent } from "@faserf/pwa-core";
import { resolveCanonicalRoute, type PluginsHubTab } from "./appRoutes";
import {
  extractScrumIssueKeyFromHash,
  formatRouteHash,
  parseHashRoute,
  resolveInitialShellContext,
  type AppRouteId,
  type InitialShellContext,
  type MediaSuiteTab,
} from "./routeResolver";
import type { UnifiedSettingsGroupId } from "./uiCoreContracts";

export function useAppRouteState(
  initialCtx: InitialShellContext,
  handlers: {
    onTogglePalette: () => void;
    onToggleShortcuts: () => void;
  },
) {
  const initialRedirect = resolveCanonicalRoute(initialCtx.initialRoute);
  const [route, setRouteState] = useState<AppRouteId>(initialRedirect?.route ?? initialCtx.initialRoute);
  const [settingsPillar, setSettingsPillar] = useState<UnifiedSettingsGroupId>(initialRedirect?.pillar ?? "general");
  const [pluginsHubTab, setPluginsHubTab] = useState<PluginsHubTab>(initialRedirect?.hubTab ?? "updates");
  const [pluginSlugParam, setPluginSlugParam] = useState<string | null>(initialCtx.initialPluginSlug ?? null);
  const [installRepoParam, setInstallRepoParam] = useState<string | null>(initialCtx.initialInstallRepoUrl ?? null);
  const [subAppTab, setSubAppTab] = useState<string | null>(initialCtx.initialSubAppTab ?? null);
  const [mediaTab, setMediaTab] = useState<MediaSuiteTab>(initialCtx.initialMediaTab);
  const [scrumIssueKey, setScrumIssueKey] = useState<string | null>(() =>
    typeof window !== "undefined" ? extractScrumIssueKeyFromHash(window.location.hash) : null,
  );

  const setRoute = useCallback((next: AppRouteId) => {
    if (next !== "scrum") setScrumIssueKey(null);
    const redirected = resolveCanonicalRoute(next);
    if (redirected) {
      setSettingsPillar(redirected.pillar);
      setPluginsHubTab(redirected.hubTab);
      setRouteState(redirected.route);
      return;
    }
    setRouteState(next);
  }, []);

  const goMedia = useCallback(
    (tab: MediaSuiteTab) => {
      setMediaTab(tab);
      setRoute("media");
    },
    [setRoute],
  );

  useEffect(() => {
    const onHashChange = () => {
      const next = resolveInitialShellContext();
      const rawHash = window.location.hash.toLowerCase();
      if (next.initialRoute !== "home" || !rawHash || rawHash === "#" || rawHash === "#/" || rawHash.startsWith("#home") || rawHash.startsWith("#/home")) {
        setRoute(next.initialRoute);
      }
      if (next.initialPluginSlug) setPluginSlugParam(next.initialPluginSlug);
      if (next.initialInstallRepoUrl) setInstallRepoParam(next.initialInstallRepoUrl);
      if (next.initialSubAppTab !== undefined) setSubAppTab(next.initialSubAppTab ?? null);
      const parsed = parseHashRoute(window.location.hash);
      if (parsed.mediaTab) setMediaTab(parsed.mediaTab);
      setScrumIssueKey(extractScrumIssueKeyFromHash(window.location.hash));
    };
    window.addEventListener("hashchange", onHashChange);
    window.addEventListener("popstate", onHashChange);
    return () => {
      window.removeEventListener("hashchange", onHashChange);
      window.removeEventListener("popstate", onHashChange);
    };
  }, [setRoute]);

  useEffect(() => {
    if (typeof window === "undefined" || window.location.hash.includes("tgWebAppData=")) return;
    if (route === "scrum" && extractScrumIssueKeyFromHash(window.location.hash)) return;
    const nextHash = formatRouteHash(route, mediaTab);
    if (nextHash !== window.location.hash) {
      window.history.replaceState(null, "", `${window.location.pathname}${window.location.search}${nextHash}`);
    }
  }, [route, mediaTab]);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        handlers.onTogglePalette();
      } else if (!isEditableTarget(e.target) && matchesShortcutEvent(e, "?")) {
        e.preventDefault();
        handlers.onToggleShortcuts();
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [handlers]);

  return {
    route,
    setRoute,
    settingsPillar,
    pluginsHubTab,
    pluginSlugParam,
    installRepoParam,
    subAppTab,
    mediaTab,
    setMediaTab,
    goMedia,
    scrumIssueKey,
  };
}

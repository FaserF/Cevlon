// SPDX-License-Identifier: GPL-3.0-only
import {
  Bot,
  Compass,
  Disc3,
  Gamepad2,
  Home,
  Info,
  LayoutGrid,
  Library,
  PhoneCall,
  PlaySquare,
  Puzzle,
  Radio,
  Search,
  Settings,
  Sparkles,
  Tv,
  Workflow,
  Wrench,
} from "lucide-react";
import type { SidebarNavGroup } from "@faserf/addon-ui";
import type { AppRouteId, MediaSuiteTab } from "./routeResolver";

export interface BuildNavGroupsInput {
  t: (key: string) => string;
  route: AppRouteId;
  mediaTab: MediaSuiteTab;
  mediaEnabled: boolean;
  hermesEnabled: boolean;
  appsEnabled: boolean;
  commsEnabled: boolean;
  switchcraftEnabled?: boolean;
  nexscoreEnabled?: boolean;
  hideUnavailableFeatures: boolean;
  setRoute: (route: AppRouteId) => void;
  goMedia: (tab: MediaSuiteTab) => void;
}

export function buildSidebarNavGroups(input: BuildNavGroupsInput): SidebarNavGroup<string>[] {
  const {
    t,
    route,
    mediaTab,
    mediaEnabled,
    hermesEnabled,
    appsEnabled,
    commsEnabled,
    switchcraftEnabled = false,
    nexscoreEnabled = true,
    hideUnavailableFeatures,
    setRoute,
    goMedia,
  } = input;

  const isMedia = route === "media";
  const isControl = route === "smarthome" || route === "routines" || route === "tv_studio";
  const isApps =
    route === "apps" ||
    route === "hermes" ||
    route === "antigravity" ||
    route === "comms" ||
    route === "plugins" ||
    route === "switchcraft" ||
    route === "nexscore";

  const showMedia = mediaEnabled || !hideUnavailableFeatures;
  const primaryItems = [
    { id: "home", label: t("nav.home"), icon: <Home className="h-4 w-4" />, active: route === "home", onClick: () => setRoute("home") },
    ...(showMedia
      ? [{ id: "media", label: t("nav.media"), icon: <Disc3 className="h-4 w-4" />, active: isMedia, onClick: () => goMedia(mediaTab || "discover") }]
      : []),
    { id: "smarthome", label: "Control", icon: <Tv className="h-4 w-4" />, active: isControl, onClick: () => setRoute("smarthome") },
    { id: "apps", label: t("nav.apps"), icon: <LayoutGrid className="h-4 w-4" />, active: isApps, onClick: () => setRoute("apps") },
  ];

  // Ensure contextual sub-items stay reachable via keyboard/secondary group when a hub is active
  const contextItems = isMedia && mediaEnabled
    ? [
        { id: "media:discover", label: "Listen Now", icon: <Compass className="h-4 w-4" />, active: mediaTab === "discover", onClick: () => goMedia("discover") },
        { id: "media:search", label: "Search", icon: <Search className="h-4 w-4" />, active: mediaTab === "search", onClick: () => goMedia("search") },
        { id: "media:library", label: "Library", icon: <Library className="h-4 w-4" />, active: mediaTab === "library", onClick: () => goMedia("library") },
        { id: "media:video", label: "Video", icon: <PlaySquare className="h-4 w-4" />, active: mediaTab === "video", onClick: () => goMedia("video") },
        { id: "media:radio", label: "Radio", icon: <Radio className="h-4 w-4" />, active: mediaTab === "radio", onClick: () => goMedia("radio") },
      ]
    : isControl
      ? [
          { id: "control:devices", label: "Devices", icon: <Tv className="h-4 w-4" />, active: route === "smarthome", onClick: () => setRoute("smarthome") },
          { id: "routines", label: t("nav.routines"), icon: <Workflow className="h-4 w-4" />, active: route === "routines", onClick: () => setRoute("routines") },
          { id: "tv_studio", label: t("nav.tv_studio"), icon: <Tv className="h-4 w-4" />, active: route === "tv_studio", onClick: () => setRoute("tv_studio") },
        ]
      : isApps
        ? [
            ...(appsEnabled || !hideUnavailableFeatures
              ? [{ id: "apps:launcher", label: "Launcher Apps", icon: <LayoutGrid className="h-4 w-4" />, active: route === "apps", onClick: () => setRoute("apps") }]
              : []),
            ...(hermesEnabled || !hideUnavailableFeatures
              ? [{ id: "hermes", label: t("nav.hermes"), icon: <Bot className="h-4 w-4" />, active: route === "hermes", onClick: () => setRoute("hermes") }]
              : []),
            ...(appsEnabled || !hideUnavailableFeatures
              ? [{ id: "antigravity", label: t("nav.antigravity"), icon: <Sparkles className="h-4 w-4" />, active: route === "antigravity", onClick: () => setRoute("antigravity") }]
              : []),
            ...(commsEnabled || !hideUnavailableFeatures
              ? [{ id: "comms", label: t("nav.comms"), icon: <PhoneCall className="h-4 w-4" />, active: route === "comms", onClick: () => setRoute("comms") }]
              : []),
            { id: "plugins", label: t("nav.plugins"), icon: <Puzzle className="h-4 w-4" />, active: route === "plugins", onClick: () => setRoute("plugins") },
            ...(switchcraftEnabled || !hideUnavailableFeatures
              ? [{ id: "switchcraft", label: t("nav.switchcraft"), icon: <Wrench className="h-4 w-4" />, active: route === "switchcraft", onClick: () => setRoute("switchcraft") }]
              : []),
            ...(nexscoreEnabled || !hideUnavailableFeatures
              ? [{ id: "nexscore", label: t("nav.nexscore"), icon: <Gamepad2 className="h-4 w-4" />, active: route === "nexscore", onClick: () => setRoute("nexscore") }]
              : []),
          ]
        : [];

  return [
    {
      id: "primary",
      label: t("app.title"),
      items: primaryItems,
    },
    ...(contextItems.length > 0
      ? [{ id: "section", label: isMedia ? "Media" : isControl ? "Control" : "Apps", items: contextItems }]
      : []),
    {
      id: "system",
      label: "System",
      items: [
        { id: "settings", label: t("nav.settings"), icon: <Settings className="h-4 w-4" />, active: route === "settings", onClick: () => setRoute("settings") },
        { id: "about", label: t("nav.about"), icon: <Info className="h-4 w-4" />, active: route === "about", onClick: () => setRoute("about") },
      ],
    },
  ];
}

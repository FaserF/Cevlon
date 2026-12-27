// SPDX-License-Identifier: GPL-3.0-only
import type { PaletteNavCommand } from "../components/GlobalCommandPalette";
import type { AppRouteId, MediaSuiteTab } from "./routeResolver";
import type { ThemeMode } from "./theme";

export interface BuildAppCommandsInput {
  t: (key: string) => string;
  mediaEnabled: boolean;
  hermesEnabled: boolean;
  appsEnabled: boolean;
  commsEnabled: boolean;
  switchcraftEnabled?: boolean;
  hideUnavailableFeatures?: boolean;
  setRoute: (route: AppRouteId) => void;
  goMedia: (tab: MediaSuiteTab) => void;
  onOpenHandoff: () => void;
  onThemeChange: (next: ThemeMode) => void;
}

export function buildAppCommands({
  t,
  mediaEnabled,
  hermesEnabled,
  appsEnabled,
  commsEnabled,
  switchcraftEnabled = false,
  hideUnavailableFeatures = false,
  setRoute,
  goMedia,
  onOpenHandoff,
  onThemeChange,
}: BuildAppCommandsInput): PaletteNavCommand[] {
  return [
    { id: "cmd-home", title: t("nav.home"), group: "Navigate", onSelect: () => setRoute("home") },
    ...(mediaEnabled
      ? [
          { id: "cmd-media", title: "Media Hub · For You", group: "Media", onSelect: () => goMedia("discover") },
          { id: "cmd-cinema", title: "Media Hub · Cinema", group: "Media", onSelect: () => goMedia("cinema") },
          { id: "cmd-video", title: "Media Hub · Video", group: "Media", onSelect: () => goMedia("video") },
          { id: "cmd-streaming", title: "Media Hub · Streaming", group: "Media", onSelect: () => goMedia("streaming") },
          { id: "cmd-live", title: "Media Hub · Live & Offline", group: "Media", onSelect: () => goMedia("live_offline") },
        ]
      : []),
    { id: "cmd-sh", title: t("nav.smarthome"), group: "Navigate", onSelect: () => setRoute("smarthome") },
    { id: "cmd-routines", title: t("nav.routines"), group: "Navigate", onSelect: () => setRoute("routines") },
    ...(hermesEnabled ? [{ id: "cmd-hermes", title: t("nav.hermes"), group: "Navigate", onSelect: () => setRoute("hermes") }] : []),
    ...(appsEnabled ? [{ id: "cmd-antigravity", title: t("nav.antigravity"), group: "Navigate", onSelect: () => setRoute("antigravity") }] : []),
    ...(appsEnabled ? [{ id: "cmd-apps", title: t("nav.apps"), group: "Navigate", onSelect: () => setRoute("apps") }] : []),
    ...(commsEnabled ? [{ id: "cmd-comms", title: t("nav.comms"), group: "Navigate", onSelect: () => setRoute("comms") }] : []),
    { id: "cmd-plugins", title: t("nav.plugins"), group: "Navigate", onSelect: () => setRoute("plugins") },
    { id: "cmd-tv-studio", title: t("nav.tv_studio"), group: "Navigate", onSelect: () => setRoute("tv_studio") },
    ...(switchcraftEnabled || !hideUnavailableFeatures
      ? [{ id: "cmd-switchcraft", title: t("nav.switchcraft"), group: "Navigate", onSelect: () => setRoute("switchcraft") }]
      : []),
    { id: "cmd-nexscore", title: t("nav.nexscore"), group: "Navigate", onSelect: () => setRoute("nexscore") },
    { id: "cmd-settings", title: t("nav.settings"), group: "Navigate", onSelect: () => setRoute("settings") },
    { id: "cmd-about", title: t("nav.about"), group: "Navigate", onSelect: () => setRoute("about") },
    { id: "cmd-theme-oled", title: `${t("settings.theme")}: OLED`, group: "Actions", onSelect: () => onThemeChange("oled") },
    { id: "cmd-handoff", title: t("handoff.button"), group: "Actions", onSelect: onOpenHandoff },
  ];
}

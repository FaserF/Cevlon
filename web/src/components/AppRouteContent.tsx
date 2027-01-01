// SPDX-License-Identifier: GPL-3.0-only
import { lazy, Suspense } from "react";
import { OverviewView } from "./OverviewView";
import type { HubHealth, PresetId } from "../lib/api";
import type { UniversalHandoffPayload } from "../lib/handoffTypes";
import type { PluginsHubTab } from "../lib/appRoutes";
import { extractScrumIssueKeyFromHash, type AppRouteId, type MediaSuiteTab } from "../lib/routeResolver";
import type { UnifiedSettingsGroupId } from "../lib/uiCoreContracts";

const MediaView = lazy(() => import("./MediaView").then((m) => ({ default: m.MediaView })));
const SwitchCraftView = lazy(() => import("./switchcraft/SwitchCraftView").then((m) => ({ default: m.SwitchCraftView })));
const NexScoreView = lazy(() => import("./nexscore/NexScoreView").then((m) => ({ default: m.NexScoreView })));
const SmartHomeView = lazy(() => import("./SmartHomeView").then((m) => ({ default: m.SmartHomeView })));
const RoutineStudioView = lazy(() => import("./RoutineStudioView").then((m) => ({ default: m.RoutineStudioView })));
const HermesView = lazy(() => import("./HermesView").then((m) => ({ default: m.HermesView })));
const CommsView = lazy(() => import("./CommsView").then((m) => ({ default: m.CommsView })));
const SuiteAppsView = lazy(() => import("./miniapps/SuiteAppsView").then((m) => ({ default: m.SuiteAppsView })));
const AntigravityView = lazy(() => import("./AntigravityView").then((m) => ({ default: m.AntigravityView })));
const ScrumBoardView = lazy(() => import("./scrum/ScrumBoardView").then((m) => ({ default: m.ScrumBoardView })));
const TvStudioView = lazy(() => import("./tv-studio/TvStudioView").then((m) => ({ default: m.TvStudioView })));
const AboutView = lazy(() => import("./about/AboutView").then((m) => ({ default: m.AboutView })));
const SettingsView = lazy(() => import("./SettingsView").then((m) => ({ default: m.SettingsView })));

function RouteFallback() {
  return (
    <div aria-busy="true" className="space-y-4">
      <div className="h-8 w-48 animate-pulse rounded-xl bg-[var(--faserf-surface-2)]" />
      <div className="h-36 w-full animate-pulse rounded-2xl bg-[var(--faserf-surface-2)]" />
      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
        <div className="h-24 animate-pulse rounded-2xl bg-[var(--faserf-surface-2)]" />
        <div className="h-24 animate-pulse rounded-2xl bg-[var(--faserf-surface-2)]" />
      </div>
    </div>
  );
}

export interface AppRouteContentProps {
  route: AppRouteId;
  mediaTab: MediaSuiteTab;
  setMediaTab: (t: MediaSuiteTab) => void;
  setRoute: (r: AppRouteId) => void;
  initialPluginSlug?: string | null;
  initialInstallRepoUrl?: string | null;
  initialSubAppTab?: string | null;
  scrumIssueKey?: string | null;
  initialSettingsPillar?: UnifiedSettingsGroupId;
  initialHubTab?: PluginsHubTab;
  mergedHealth: HubHealth | null;
  featureOverrides: Record<string, boolean>;
  setFeatureOverrides: React.Dispatch<React.SetStateAction<Record<string, boolean>>>;
  switchcraftEnabled: boolean;
  nexscoreEnabled: boolean;
  activePreset: PresetId;
  hideUnavailableFeatures: boolean;
  handlePresetChange: (p: PresetId) => Promise<void>;
  handleHideUnavailableChange: (v: boolean) => void;
  openWizard: () => void;
  openHandoffPicker: (payload?: UniversalHandoffPayload) => void;
  bootstrapEntities: unknown;
  pendingHermesPrompt: string | null;
  onAskHermes: (p: string) => void;
  onClearHermesPrompt: () => void;
}

export function AppRouteContent(p: AppRouteContentProps) {
  return (
    <>
      {p.route === "home" && (
        <OverviewView
          health={p.mergedHealth}
          onNavigate={p.setRoute}
          onHandoff={p.openHandoffPicker}
          onAskHermes={p.onAskHermes}
        />
      )}
      <Suspense fallback={<RouteFallback />}>
        {p.route === "media" && (
          <MediaView
            activeTab={p.mediaTab}
            onTabChange={p.setMediaTab}
            onOpenPlugins={() => p.setRoute("plugins")}
            onHandoff={p.openHandoffPicker}
          />
        )}
        {p.route === "apps" && <SuiteAppsView initialTab={p.initialSubAppTab} onNavigate={p.setRoute} onHandoff={p.openHandoffPicker} />}
        {p.route === "antigravity" && <AntigravityView initialTab={p.initialSubAppTab} onHandoff={p.openHandoffPicker} />}
        {p.route === "scrum" && (
          <ScrumBoardView
            initialIssueKey={
              p.scrumIssueKey ??
              (typeof window !== "undefined"
                ? extractScrumIssueKeyFromHash(window.location.hash)
                : null)
            }
          />
        )}
        {p.route === "switchcraft" && (
          <SwitchCraftView
            optInDisabled={!p.switchcraftEnabled}
            onEnablePlugin={() => p.setFeatureOverrides((prev) => ({ ...prev, switchcraft: true }))}
            onHandoff={p.openHandoffPicker}
          />
        )}
        {p.route === "nexscore" && (
          <NexScoreView
            optInDisabled={!p.nexscoreEnabled}
            onEnablePlugin={() => p.setFeatureOverrides((prev) => ({ ...prev, nexscore: true }))}
            onHandoff={p.openHandoffPicker}
          />
        )}
        {p.route === "smarthome" && (
          <SmartHomeView
            onHandoff={p.openHandoffPicker}
            onOpenSettings={() => p.setRoute("settings")}
            bootstrapEntities={p.bootstrapEntities as never}
          />
        )}
        {p.route === "routines" && <RoutineStudioView />}
        {p.route === "hermes" && (
          <HermesView
            onHandoff={p.openHandoffPicker}
            initialPrompt={p.pendingHermesPrompt}
            onInitialPromptConsumed={p.onClearHermesPrompt}
          />
        )}
        {(p.route === "comms" || p.route === "notifications") && <CommsView health={p.mergedHealth} onHandoff={p.openHandoffPicker} />}
        {p.route === "tv_studio" && <TvStudioView />}
        {p.route === "about" && <AboutView onNavigate={p.setRoute} />}
        {(p.route === "settings" || p.route === "plugins") && (
          <SettingsView
            health={p.mergedHealth}
            featureOverrides={p.featureOverrides}
            onFeatureChange={(id, enabled) => p.setFeatureOverrides((prev) => ({ ...prev, [id]: enabled }))}
            onOpenPlugins={() => p.setRoute("plugins")}
            onOpenSwitchCraft={() => p.setRoute("switchcraft")}
            onOpenNexScore={() => p.setRoute("nexscore")}
            activePreset={p.activePreset}
            hideUnavailableFeatures={p.hideUnavailableFeatures}
            onPresetChange={(preset) => void p.handlePresetChange(preset)}
            onHideUnavailableChange={p.handleHideUnavailableChange}
            onOpenSetupWizard={p.openWizard}
            initialPillar={
              p.route === "plugins" || p.initialPluginSlug || p.initialInstallRepoUrl || p.initialSubAppTab === "plugins_updates"
                ? "plugins_updates"
                : (p.initialSettingsPillar ?? "general")
            }
            initialHubTab={
              p.initialInstallRepoUrl
                ? "marketplace"
                : p.route === "plugins" || p.initialPluginSlug
                  ? "installed"
                  : (p.initialHubTab ?? "updates")
            }
            initialPluginSlug={p.initialPluginSlug}
            initialInstallRepoUrl={p.initialInstallRepoUrl}
          />
        )}
      </Suspense>
    </>
  );
}

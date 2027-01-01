// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useRef, useState } from "react";
import { ArrowUpCircle, Info, Monitor, Moon, Puzzle, Sliders, Sparkles, Sun } from "lucide-react";
import { FaserfGithubLinks } from "@faserf/update-client";
import { APP_IDENTITY } from "../config/appIdentity";
import { useI18n, type LangMode } from "../i18n";
import type { HubHealth, PresetId } from "../lib/api";
import type { PluginsHubTab } from "../lib/appRoutes";
import { saveRuntimeFeatureFlag } from "../lib/ecosystemApi";
import { fetchPluginSyncState, type SyncedPluginItem } from "../lib/pluginsApi";
import {
  applyOptimisticEntryMutation,
  fetchFleetDevices,
  fetchRemoteSettingsSchema,
  mutateRemoteSetting,
} from "../lib/remoteSettingsApi";
import type { RemoteDeviceDescriptor, RemoteSettingsMutationRequest, RemoteSettingsSchema } from "../lib/remoteSettingsTypes";
import { applySpatialDepth, applyTheme, readStoredSpatialDepth, readStoredTheme, type SpatialDepthMode, type ThemeMode } from "../lib/theme";
import {
  UNIFIED_WEB_SETTINGS_GROUPS,
  enforcePluginMountPolicy,
  type PluginSettingsContribution,
  type PluginSettingsMountMode,
  type UnifiedSettingsGroupId,
} from "../lib/uiCoreContracts";
import { BackupRestoreCard } from "./BackupRestoreCard";
import { DiagnosticsAndGithubCard } from "./DiagnosticsAndGithubCard";
import { HaExclusionsCard } from "./HaExclusionsCard";
import { ConnectedAccountsHub } from "./media/ConnectedAccountsHub";
import { MediaHubSettingsSection } from "./media/MediaHubSettingsSection";
import { MotionModeCard } from "./MotionModeCard";
import { PluginsAndUpdatesHub } from "./PluginsAndUpdatesHub";
import { PermissionsCapabilitiesPanel } from "./pwa/PermissionsCapabilitiesPanel";
import { FleetDeviceSwitcherBar, RemoteDeviceSettingsPanel } from "./RemoteDeviceSettingsPanel";
import { buildSchemaContribution } from "./PluginSettingsRenderer";
import {
  SettingsDynamicPluginGroup,
  SettingsRuntimeFlagsCard,
  SettingsUpdatesAboutSections,
} from "./SettingsViewSections";
import { UiModeAndCastCard } from "./UiModeAndCastCard";
import { WellbeingSettingsSection } from "./wellbeing/WellbeingSettingsSection";
import { DndSettingsSection } from "./dnd/DndSettingsSection";

import pkg from "../../package.json";
const APP_VERSION = pkg.version;
const APP_RELEASE_DATE = "2026-12-25";
const VALID_GROUPS: ReadonlySet<string> = new Set(["general", "appearance", "connections", "plugins_updates", "advanced"]);

const VALID_MOUNT_MODES: ReadonlySet<string> = new Set(["group_section", "module_card", "inline_entry"]);

function toPluginContributions(plugins: SyncedPluginItem[]): PluginSettingsContribution[] {
  const out: PluginSettingsContribution[] = [];
  for (const p of plugins) {
    if (!p.installed || !p.enabled) continue;
    const schemaObj: Record<string, string> = {};
    if (p.settings_schema && typeof p.settings_schema === "object" && !Array.isArray(p.settings_schema)) {
      Object.assign(schemaObj, p.settings_schema);
    } else if (Array.isArray(p.schema) && p.schema.length > 0) {
      for (const f of p.schema) schemaObj[f.key] = f.type || "str";
    } else if (p.schema && typeof p.schema === "object") {
      for (const [k, v] of Object.entries(p.schema as unknown as Record<string, unknown>)) {
        schemaObj[k] = String(v ?? "str");
      }
    }
    if (Object.keys(schemaObj).length === 0) continue;
    const plObj = p.settings_placement && typeof p.settings_placement === "object" ? p.settings_placement : undefined;
    const plStr = typeof p.settings_placement === "string" ? p.settings_placement : undefined;
    const rawGroup = String(plObj?.target_group ?? plStr ?? p.settings_group ?? "connections").toLowerCase();
    const targetGroup = (rawGroup === "os_settings" || VALID_GROUPS.has(rawGroup) ? rawGroup : "connections") as UnifiedSettingsGroupId;
    const rawMode = String(plObj?.mount_mode ?? "").toLowerCase();
    const mountMode = VALID_MOUNT_MODES.has(rawMode) ? (rawMode as PluginSettingsMountMode) : undefined;
    const isCommunity =
      p.category === "github" ||
      p.kind === "community" ||
      (Boolean(p.settings_placement) && !p.core_protected && p.kind !== "official");
    out.push(
      buildSchemaContribution({
        slug: p.id,
        displayName: p.name,
        version: p.version,
        isCommunityPlugin: isCommunity,
        targetGroup,
        mountMode,
        order: plObj?.order,
        sectionTitle: plObj?.title,
        iconKey: plObj?.icon_key,
        schema: schemaObj,
        options: p.settings ?? {},
      }),
    );
  }
  return out;
}

export function SettingsView({
  health,
  featureOverrides,
  onFeatureChange,
  onOpenPlugins,
  onOpenSwitchCraft,
  onOpenNexScore,
  activePreset = "default",
  hideUnavailableFeatures = false,
  onPresetChange,
  onHideUnavailableChange,
  onOpenSetupWizard,
  initialPillar = "general",
  initialHubTab = "updates",
  initialPluginSlug = null,
  initialInstallRepoUrl = null,
}: {
  health: HubHealth | null;
  featureOverrides?: Record<string, boolean>;
  onFeatureChange?: (featureId: string, enabled: boolean) => void;
  onOpenPlugins?: () => void;
  onOpenSwitchCraft?: () => void;
  onOpenNexScore?: () => void;
  activePreset?: PresetId;
  hideUnavailableFeatures?: boolean;
  onPresetChange?: (preset: PresetId) => void;
  onHideUnavailableChange?: (value: boolean) => void;
  onOpenSetupWizard?: () => void;
  initialPillar?: UnifiedSettingsGroupId;
  initialHubTab?: PluginsHubTab;
  initialPluginSlug?: string | null;
  initialInstallRepoUrl?: string | null;
}) {
  const { mode, setMode, t } = useI18n();
  const [theme, setTheme] = useState<ThemeMode>(readStoredTheme);
  const [spatialDepth, setSpatialDepth] = useState<SpatialDepthMode>(readStoredSpatialDepth);
  const [localFeatures, setLocalFeatures] = useState<Record<string, boolean>>({});
  const [featureError, setFeatureError] = useState<string | null>(null);
  const [activePillar, setActivePillar] = useState<UnifiedSettingsGroupId>(initialPillar);
  const [hubTab, setHubTab] = useState<PluginsHubTab>(initialHubTab);
  const [pendingUpdatesBadge, setPendingUpdatesBadge] = useState(0);
  const [pluginContributions, setPluginContributions] = useState<PluginSettingsContribution[]>([]);

  const localWebDevice: RemoteDeviceDescriptor = {
    deviceId: "web_local",
    name: APP_IDENTITY.displayName || "Web App",
    platform: "web_pwa",
    online: true,
    isLocal: true,
  };
  const [fleetDevices, setFleetDevices] = useState<RemoteDeviceDescriptor[]>([localWebDevice]);
  const [selectedDeviceId, setSelectedDeviceId] = useState<string>("web_local");
  const [remoteSchema, setRemoteSchema] = useState<RemoteSettingsSchema | null>(null);
  const [remoteLoading, setRemoteLoading] = useState(false);
  const [remoteError, setRemoteError] = useState<string | null>(null);
  const [remoteStatus, setRemoteStatus] = useState<string>("");
  const selectReqGenRef = useRef(0);

  useEffect(() => setActivePillar(initialPillar), [initialPillar]);
  useEffect(() => setHubTab(initialHubTab), [initialHubTab]);

  useEffect(() => {
    fetchFleetDevices()
      .then((list) => {
        if (list.length > 0) setFleetDevices([localWebDevice, ...list.filter((d) => d.deviceId !== "web_local")]);
      })
      .catch(() => setRemoteError("Failed to load fleet devices"));
    fetchPluginSyncState()
      .then((st) => setPluginContributions(toPluginContributions(st.plugins)))
      .catch(() => setRemoteError("Failed to sync plugin state"));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const handleSelectDevice = async (deviceId: string) => {
    const reqGen = ++selectReqGenRef.current;
    setSelectedDeviceId(deviceId);
    setRemoteError(null);
    if (deviceId === "web_local") {
      setRemoteSchema(null);
      setRemoteLoading(false);
      setRemoteStatus("Local");
      return;
    }
    const target = fleetDevices.find((d) => d.deviceId === deviceId);
    if (target && !target.online) {
      setRemoteSchema(null);
      setRemoteLoading(false);
      setRemoteError(`${target.name} is offline`);
      setRemoteStatus("Offline");
      return;
    }
    setRemoteLoading(true);
    setRemoteStatus("Connecting…");
    try {
      const schema = await fetchRemoteSettingsSchema(deviceId);
      if (selectReqGenRef.current !== reqGen) return;
      setRemoteSchema(schema);
      setRemoteStatus(`Live · ${schema.transport ?? "ha_ws"}`);
    } catch (err) {
      if (selectReqGenRef.current !== reqGen) return;
      setRemoteSchema(null);
      setRemoteError(err instanceof Error ? err.message : "Unable to load remote settings");
      setRemoteStatus("Unavailable");
    } finally {
      if (selectReqGenRef.current === reqGen) setRemoteLoading(false);
    }
  };

  const handleRemoteMutate = async (req: RemoteSettingsMutationRequest) => {
    if (!remoteSchema) return;
    const prev = remoteSchema;
    setRemoteSchema(applyOptimisticEntryMutation(prev, req));
    setRemoteStatus("Syncing…");
    setRemoteError(null);
    try {
      const res = await mutateRemoteSetting(req);
      if (!res.ok) {
        setRemoteSchema(prev);
        setRemoteError(res.error ?? "Mutation rejected");
        setRemoteStatus("Rollback");
        return;
      }
      if (res.updatedSchema) setRemoteSchema(res.updatedSchema);
      setRemoteStatus(`Live · r${res.revision}`);
    } catch (err) {
      setRemoteSchema(prev);
      setRemoteError(err instanceof Error ? err.message : "Network error");
      setRemoteStatus("Rollback");
    }
  };

  const jumpToPillar = (id: UnifiedSettingsGroupId) => {
    setActivePillar(id);
    const el = document.getElementById(`settings-pillar-${id}`);
    const reduceMotion =
      typeof window !== "undefined" &&
      typeof window.matchMedia === "function" &&
      window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    el?.scrollIntoView?.({ behavior: reduceMotion ? "auto" : "smooth", block: "start" });
  };

  const handleJumpToPluginSettings = (slug: string) => {
    const match = pluginContributions.find((c) => c.slug.toLowerCase() === slug.toLowerCase());
    if (!match) {
      onOpenPlugins?.();
      return;
    }
    const resolvedGroup = enforcePluginMountPolicy(match).targetGroup;
    const safeGroup = (VALID_GROUPS.has(resolvedGroup) ? resolvedGroup : "connections") as UnifiedSettingsGroupId;
    setActivePillar(safeGroup);
    const reduceMotion =
      typeof window !== "undefined" &&
      typeof window.matchMedia === "function" &&
      window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    window.setTimeout(() => {
      const target = document.getElementById(`plugin-settings-${match.slug}`);
      target?.scrollIntoView?.({ behavior: reduceMotion ? "auto" : "smooth", block: "center" });
      target?.focus?.();
    }, 0);
  };

  const pillarIcon = (id: UnifiedSettingsGroupId) => {
    if (id === "general") return <Sliders className="h-3.5 w-3.5" aria-hidden="true" />;
    if (id === "appearance") return <Sparkles className="h-3.5 w-3.5" aria-hidden="true" />;
    if (id === "connections") return <ArrowUpCircle className="h-3.5 w-3.5" aria-hidden="true" />;
    if (id === "plugins_updates") return <Puzzle className="h-3.5 w-3.5" aria-hidden="true" />;
    return <Info className="h-3.5 w-3.5" aria-hidden="true" />;
  };

  const features = { ...(health?.features ?? {}), ...localFeatures, ...(featureOverrides ?? {}) };
  const handleToggleFeature = async (id: string) => {
    const prevVal = Boolean(features[id]);
    const nextVal = !prevVal;
    setFeatureError(null);
    setLocalFeatures((prev) => ({ ...prev, [id]: nextVal }));
    onFeatureChange?.(id, nextVal);
    if (!(await saveRuntimeFeatureFlag(id, nextVal))) {
      setLocalFeatures((prev) => ({ ...prev, [id]: prevVal }));
      onFeatureChange?.(id, prevVal);
      setFeatureError(`${t("common.error")} (${id})`);
    }
  };

  const repoUrl = FaserfGithubLinks.repoUrl(APP_IDENTITY.repoSlug);
  const docsUrl = FaserfGithubLinks.docsUrl(APP_IDENTITY.repoSlug, "docs");
  const releasesUrl = FaserfGithubLinks.releasesUrl(APP_IDENTITY.repoSlug);
  const langs: Array<{ id: LangMode; label: string }> = [
    { id: "system", label: t("settings.language_system") },
    { id: "en", label: t("settings.language_en") },
    { id: "de", label: t("settings.language_de") },
  ];
  const themes: Array<{ id: ThemeMode; label: string; icon: React.ReactNode }> = [
    { id: "light", label: t("settings.theme_light"), icon: <Sun className="h-3.5 w-3.5" aria-hidden="true" /> },
    { id: "dark", label: t("settings.theme_dark"), icon: <Moon className="h-3.5 w-3.5" aria-hidden="true" /> },
    { id: "oled", label: "Pure Black (OLED)", icon: <Moon className="h-3.5 w-3.5" aria-hidden="true" /> },
    { id: "system", label: t("settings.theme_system"), icon: <Monitor className="h-3.5 w-3.5" aria-hidden="true" /> },
  ];

  return (
    <div className="space-y-6">
      {featureError && (
        <div role="alert" className="rounded-xl border border-err/30 bg-err-soft px-3.5 py-2 text-xs text-err">
          {featureError}
        </div>
      )}
      {fleetDevices.length > 1 && (
        <FleetDeviceSwitcherBar
          devices={fleetDevices}
          selectedDeviceId={selectedDeviceId}
          syncStatusLabel={remoteStatus}
          onSelectDevice={(id) => void handleSelectDevice(id)}
        />
      )}
      {selectedDeviceId !== "web_local" ? (
        <RemoteDeviceSettingsPanel
          schema={remoteSchema}
          loading={remoteLoading}
          error={remoteError}
          onMutate={handleRemoteMutate}
        />
      ) : (
        <>
          <div>
            <h1 className="text-[2rem] leading-[2.375rem] font-normal tracking-tight text-[var(--faserf-text)]">{t("settings.title")}</h1>
            <p className="mt-1 text-[0.8125rem] text-[var(--faserf-text-muted)]">{t("settings.subtitle")}</p>
          </div>

          <nav aria-label="Settings groups" className="flex flex-wrap gap-2 rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] p-1.5">
            {UNIFIED_WEB_SETTINGS_GROUPS.map((pillar) => {
              const pillarId = pillar.id as UnifiedSettingsGroupId;
              const active = activePillar === pillarId;
              const showBadge = pillar.supportsBadge && pendingUpdatesBadge > 0;
              return (
                <button
                  key={pillarId}
                  type="button"
                  aria-current={active ? "true" : undefined}
                  onClick={() => jumpToPillar(pillarId)}
                  className={`inline-flex min-h-[38px] items-center gap-1.5 rounded-full px-4 text-xs font-semibold transition ${
                    active ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]" : "text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-surface-3)] hover:text-[var(--faserf-text)]"
                  }`}
                >
                  {pillarIcon(pillarId)}
                  <span>{pillar.label}</span>
                  {showBadge && (
                    <span className={`rounded-full px-1.5 py-0.5 text-[10px] font-bold ${active ? "bg-black/20" : "bg-accent/15 text-accent-text"}`}>
                      {pendingUpdatesBadge}
                    </span>
                  )}
                </button>
              );
            })}
          </nav>

          <section id="settings-pillar-general" className="space-y-4 scroll-mt-4">
            <h2 className="flex items-center gap-2 px-4 text-[0.8125rem] font-medium tracking-wide text-[var(--faserf-accent)]">
              <Sliders className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" /> General
            </h2>
            <UiModeAndCastCard />
            <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
              <div className="rounded-[24px] bg-[var(--faserf-surface-2)] p-5">
                <h3 className="mb-3 text-base font-normal text-[var(--faserf-text)]">{t("settings.language")}</h3>
                <div className="flex flex-wrap gap-2">
                  {langs.map((l) => (
                    <button key={l.id} type="button" onClick={() => setMode(l.id)} aria-label={`${t("settings.language")}: ${l.label}`} title={l.label} aria-pressed={mode === l.id} className={`min-h-[40px] rounded-full px-4 text-sm font-semibold transition ${mode === l.id ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]" : "border border-[var(--faserf-border)] bg-[var(--faserf-surface)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"}`}>
                      {l.label}
                    </button>
                  ))}
                </div>
              </div>
              <div className="space-y-3 rounded-[24px] bg-[var(--faserf-surface-2)] p-5">
                <div className="flex flex-wrap items-start justify-between gap-3">
                  <div>
                    <h3 className="text-sm font-semibold text-[var(--faserf-text)]">{t("settings.preset_title")}</h3>
                    <p className="text-xs text-[var(--faserf-text-muted)]">{t("settings.preset_subtitle")}</p>
                  </div>
                  {onOpenSetupWizard && (
                    <button type="button" onClick={onOpenSetupWizard} className="inline-flex min-h-[36px] items-center gap-1.5 rounded-full bg-[var(--faserf-accent)] px-4 text-xs font-semibold text-[var(--faserf-on-accent)]">
                      <Sparkles className="h-3.5 w-3.5" aria-hidden="true" />
                      <span>{t("settings.open_setup_wizard")}</span>
                    </button>
                  )}
                </div>
                <div className="grid grid-cols-1 gap-2 sm:grid-cols-3">
                  {([
                    { id: "minimal_standalone", title: t("settings.preset_minimal"), desc: t("settings.preset_minimal_desc") },
                    { id: "default", title: t("settings.preset_default"), desc: t("settings.preset_default_desc") },
                    { id: "faserf_default", title: t("settings.preset_faserf"), desc: t("settings.preset_faserf_desc") },
                  ] as const).map((preset) => (
                    <button key={preset.id} type="button" aria-pressed={activePreset === preset.id} onClick={() => onPresetChange?.(preset.id)} className={`rounded-2xl border p-3 text-left transition ${activePreset === preset.id ? "border-[var(--faserf-accent)] bg-[var(--faserf-glass-surface-2)]" : "border-[var(--faserf-border)] bg-[var(--faserf-surface)] hover:bg-[var(--faserf-surface-3)]"}`}>
                      <div className="text-xs font-semibold text-[var(--faserf-text)]">{preset.title}</div>
                      <div className="mt-0.5 text-[11px] text-[var(--faserf-text-muted)]">{preset.desc}</div>
                    </button>
                  ))}
                </div>
                <div className="flex flex-wrap items-center justify-between gap-2 border-t border-[var(--faserf-border)] pt-3">
                  <div>
                    <div className="text-xs font-semibold text-[var(--faserf-text)]">{t("settings.hide_unavailable")}</div>
                    <div className="text-[11px] text-[var(--faserf-text-muted)]">{t("settings.hide_unavailable_desc")}</div>
                  </div>
                  <button type="button" role="switch" aria-checked={hideUnavailableFeatures} aria-label={t("settings.hide_unavailable")} onClick={() => onHideUnavailableChange?.(!hideUnavailableFeatures)} className={`rounded-lg px-3 py-1 text-xs font-semibold transition ${hideUnavailableFeatures ? "bg-ok-soft text-ok ring-1 ring-ok/30" : "bg-surface-2 text-text-muted hover:text-text"}`}>
                    {hideUnavailableFeatures ? t("common.enabled") : t("common.disabled")}
                  </button>
                </div>
              </div>
            </div>
            <SettingsDynamicPluginGroup groupId="general" contributions={pluginContributions} />
            <WellbeingSettingsSection />
            <DndSettingsSection />
          </section>

          <section id="settings-pillar-appearance" className="space-y-4 scroll-mt-4">
            <h2 className="flex items-center gap-2 px-4 text-[0.8125rem] font-medium tracking-wide text-[var(--faserf-accent)]">
              <Sparkles className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" /> Appearance
            </h2>
            <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
              <div className="rounded-[24px] bg-[var(--faserf-surface-2)] p-5">
                <h3 className="mb-3 text-base font-normal text-[var(--faserf-text)]">{t("settings.theme")}</h3>
                <div className="flex flex-wrap gap-2">
                  {themes.map((th) => (
                    <button key={th.id} type="button" onClick={() => { setTheme(th.id); applyTheme(th.id); }} aria-pressed={theme === th.id} className={`inline-flex min-h-[40px] items-center gap-1.5 rounded-full px-4 text-sm font-semibold transition ${theme === th.id ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]" : "border border-[var(--faserf-border)] bg-[var(--faserf-surface)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"}`}>
                      {th.icon}<span>{th.label}</span>
                    </button>
                  ))}
                </div>
              </div>
              <div className="rounded-[24px] bg-[var(--faserf-surface-2)] p-5">
                <h3 className="mb-3 text-base font-normal text-[var(--faserf-text)]">{t("settings.spatial_depth")}</h3>
                <div className="flex flex-wrap gap-2">
                  {([{ id: "off", label: t("settings.spatial_off") }, { id: "subtle", label: t("settings.spatial_subtle") }, { id: "cinema", label: t("settings.spatial_cinema") }] as const).map((sp) => (
                    <button key={sp.id} type="button" onClick={() => { setSpatialDepth(sp.id); applySpatialDepth(sp.id); }} aria-pressed={spatialDepth === sp.id} className={`inline-flex min-h-[40px] items-center gap-1.5 rounded-full px-4 text-sm font-semibold transition ${spatialDepth === sp.id ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]" : "border border-[var(--faserf-border)] bg-[var(--faserf-surface)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"}`}>
                      <span>{sp.label}</span>
                    </button>
                  ))}
                </div>
              </div>
              <MotionModeCard />
            </div>
            <SettingsDynamicPluginGroup groupId="appearance" contributions={pluginContributions} />
          </section>

          <section id="settings-pillar-connections" className="space-y-4 scroll-mt-4">
            <h2 className="flex items-center gap-2 px-4 text-[0.8125rem] font-medium tracking-wide text-[var(--faserf-accent)]">
              <ArrowUpCircle className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" /> Connections
            </h2>
            <ConnectedAccountsHub compact />
            <HaExclusionsCard />
            <SettingsRuntimeFlagsCard features={features} onToggleFeature={(id) => void handleToggleFeature(id)} t={t} />
            <SettingsDynamicPluginGroup groupId="connections" contributions={pluginContributions} />
            <MediaHubSettingsSection />
          </section>

          <section
            id="settings-pillar-plugins_updates"
            className="space-y-4 scroll-mt-4"
            data-initial-plugin-slug={initialPluginSlug ?? undefined}
            data-initial-install-repo={initialInstallRepoUrl ?? undefined}
          >
            <h2 className="flex items-center gap-2 px-4 text-[0.8125rem] font-medium tracking-wide text-[var(--faserf-accent)]">
              <Puzzle className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" /> Plugins &amp; Updates
            </h2>
            <PluginsAndUpdatesHub
              activeTab={hubTab}
              onTabChange={setHubTab}
              onPendingBadgeChange={setPendingUpdatesBadge}
              onOpenSwitchCraft={onOpenSwitchCraft}
              onOpenNexScore={onOpenNexScore}
              onJumpToPluginSettings={handleJumpToPluginSettings}
            />
          </section>

          <section id="settings-pillar-advanced" className="space-y-4 scroll-mt-4">
            <h2 className="flex items-center gap-2 px-4 text-[0.8125rem] font-medium tracking-wide text-[var(--faserf-accent)]">
              <Info className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" /> Advanced
            </h2>
            <SettingsDynamicPluginGroup groupId="advanced" contributions={pluginContributions} />
            <BackupRestoreCard language={mode} activePreset={activePreset} hideUnavailableFeatures={hideUnavailableFeatures} featureOverrides={featureOverrides} onLanguageChange={setMode} onPresetChange={onPresetChange} onHideUnavailableChange={onHideUnavailableChange} onFeatureChange={onFeatureChange} />
            <PermissionsCapabilitiesPanel />
            <DiagnosticsAndGithubCard />
            <SettingsUpdatesAboutSections appVersion={APP_VERSION} releaseDate={APP_RELEASE_DATE} releasesUrl={releasesUrl} repoUrl={repoUrl} docsUrl={docsUrl} />
          </section>
        </>
      )}
    </div>
  );
}

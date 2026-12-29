import { useEffect, useState } from "react";
import {
  ArrowUpCircle,
  Info,
  Monitor,
  Moon,
  Sliders,
  Sparkles,
  Sun,
} from "lucide-react";
import { APP_IDENTITY } from "../config/appIdentity";
import { useI18n, type LangMode } from "../i18n";
import type { HubHealth, PresetId } from "../lib/api";
import { saveRuntimeFeatureFlag } from "../lib/ecosystemApi";
import {
  UNIFIED_WEB_SETTINGS_GROUPS,
  type UnifiedSettingsGroupId,
} from "@faserf/ui-core";
import { FaserfGithubLinks } from "@faserf/update-client";
import { fetchPluginSyncState, pushPluginSync } from "../lib/pluginsApi";
import { applySpatialDepth, applyTheme, readStoredSpatialDepth, readStoredTheme, type SpatialDepthMode, type ThemeMode } from "../lib/theme";
import {
  applyOptimisticEntryMutation,
  fetchFleetDevices,
  fetchRemoteSettingsSchema,
  mutateRemoteSetting,
} from "../lib/remoteSettingsApi";
import type {
  RemoteDeviceDescriptor,
  RemoteSettingsMutationRequest,
  RemoteSettingsSchema,
} from "../lib/remoteSettingsTypes";
import { FleetDeviceSwitcherBar, RemoteDeviceSettingsPanel } from "./RemoteDeviceSettingsPanel";
import { BackupRestoreCard } from "./BackupRestoreCard";
import { DiagnosticsAndGithubCard } from "./DiagnosticsAndGithubCard";
import { HaExclusionsCard } from "./HaExclusionsCard";
import { MediaHubSettingsSection } from "./media/MediaHubSettingsSection";
import { PermissionsCapabilitiesPanel } from "./pwa/PermissionsCapabilitiesPanel";
import { MotionModeCard } from "./MotionModeCard";
import { UiModeAndCastCard } from "./UiModeAndCastCard";
import { SettingsPluginCards, SettingsUpdatesAboutSections } from "./SettingsViewSections";

const APP_VERSION = "1.0.0";
const APP_RELEASE_DATE = "2026-12-25";

export function SettingsView({
  health,
  featureOverrides,
  onFeatureChange,
  onOpenPlugins,
  activePreset = "default",
  hideUnavailableFeatures = false,
  onPresetChange,
  onHideUnavailableChange,
  onOpenSetupWizard,
}: {
  health: HubHealth | null;
  featureOverrides?: Record<string, boolean>;
  onFeatureChange?: (featureId: string, enabled: boolean) => void;
  onOpenPlugins?: () => void;
  activePreset?: PresetId;
  hideUnavailableFeatures?: boolean;
  onPresetChange?: (preset: PresetId) => void;
  onHideUnavailableChange?: (value: boolean) => void;
  onOpenSetupWizard?: () => void;
}) {
  const { mode, setMode, t } = useI18n();
  const [theme, setTheme] = useState<ThemeMode>(readStoredTheme);
  const [spatialDepth, setSpatialDepth] = useState<SpatialDepthMode>(readStoredSpatialDepth);
  const [localFeatures, setLocalFeatures] = useState<Record<string, boolean>>({});
  const [syncSummary, setSyncSummary] = useState<{ synced: boolean; count: number; lastSyncedAt: string | null }>({
    synced: false,
    count: 0,
    lastSyncedAt: null,
  });
  const [syncing, setSyncing] = useState(false);
  const [activePillar, setActivePillar] = useState<UnifiedSettingsGroupId>("general");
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

  useEffect(() => {
    fetchFleetDevices().then((list) => {
      if (list.length > 0) {
        setFleetDevices([localWebDevice, ...list.filter((d) => d.deviceId !== "web_local")]);
      }
    });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const handleSelectDevice = async (deviceId: string) => {
    setSelectedDeviceId(deviceId);
    setRemoteError(null);
    if (deviceId === "web_local") {
      setRemoteSchema(null);
      setRemoteStatus("Local");
      return;
    }
    const target = fleetDevices.find((d) => d.deviceId === deviceId);
    if (target && !target.online) {
      setRemoteSchema(null);
      setRemoteError(`${target.name} is offline`);
      setRemoteStatus("Offline");
      return;
    }
    setRemoteLoading(true);
    setRemoteStatus("Connecting…");
    try {
      const schema = await fetchRemoteSettingsSchema(deviceId);
      setRemoteSchema(schema);
      setRemoteStatus(`Live · ${schema.transport ?? "ha_ws"}`);
    } catch (err) {
      setRemoteSchema(null);
      setRemoteError(err instanceof Error ? err.message : "Unable to load remote settings");
      setRemoteStatus("Unavailable");
    } finally {
      setRemoteLoading(false);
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
      if (res.updatedSchema) {
        setRemoteSchema(res.updatedSchema);
      }
      setRemoteStatus(`Live · r${res.revision}`);
    } catch (err) {
      setRemoteSchema(prev);
      setRemoteError(err instanceof Error ? err.message : "Network error");
      setRemoteStatus("Rollback");
    }
  };

  const repoUrl = FaserfGithubLinks.repoUrl(APP_IDENTITY.repoSlug);
  const docsUrl = FaserfGithubLinks.docsUrl(APP_IDENTITY.repoSlug, "docs");
  const releasesUrl = FaserfGithubLinks.releasesUrl(APP_IDENTITY.repoSlug);

  const pillarIcon = (id: UnifiedSettingsGroupId) => {
    switch (id) {
      case "general":
        return <Sliders className="h-3.5 w-3.5" aria-hidden="true" />;
      case "appearance":
        return <Sparkles className="h-3.5 w-3.5" aria-hidden="true" />;
      case "connections":
        return <ArrowUpCircle className="h-3.5 w-3.5" aria-hidden="true" />;
      default:
        return <Info className="h-3.5 w-3.5" aria-hidden="true" />;
    }
  };

  const jumpToPillar = (id: UnifiedSettingsGroupId) => {
    setActivePillar(id);
    const el = document.getElementById(`settings-pillar-${id}`);
    const reduceMotion =
      typeof window !== "undefined" &&
      typeof window.matchMedia === "function" &&
      window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    el?.scrollIntoView({ behavior: reduceMotion ? "auto" : "smooth", block: "start" });
  };

  useEffect(() => {
    fetchPluginSyncState()
      .then((st) => setSyncSummary({ synced: st.synced, count: st.plugins.length, lastSyncedAt: st.lastSyncedAt }))
      .catch(() => {});
  }, []);

  const features = { ...(health?.features ?? {}), ...localFeatures, ...(featureOverrides ?? {}) };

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

  const handleTheme = (next: ThemeMode) => {
    setTheme(next);
    applyTheme(next);
  };
  const handleSpatialDepth = (next: SpatialDepthMode) => {
    setSpatialDepth(next);
    applySpatialDepth(next);
  };

  const [featureError, setFeatureError] = useState<string | null>(null);

  const handleToggleFeature = async (id: string) => {
    const prevVal = Boolean(features[id]);
    const nextVal = !prevVal;
    setFeatureError(null);
    setLocalFeatures((prev) => ({ ...prev, [id]: nextVal }));
    onFeatureChange?.(id, nextVal);
    const ok = await saveRuntimeFeatureFlag(id, nextVal);
    if (!ok) {
      setLocalFeatures((prev) => ({ ...prev, [id]: prevVal }));
      onFeatureChange?.(id, prevVal);
      setFeatureError(`${t("common.error")} (${id})`);
    }
  };

  const handleSyncNow = async () => {
    setSyncing(true);
    try {
      const next = await pushPluginSync([]);
      setSyncSummary({ synced: next.synced, count: next.plugins.length, lastSyncedAt: next.lastSyncedAt });
    } catch {
      setSyncSummary((prev) => ({ ...prev, synced: false }));
    } finally {
      setSyncing(false);
    }
  };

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
          syncStatusLabel={remoteStatus || undefined}
          onSelectDevice={handleSelectDevice}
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

      {/* Canonical 4-Group Settings Navigation */}
      <nav
        aria-label="Settings groups"
        className="flex flex-wrap gap-2 rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] p-1.5"
      >
        {UNIFIED_WEB_SETTINGS_GROUPS.map((pillar) => {
          const pillarId = pillar.id as UnifiedSettingsGroupId;
          const active = activePillar === pillarId;
          return (
            <button
              key={pillarId}
              type="button"
              aria-current={active ? "true" : undefined}
              onClick={() => jumpToPillar(pillarId)}
              className={`inline-flex min-h-[38px] items-center gap-1.5 rounded-full px-4 text-xs font-semibold transition ${
                active
                  ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]"
                  : "text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-surface-3)] hover:text-[var(--faserf-text)]"
              }`}
            >
              {pillarIcon(pillarId)}
              <span>{pillar.label}</span>
            </button>
          );
        })}
      </nav>

      {/* Group 1: General */}
      <section id="settings-pillar-general" className="space-y-4 scroll-mt-4">
        <h2 className="flex items-center gap-2 px-4 text-[0.8125rem] font-medium tracking-wide text-[var(--faserf-accent)]">
          <Sliders className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
          General
        </h2>
        <UiModeAndCastCard />
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
          <div className="rounded-[24px] bg-[var(--faserf-surface-2)] p-5">
            <h3 className="mb-3 text-base font-normal text-[var(--faserf-text)]">{t("settings.language")}</h3>
            <div className="flex flex-wrap gap-2">
              {langs.map((l) => (
                <button
                  key={l.id}
                  type="button"
                  onClick={() => setMode(l.id)}
                  aria-label={`${t("settings.language")}: ${l.label}`}
                  title={l.label}
                  aria-pressed={mode === l.id}
                  className={`min-h-[40px] rounded-full px-4 text-sm font-semibold transition ${
                    mode === l.id
                      ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]"
                      : "border border-[var(--faserf-border)] bg-[var(--faserf-surface)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                  }`}
                >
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
                <button
                  type="button"
                  onClick={onOpenSetupWizard}
                  className="inline-flex min-h-[36px] items-center gap-1.5 rounded-full bg-[var(--faserf-accent)] px-4 text-xs font-semibold text-[var(--faserf-on-accent)]"
                >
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
              ] as const).map((preset) => {
                const selected = activePreset === preset.id;
                return (
                  <button
                    key={preset.id}
                    type="button"
                    aria-pressed={selected}
                    onClick={() => onPresetChange?.(preset.id)}
                    className={`rounded-2xl border p-3 text-left transition ${
                      selected
                        ? "border-[var(--faserf-accent)] bg-[var(--faserf-glass-surface-2)]"
                        : "border-[var(--faserf-border)] bg-[var(--faserf-surface)] hover:bg-[var(--faserf-surface-3)]"
                    }`}
                  >
                    <div className="text-xs font-semibold text-[var(--faserf-text)]">{preset.title}</div>
                    <div className="mt-0.5 text-[11px] text-[var(--faserf-text-muted)]">{preset.desc}</div>
                  </button>
                );
              })}
            </div>
            <div className="flex flex-wrap items-center justify-between gap-2 border-t border-[var(--faserf-border)] pt-3">
              <div>
                <div className="text-xs font-semibold text-[var(--faserf-text)]">{t("settings.hide_unavailable")}</div>
                <div className="text-[11px] text-[var(--faserf-text-muted)]">{t("settings.hide_unavailable_desc")}</div>
              </div>
              <button
                type="button"
                role="switch"
                aria-checked={hideUnavailableFeatures}
                aria-label={t("settings.hide_unavailable")}
                onClick={() => onHideUnavailableChange?.(!hideUnavailableFeatures)}
                className={`rounded-lg px-3 py-1 text-xs font-semibold transition ${
                  hideUnavailableFeatures
                    ? "bg-ok-soft text-ok ring-1 ring-ok/30"
                    : "bg-surface-2 text-text-muted hover:text-text"
                }`}
              >
                {hideUnavailableFeatures ? t("common.enabled") : t("common.disabled")}
              </button>
            </div>
          </div>
        </div>
      </section>

      {/* Group 2: Appearance */}
      <section id="settings-pillar-appearance" className="space-y-4 scroll-mt-4">
        <h2 className="flex items-center gap-2 px-4 text-[0.8125rem] font-medium tracking-wide text-[var(--faserf-accent)]">
          <Sparkles className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
          Appearance
        </h2>
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
          <div className="rounded-[24px] bg-[var(--faserf-surface-2)] p-5">
            <h3 className="mb-3 text-base font-normal text-[var(--faserf-text)]">{t("settings.theme")}</h3>
            <div className="flex flex-wrap gap-2">
              {themes.map((th) => (
                <button
                  key={th.id}
                  type="button"
                  onClick={() => handleTheme(th.id)}
                  aria-pressed={theme === th.id}
                  className={`inline-flex min-h-[40px] items-center gap-1.5 rounded-full px-4 text-sm font-semibold transition ${
                    theme === th.id
                      ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]"
                      : "border border-[var(--faserf-border)] bg-[var(--faserf-surface)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                  }`}
                >
                  {th.icon}
                  <span>{th.label}</span>
                </button>
              ))}
            </div>
          </div>
          <div className="rounded-[24px] bg-[var(--faserf-surface-2)] p-5">
            <h3 className="mb-3 text-base font-normal text-[var(--faserf-text)]">{t("settings.spatial_depth")}</h3>
            <div className="flex flex-wrap gap-2">
              {([
                { id: "off", label: t("settings.spatial_off") },
                { id: "subtle", label: t("settings.spatial_subtle") },
                { id: "cinema", label: t("settings.spatial_cinema") },
              ] as const).map((sp) => (
                <button
                  key={sp.id}
                  type="button"
                  onClick={() => handleSpatialDepth(sp.id)}
                  aria-pressed={spatialDepth === sp.id}
                  className={`inline-flex min-h-[40px] items-center gap-1.5 rounded-full px-4 text-sm font-semibold transition ${
                    spatialDepth === sp.id
                      ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]"
                      : "border border-[var(--faserf-border)] bg-[var(--faserf-surface)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                  }`}
                >
                  <span>{sp.label}</span>
                </button>
              ))}
            </div>
          </div>
          <MotionModeCard />
        </div>
      </section>

      {/* Group 3: Connections */}
      <section id="settings-pillar-connections" className="space-y-4 scroll-mt-4">
        <h2 className="flex items-center gap-2 px-4 text-[0.8125rem] font-medium tracking-wide text-[var(--faserf-accent)]">
          <ArrowUpCircle className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
          Connections
        </h2>
        <HaExclusionsCard />
        <SettingsPluginCards
          syncSummary={syncSummary}
          syncing={syncing}
          onSyncNow={() => void handleSyncNow()}
          onOpenPlugins={onOpenPlugins}
          features={features}
          onToggleFeature={(id) => void handleToggleFeature(id)}
          t={t}
        />
        <MediaHubSettingsSection />
      </section>

      {/* Group 4: Advanced */}
      <section id="settings-pillar-advanced" className="space-y-4 scroll-mt-4">
        <h2 className="flex items-center gap-2 px-4 text-[0.8125rem] font-medium tracking-wide text-[var(--faserf-accent)]">
          <Info className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
          Advanced
        </h2>
        <BackupRestoreCard
          language={mode}
          activePreset={activePreset}
          hideUnavailableFeatures={hideUnavailableFeatures}
          featureOverrides={featureOverrides}
          onLanguageChange={setMode}
          onPresetChange={onPresetChange}
          onHideUnavailableChange={onHideUnavailableChange}
          onFeatureChange={onFeatureChange}
        />
        <PermissionsCapabilitiesPanel />
        <DiagnosticsAndGithubCard />
        <SettingsUpdatesAboutSections
          appVersion={APP_VERSION}
          releaseDate={APP_RELEASE_DATE}
          releasesUrl={releasesUrl}
          repoUrl={repoUrl}
          docsUrl={docsUrl}
        />
      </section>
        </>
      )}
    </div>
  );
}

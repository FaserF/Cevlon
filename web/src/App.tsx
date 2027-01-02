import { useCallback, useEffect, useMemo, useState } from "react";
import { motion } from "framer-motion";
import { Disc3, Home, LayoutGrid, Search, Settings, Share2, Tv } from "lucide-react";
import {
  LiquidMeshBackdrop,
  ResponsiveAppShell,
  type DockTabItem,
  type SidebarNavGroup,
} from "@faserf/addon-ui";
import { AppModalsHost } from "./components/AppModalsHost";
import { useI18n } from "./i18n";
import { fetchHealth, type HubHealth } from "./lib/api";
import { useBootstrapState } from "./lib/useBootstrapState";
import { resolveInitialShellContext, type AppRouteId, type MediaSuiteTab } from "./lib/routeResolver";
import {
  buildEntityPills,
  clearTvPairTokenFromUrl,
  isRouteAllowedWhenHidden,
  readTvPairTokenFromUrl,
  resolveInitialNexScoreGuest,
} from "./lib/appRoutes";
import { useAppRouteState } from "./lib/useAppRouteState";
import { resolveRouteFromPayload } from "./lib/appShellHelpers";
import { buildSidebarNavGroups } from "./lib/appNavBuilder";
import { buildAppCommands } from "./lib/appCommands";
import { useTelegramMiniApp } from "./lib/useTelegramMiniApp";
import { applySpatialDepth, applyTheme, readStoredSpatialDepth, readStoredTheme, type ThemeMode } from "./lib/theme";
import { useHandoffBus } from "./lib/useHandoffBus";
import { useClipboardSync } from "./lib/useClipboardSync";
import type { ProximitySuggestion, UniversalHandoffPayload } from "./lib/handoffTypes";
import { AppRouteContent } from "./components/AppRouteContent";
import { buildStatusItems } from "./components/buildStatusItems";
import { StatusPillHub } from "./components/StatusPillHub";
import { usePwaRuntime } from "./lib/usePwaRuntime";
import { useCevlonDnd } from "./lib/dndApi";
import { NotificationCenterHost } from "./components/NotificationCenterHost";
import { WellbeingQuickControls } from "./components/wellbeing/WellbeingQuickControls";
import { SubAppShellChrome } from "./components/SubAppShellChrome";
import { fetchSubAppConfig, type SubAppPublicConfig } from "./lib/subAppBridge";
import { APP_IDENTITY } from "./config/appIdentity";
import { MediaPlayerProvider, useMediaPlaybackTime, useMediaPlayer } from "./media/MediaPlayerContext";
import { useWebHandoffHandlers } from "./media/useWebHandoffAndJam";
import { MediaPlayerBar } from "./components/media/MediaPlayerBar";
import { GuestSessionJoinView } from "./components/sessions/GuestSessionJoinView";
import { CouchGuestControllerView } from "./components/nexscore/CouchGuestControllerView";
import { extractSharedSessionToken } from "./lib/sharedSessionApi";
import { PwaInstallBanner } from "./components/PwaInstallBanner";
import { TvPairApprovalModal } from "./components/TvPairApprovalModal";
import { WebAmbientScreensaver } from "./components/WebAmbientScreensaver";
import { WebTvShell } from "./components/WebTvShell";
import { DemoHeaderControls } from "./components/DemoHeaderControls";
import { useUiMode } from "./lib/uiMode";
import { useWebCastRuntime } from "./lib/useWebCastRuntime";
import pkg from "../package.json";

export type RouteId = AppRouteId;

function AppShellInner() {
  const { t } = useI18n();
  const mp = useMediaPlayer();
  const { positionSec, durationSec } = useMediaPlaybackTime();
  const initialCtx = useMemo(() => resolveInitialShellContext(), []);

  const [paletteOpen, setPaletteOpen] = useState(false);
  const [globalShortcutsOpen, setGlobalShortcutsOpen] = useState(false);
  const routeHandlers = useMemo(
    () => ({
      onTogglePalette: () => setPaletteOpen((v) => !v),
      onToggleShortcuts: () => setGlobalShortcutsOpen((v) => !v),
    }),
    [],
  );
  const {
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
  } = useAppRouteState(initialCtx, routeHandlers);
  const [shellMode] = useState(initialCtx.mode);
  const [theme, setTheme] = useState<ThemeMode>(readStoredTheme);
  const [isDesktopViewport, setIsDesktopViewport] = useState(
    () => (typeof window !== "undefined" ? window.innerWidth >= 768 : false),
  );
  useEffect(() => {
    if (typeof window === "undefined") return;
    const onResize = () => setIsDesktopViewport(window.innerWidth >= 768);
    window.addEventListener("resize", onResize);
    return () => window.removeEventListener("resize", onResize);
  }, []);
  const { uiMode, resolved: uiModeResolved, setUiMode } = useUiMode();
  const [health, setHealth] = useState<HubHealth | null>(null);
  const refreshHealth = useCallback(() => {
    fetchHealth().then(setHealth).catch(() => setHealth(null));
  }, []);
  const {
    setupStatus,
    bootstrap,
    activePreset,
    hideUnavailableFeatures,
    showWizard,
    openWizard,
    closeWizard,
    loadBootstrapState,
    handleHideUnavailableChange,
    handlePresetChange,
    handleSetupCompleted,
  } = useBootstrapState(refreshHealth);
  const [featureOverrides, setFeatureOverrides] = useState<Record<string, boolean>>({});
  const [pickerPayload, setPickerPayload] = useState<UniversalHandoffPayload | null>(null);
  const [moreOpen, setMoreOpen] = useState(false);
  const [pendingHermesPrompt, setPendingHermesPrompt] = useState<string | null>(
    () => initialCtx.shareTarget?.text || initialCtx.shareTarget?.url || initialCtx.shareTarget?.title || null,
  );
  const [subAppConfig, setSubAppConfig] = useState<SubAppPublicConfig | null>(null);
  const [tvPairToken, setTvPairToken] = useState<string | null>(readTvPairTokenFromUrl);
  const dnd = useCevlonDnd();
  const activeSubApp = initialCtx.subAppContext?.isSubApp ? initialCtx.subAppContext.subApp : null;

  useTelegramMiniApp({
    canGoBack: route !== "home",
    onBack: useCallback(() => setRoute("home"), []),
    onThemeChange: setTheme,
  });

  useEffect(() => {
    void fetchSubAppConfig().then((cfg) => { if (cfg) setSubAppConfig(cfg); });
  }, []);

  useEffect(() => {
    applyTheme(readStoredTheme());
    applySpatialDepth(readStoredSpatialDepth());
    refreshHealth();
    void loadBootstrapState();
    const id = window.setInterval(refreshHealth, 30000);
    return () => window.clearInterval(id);
  }, [loadBootstrapState, refreshHealth]);

  const handleThemeChange = useCallback((next: ThemeMode) => {
    setTheme(next);
    applyTheme(next);
  }, []);

  const { exportLocalState, handleIncomingHandoff, handleHandoffAck } = useWebHandoffHandlers(
    route,
    APP_IDENTITY.displayName,
    { ...mp, positionSec, durationSec },
    setRoute as (r: never) => void,
    resolveRouteFromPayload,
  );

  const handleRemoteControl = useCallback(
    (cmd: { action: string; position_ms?: number; volume?: number; target_app?: string }) => {
      switch (cmd.action) {
        case "play": if (!mp.isPlaying) mp.togglePlayPause(); break;
        case "pause": case "stop": if (mp.isPlaying) mp.togglePlayPause(); break;
        case "next": mp.nextTrack(); break;
        case "previous": mp.prevTrack(); break;
        case "seek": if (typeof cmd.position_ms === "number") mp.seekTo(cmd.position_ms / 1000); break;
        case "volume": if (typeof cmd.volume === "number") mp.setVolume(cmd.volume > 1 ? cmd.volume / 100 : cmd.volume); break;
        case "set_shuffle": mp.toggleShuffle(); break;
        case "set_repeat": mp.cycleRepeat(); break;
        case "open_app":
          if (cmd.target_app === "video_hub") goMedia("video");
          else if (cmd.target_app === "music_hub") goMedia("discover");
          else if (cmd.target_app === "cinema") goMedia("cinema");
          else if (cmd.target_app) setRoute(cmd.target_app as RouteId);
          break;
        default: break;
      }
    },
    [goMedia, mp, setRoute],
  );

  const handoff = useHandoffBus({
    activeApp: route,
    onIncomingHandoff: handleIncomingHandoff,
    onHandoffAck: handleHandoffAck,
    onRemoteControl: handleRemoteControl,
    exportLocalState,
  });

  const { prefs: castOnlyPrefs, showAmbientInCastOnly } = useWebCastRuntime({
    uiModeResolved, setUiMode, setRoute, setMediaTab,
    currentTrack: mp.currentTrack, isPlaying: mp.isPlaying,
    hasActiveHandoff: Boolean(handoff.activeSession || handoff.liveActivities.some((a) => a.kind === "media")),
    togglePlay: () => mp.togglePlayPause(),
    prevTrack: () => mp.prevTrack(), nextTrack: () => mp.nextTrack(),
  });
  const pwaRuntime = usePwaRuntime({
    keepAwakeReason: (uiModeResolved === "cast-only" || uiModeResolved === "tv") && castOnlyPrefs.keepAwake ? "cast-only" : route === "media" ? "media-hub" : null,
  });

  const clipboard = useClipboardSync({
    deviceId: handoff.deviceId,
    wsEntries: handoff.wsClipboard,
  });

  const openHandoffPicker = useCallback(
    (payload?: UniversalHandoffPayload) => {
      setPickerPayload(payload ?? exportLocalState());
      void handoff.refreshTargets();
    },
    [exportLocalState, handoff],
  );

  const handleAcceptProximity = useCallback(
    async (suggestion: ProximitySuggestion) => {
      await handoff.sendHandoff({
        targetIds: [suggestion.target_id],
        targetName: suggestion.target_name,
        protocol: "faserf_peer",
        payload: suggestion.payload ?? exportLocalState(),
      });
      handoff.dismissProximity();
    },
    [exportLocalState, handoff],
  );

  const mergedHealth: HubHealth | null = health
    ? { ...health, features: { ...health.features, ...featureOverrides } }
    : Object.keys(featureOverrides).length > 0
      ? { status: "offline", service: APP_IDENTITY.serviceId, features: featureOverrides, upstreams: {} }
      : null;

  const features = mergedHealth?.features;
  const mediaEnabled = features?.media !== false;
  const hermesEnabled = features?.hermes !== false;
  const commsEnabled = !(features?.calls === false && features?.webhooks === false);
  const appsEnabled = !(features?.finance === false && features?.ocr === false && features?.shop === false);
  const switchcraftEnabled = features?.switchcraft === true;
  const nexscoreEnabled = features?.nexscore === true;

  const routeRequirement = useMemo<Record<string, string | null>>(
    () => ({
      media: mediaEnabled ? null : t("nav.requires_media"),
      hermes: hermesEnabled ? null : t("nav.requires_hermes"),
      antigravity: appsEnabled ? null : t("nav.requires_apps"),
      apps: appsEnabled ? null : t("nav.requires_apps"),
      comms: commsEnabled ? null : t("nav.requires_comms"),
    }),
    [appsEnabled, commsEnabled, hermesEnabled, mediaEnabled, t],
  );

  const navGroups: SidebarNavGroup<string>[] = useMemo(
    () =>
      buildSidebarNavGroups({
        t, route, mediaTab, mediaEnabled, hermesEnabled, appsEnabled, commsEnabled,
        switchcraftEnabled, nexscoreEnabled, hideUnavailableFeatures, setRoute, goMedia,
      }),
    [appsEnabled, commsEnabled, goMedia, hermesEnabled, hideUnavailableFeatures, mediaEnabled, mediaTab, nexscoreEnabled, route, switchcraftEnabled, t],
  );

  const flatNavItems = useMemo(() => navGroups.flatMap((g) => g.items), [navGroups]);

  const dockTabs: DockTabItem<string>[] = useMemo(() => {
    const isMedia = route === "media";
    const isControl = route === "smarthome" || route === "routines";
    const isApps = ["apps", "hermes", "antigravity", "comms", "plugins", "switchcraft", "nexscore"].includes(route);
    return [
      { id: "home", label: t("nav.home"), icon: <Home className="h-5 w-5" />, activeMatch: route === "home" },
      ...(mediaEnabled || !hideUnavailableFeatures
        ? [{ id: "media", label: t("nav.media"), icon: <Disc3 className="h-5 w-5" />, activeMatch: isMedia }]
        : []),
      { id: "smarthome", label: "Control", icon: <Tv className="h-5 w-5" />, activeMatch: isControl },
      { id: "apps", label: t("nav.apps"), icon: <LayoutGrid className="h-5 w-5" />, activeMatch: isApps },
    ];
  }, [hideUnavailableFeatures, mediaEnabled, route, t]);

  const handleDockSelect = useCallback(
    (id: string) => {
      if (id === "more") {
        setMoreOpen(true);
        return;
      }
      if (id.startsWith("media:")) {
        goMedia(id.slice(6) as MediaSuiteTab);
        return;
      }
      setRoute(id as RouteId);
    },
    [goMedia, setRoute],
  );

  const commands = useMemo(
    () =>
      buildAppCommands({
        t,
        mediaEnabled,
        hermesEnabled,
        appsEnabled,
        commsEnabled,
        switchcraftEnabled,
        hideUnavailableFeatures,
        setRoute,
        goMedia,
        onOpenHandoff: () => openHandoffPicker(),
        onThemeChange: handleThemeChange,
      }),
    [appsEnabled, commsEnabled, goMedia, handleThemeChange, hermesEnabled, hideUnavailableFeatures, mediaEnabled, openHandoffPicker, switchcraftEnabled, t],
  );

  const pageTitle = route === "media" ? t("media.title") : route === "tv_studio" ? t("nav.tv_studio") : route === "about" ? t("nav.about") : t("app.title");
  const hasTrack = mp.currentTrack !== null;

  useEffect(() => {
    if (!hideUnavailableFeatures) return;
    if (!isRouteAllowedWhenHidden(route, { mediaEnabled, hermesEnabled, commsEnabled, appsEnabled })) {
      setRoute("home");
    }
  }, [route, mediaEnabled, hermesEnabled, commsEnabled, appsEnabled, hideUnavailableFeatures, setRoute]);

  const activeRequirement = routeRequirement[route] ?? null;
  const shellBackdrop = (
    <LiquidMeshBackdrop
      enabled={mp.appearance.meshEnabled}
      amoledBlack={mp.appearance.amoledBlack}
      dominantHex={mp.artworkPalette.dominant}
      vibrantHex={mp.artworkPalette.vibrant}
      mutedHex={mp.artworkPalette.muted}
      intensity={mp.appearance.animationIntensity}
    />
  );
  const statusItems = buildStatusItems({
    activeSession: handoff.activeSession, proximitySuggestion: handoff.proximitySuggestion,
    liveActivities: handoff.liveActivities, connected: handoff.connected, pwaRuntime, clipboard,
    dndStatus: dnd.status, onDndRefresh: () => void dnd.refresh(),
    onControl: (action, extra) => void handoff.sendControl(action as never, extra),
    onPullHere: (targetId, payload) => void handoff.pullHere(targetId, payload),
    onDisconnect: handoff.disconnectSession,
    onAcceptProximity: (s) => void handleAcceptProximity(s),
    onDismissProximity: handoff.dismissProximity,
    onSetRoomAutoSwitch: (r, tid, en) => void handoff.setRoomAutoSwitch(r, tid, en),
    onSetRoute: setRoute,
    onOpenHandoffPicker: openHandoffPicker,
  });
  const shellBanners = <PwaInstallBanner />;
  const shellBody = (
        <div className="mx-auto w-full max-w-6xl space-y-6">
          {activeRequirement && (
            <div className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-amber-500/30 bg-amber-500/10 px-4 py-3 text-xs text-text">
              <span>{t("nav.unavailable_banner", { requirement: activeRequirement })}</span>
              <button
                type="button"
                onClick={() => setRoute("settings")}
                className="rounded-xl bg-amber-500 px-3 py-1 font-semibold text-on-accent"
              >
                {t("nav.unavailable_action")}
              </button>
            </div>
          )}
          <motion.div
            key={`${route}:${mediaTab}`}
            initial={{ opacity: 0, y: 8 }}
            animate={{ opacity: 1, y: 0 }}
            transition={{ duration: 0.18, ease: [0.22, 1, 0.36, 1] }}
          >
            <AppRouteContent
              route={route}
              mediaTab={mediaTab}
              setMediaTab={setMediaTab}
              setRoute={setRoute}
              initialPluginSlug={pluginSlugParam}
              initialInstallRepoUrl={installRepoParam}
              initialSubAppTab={subAppTab}
              scrumIssueKey={scrumIssueKey}
              initialSettingsPillar={settingsPillar}
              initialHubTab={pluginsHubTab}
              mergedHealth={mergedHealth}
              featureOverrides={featureOverrides}
              setFeatureOverrides={setFeatureOverrides}
              switchcraftEnabled={switchcraftEnabled}
              nexscoreEnabled={nexscoreEnabled}
              activePreset={activePreset}
              hideUnavailableFeatures={hideUnavailableFeatures}
              handlePresetChange={handlePresetChange}
              handleHideUnavailableChange={handleHideUnavailableChange}
              openWizard={openWizard}
              openHandoffPicker={openHandoffPicker}
              bootstrapEntities={bootstrap?.smarthome_entities}
              pendingHermesPrompt={pendingHermesPrompt}
              onAskHermes={(p) => setPendingHermesPrompt(p)}
              onClearHermesPrompt={() => setPendingHermesPrompt(null)}
            />
          </motion.div>
        </div>
  );

  const entityPills = useMemo(() => buildEntityPills(bootstrap?.smarthome_entities), [bootstrap?.smarthome_entities]);
  if (uiModeResolved === "cast-only" && showAmbientInCastOnly && !handoff.activeSession) {
    return <WebAmbientScreensaver deviceName={castOnlyPrefs.customDeviceName || APP_IDENTITY.displayName} nowPlaying={mp.currentTrack ? { title: mp.currentTrack.title, artist: mp.currentTrack.artist, artworkUrl: mp.currentTrack.artwork ?? null, isPlaying: mp.isPlaying } : null} activeCastTitle={null} entities={entityPills} prefs={castOnlyPrefs} onSwitchToTv={() => setUiMode("tv")} onExitToDesktop={() => setUiMode("desktop")} />;
  }

  if (uiModeResolved === "tv") {
    return (
      <WebTvShell
        onNavigate={(tab) => setRoute(tab as RouteId)}
        onSwitchToCastOnly={() => setUiMode("cast-only")}
        onExitTvMode={() => setUiMode("desktop")}
      />
    );
  }

  const isMobilePreviewOnDesktop = uiMode === "mobile" && isDesktopViewport;

  return (
    <div
      data-focus-calm={dnd.status?.visual_calm_active ? "true" : undefined}
      className={isMobilePreviewOnDesktop ? "mx-auto min-h-dvh max-w-[430px] border-x border-[var(--faserf-border)] shadow-2xl" : undefined}
    >
      {activeSubApp ? (
        <SubAppShellChrome
          subApp={activeSubApp}
          launcherOrigin={initialCtx.subAppContext?.launcherOrigin ?? subAppConfig?.launcherOrigin ?? null}
          subAppConfig={subAppConfig}
          backdrop={shellBackdrop}
          banners={shellBanners}
          mobileMiniBar={hasTrack ? <MediaPlayerBar variant="pill" /> : undefined}
          bottomBar={hasTrack ? <MediaPlayerBar variant="bar" /> : undefined}
          onOpenPalette={() => setPaletteOpen(true)}
          onOpenHandoff={() => openHandoffPicker()}
        >
          {shellBody}
        </SubAppShellChrome>
      ) : (
      <ResponsiveAppShell
        brandTitle={t("app.title")} brandSubtitle={shellMode === "music" ? "Music & Media" : t("app.subtitle")}
        brandIcon={<Disc3 className="h-5 w-5" />} navItems={flatNavItems} navGroups={navGroups} dockTabs={dockTabs}
        activeTab={route === "media" ? `media:${mediaTab}` : route} onSelectTab={handleDockSelect}
        pageTitle={pageTitle} amoled={mp.appearance.amoledBlack} density={mp.appearance.density} backdrop={shellBackdrop} forceMobile={isMobilePreviewOnDesktop}
        headerActions={
          <div className="flex items-center gap-1.5">
            <DemoHeaderControls uiModeResolved={uiModeResolved} onChangeUiMode={setUiMode} compact={isMobilePreviewOnDesktop} />
            <StatusPillHub items={statusItems} />
            <button type="button" onClick={() => setPaletteOpen(true)} title="Search" className="inline-flex min-h-[44px] min-w-[44px] items-center justify-center gap-2 rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-3 text-xs font-medium text-[var(--faserf-text)] transition hover:bg-[var(--faserf-surface-3)]">
              <Search className="h-3.5 w-3.5" aria-hidden="true" /><span className="sr-only sm:not-sr-only">Search</span>
              <kbd aria-hidden="true" className="hidden rounded bg-[var(--faserf-surface-3)] px-1.5 py-0.5 font-mono text-[10px] md:inline">⌘K</kbd>
            </button>
            <WellbeingQuickControls />
            <NotificationCenterHost />
            <button type="button" onClick={() => setRoute("settings")} aria-label={t("nav.settings")} title={t("nav.settings")} className="inline-flex min-h-[44px] min-w-[44px] items-center justify-center gap-1.5 rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-3 text-xs font-medium text-[var(--faserf-text)] transition hover:bg-[var(--faserf-surface-3)]">
              <Settings className="h-3.5 w-3.5" aria-hidden="true" /><span className="hidden sm:inline">{t("nav.settings")}</span>
            </button>
            <button type="button" onClick={() => openHandoffPicker()} aria-label={t("handoff.button")} title={t("handoff.button")} className="grid min-h-[44px] min-w-[44px] place-items-center rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] text-[var(--faserf-text)] transition hover:border-[var(--faserf-accent)]/50">
              <Share2 className="h-4 w-4" aria-hidden="true" />
            </button>
          </div>
        }
        banners={shellBanners} mobileMiniBar={hasTrack ? <MediaPlayerBar variant="pill" /> : undefined}
        bottomBar={hasTrack ? <MediaPlayerBar variant="bar" /> : undefined}
      >{shellBody}</ResponsiveAppShell>
      )}

      <AppModalsHost
        currentVersion={pkg.version} route={route} setRoute={setRoute} goMedia={goMedia}
        moreOpen={moreOpen} setMoreOpen={setMoreOpen} paletteOpen={paletteOpen} setPaletteOpen={setPaletteOpen}
        commands={commands} globalShortcutsOpen={globalShortcutsOpen} setGlobalShortcutsOpen={setGlobalShortcutsOpen}
        shortcutsOpen={mp.shortcutsOpen} setShortcutsOpen={mp.setShortcutsOpen}
        showWizard={showWizard} setupStatus={setupStatus} activePreset={activePreset}
        closeWizard={closeWizard} handleSetupCompleted={handleSetupCompleted}
        theme={theme} onThemeChange={handleThemeChange} meshEnabled={mp.appearance.meshEnabled}
        onToggleMesh={() => mp.setAppearance({ meshEnabled: !mp.appearance.meshEnabled })}
        isPlaying={mp.isPlaying} playTrack={(track) => void mp.playTrack(track)}
        pickerPayload={pickerPayload} setPickerPayload={setPickerPayload} onOpenHandoff={() => openHandoffPicker()}
        handoffTargets={handoff.targets} localDeviceId={handoff.deviceId}
        onRefreshTargets={() => void handoff.refreshTargets()} onDispatchHandoff={handoff.sendHandoff as never}
        onPullHandoff={(srcId) => handoff.pullHere(srcId)} pendingApproval={handoff.pendingApproval}
        onApprovePending={() => void handoff.approvePending()} onRejectPending={() => void handoff.rejectPending()}
      />
      {tvPairToken && (
        <TvPairApprovalModal
          token={tvPairToken}
          onClose={() => {
            setTvPairToken(null);
            clearTvPairTokenFromUrl();
          }}
        />
      )}
    </div>
  );
}

export function App() {
  const guest = resolveInitialNexScoreGuest();
  if (guest) return <CouchGuestControllerView roomCode={guest.roomCode} guestToken={guest.guestToken} />;
  const shareToken = typeof window !== "undefined" ? extractSharedSessionToken(window.location.pathname) : null;
  if (shareToken) return <GuestSessionJoinView shareToken={shareToken} />;
  return <MediaPlayerProvider><AppShellInner /></MediaPlayerProvider>;
}

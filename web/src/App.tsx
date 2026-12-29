import { useCallback, useEffect, useMemo, useState } from "react";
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
import { formatRouteHash, parseHashRoute, resolveInitialShellContext, type AppRouteId, type MediaSuiteTab } from "./lib/routeResolver";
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
import { isEditableTarget, matchesShortcutEvent } from "@faserf/pwa-core";
import { NotificationCenterHost } from "./components/NotificationCenterHost";
import { SubAppShellChrome } from "./components/SubAppShellChrome";
import { fetchSubAppConfig, type SubAppPublicConfig } from "./lib/subAppBridge";
import { APP_IDENTITY } from "./config/appIdentity";
import { MediaPlayerProvider, useMediaPlayer } from "./media/MediaPlayerContext";
import { MediaPlayerBar } from "./components/media/MediaPlayerBar";
import { GuestSessionJoinView } from "./components/sessions/GuestSessionJoinView";
import { CouchGuestControllerView } from "./components/nexscore/CouchGuestControllerView";
import { extractSharedSessionToken } from "./lib/sharedSessionApi";
import { PwaInstallBanner } from "./components/PwaInstallBanner";
import { TvPairApprovalModal } from "./components/TvPairApprovalModal";
import { WebTvShell } from "./components/WebTvShell";
import { useUiMode } from "./lib/uiMode";
import pkg from "../package.json";

export type RouteId = AppRouteId;

function AppShellInner() {
  const { t } = useI18n();
  const mp = useMediaPlayer();
  const initialCtx = useMemo(() => resolveInitialShellContext(), []);

  const [route, setRoute] = useState<RouteId>(initialCtx.initialRoute);
  const [pluginSlugParam, setPluginSlugParam] = useState<string | null>(initialCtx.initialPluginSlug ?? null);
  const [installRepoParam, setInstallRepoParam] = useState<string | null>(initialCtx.initialInstallRepoUrl ?? null);
  const [mediaTab, setMediaTab] = useState<MediaSuiteTab>(initialCtx.initialMediaTab);
  const [shellMode] = useState(initialCtx.mode);
  const [theme, setTheme] = useState<ThemeMode>(readStoredTheme);
  const { resolved: uiModeResolved, setUiMode } = useUiMode();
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
  const [paletteOpen, setPaletteOpen] = useState(false);
  const [globalShortcutsOpen, setGlobalShortcutsOpen] = useState(false);
  const [pendingHermesPrompt, setPendingHermesPrompt] = useState<string | null>(
    () => initialCtx.shareTarget?.text || initialCtx.shareTarget?.url || initialCtx.shareTarget?.title || null,
  );
  const [subAppConfig, setSubAppConfig] = useState<SubAppPublicConfig | null>(null);
  const [tvPairToken, setTvPairToken] = useState<string | null>(() => {
    if (typeof window === "undefined") return null;
    return new URLSearchParams(window.location.search).get("tv_pair")?.trim() || null;
  });
  const pwaRuntime = usePwaRuntime({ keepAwakeReason: route === "media" ? "media-hub" : null });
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

  useEffect(() => {
    const onHashChange = () => {
      const next = resolveInitialShellContext();
      if (next.initialRoute !== "home" || window.location.hash.toLowerCase().startsWith("#home")) {
        setRoute(next.initialRoute);
      }
      if (next.initialPluginSlug) setPluginSlugParam(next.initialPluginSlug);
      if (next.initialInstallRepoUrl) setInstallRepoParam(next.initialInstallRepoUrl);
      const parsed = parseHashRoute(window.location.hash);
      if (parsed.mediaTab) setMediaTab(parsed.mediaTab);
    };
    window.addEventListener("hashchange", onHashChange);
    window.addEventListener("popstate", onHashChange);
    return () => {
      window.removeEventListener("hashchange", onHashChange);
      window.removeEventListener("popstate", onHashChange);
    };
  }, []);

  useEffect(() => {
    if (typeof window === "undefined") return;
    if (window.location.hash.includes("tgWebAppData=")) return;
    const nextHash = formatRouteHash(route, mediaTab);
    if (nextHash !== window.location.hash) {
      window.history.replaceState(null, "", `${window.location.pathname}${window.location.search}${nextHash}`);
    }
  }, [route, mediaTab]);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        setPaletteOpen((v) => !v);
      } else if (!isEditableTarget(e.target) && matchesShortcutEvent(e, "?")) {
        e.preventDefault();
        setGlobalShortcutsOpen((v) => !v);
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, []);

  const handleThemeChange = useCallback((next: ThemeMode) => {
    setTheme(next);
    applyTheme(next);
  }, []);

  const goMedia = useCallback((tab: MediaSuiteTab) => {
    setMediaTab(tab);
    setRoute("media");
  }, []);

  const exportLocalState = useCallback((): UniversalHandoffPayload => {
    return {
      kind: route === "media" ? "music_audio" : "virtual_app",
      title: `${APP_IDENTITY.displayName} · ${route}`,
      virtual_app_id: route,
      virtual_app_route: route,
    };
  }, [route]);

  const handleIncomingHandoff = useCallback((payload: UniversalHandoffPayload) => {
    setRoute(resolveRouteFromPayload(payload));
  }, []);

  const handoff = useHandoffBus({
    activeApp: route,
    onIncomingHandoff: handleIncomingHandoff,
    exportLocalState,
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
    [goMedia],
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
    const enabled =
      route === "home" ||
      route === "plugins" ||
      route === "switchcraft" ||
      route === "nexscore" ||
      route === "smarthome" ||
      route === "settings" ||
      route === "about" ||
      route === "routines" ||
      route === "tv_studio" ||
      (route === "media" && mediaEnabled) ||
      (route === "hermes" && hermesEnabled) ||
      (route === "comms" && commsEnabled) ||
      ((route === "apps" || route === "antigravity") && appsEnabled);
    if (!enabled) {
      setRoute("home");
    }
  }, [route, mediaEnabled, hermesEnabled, commsEnabled, appsEnabled, hideUnavailableFeatures]);

  const activeRequirement = routeRequirement[route] ?? null;
  const shellBackdrop = (
    <LiquidMeshBackdrop
      enabled={false}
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
          <AppRouteContent
            route={route}
            mediaTab={mediaTab}
            setMediaTab={setMediaTab}
            setRoute={setRoute}
            initialPluginSlug={pluginSlugParam}
            initialInstallRepoUrl={installRepoParam}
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
        </div>
  );

  if (uiModeResolved === "tv") {
    return (
      <WebTvShell
        onNavigate={(tab) => setRoute(tab as RouteId)}
        onExitTvMode={() => setUiMode("desktop")}
      />
    );
  }

  return (
    <div data-focus-calm={dnd.status?.visual_calm_active ? "true" : undefined}>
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
        pageTitle={pageTitle} amoled={mp.appearance.amoledBlack} density={mp.appearance.density} backdrop={shellBackdrop}
        headerActions={
          <div className="flex items-center gap-1.5">
            <StatusPillHub items={statusItems} />
            <button type="button" onClick={() => setPaletteOpen(true)} title="Search" className="inline-flex min-h-[40px] items-center gap-2 rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-3 text-xs font-medium text-[var(--faserf-text)] transition hover:bg-[var(--faserf-surface-3)]">
              <Search className="h-3.5 w-3.5" aria-hidden="true" /><span className="sr-only sm:not-sr-only">Search</span>
              <kbd aria-hidden="true" className="hidden rounded bg-[var(--faserf-surface-3)] px-1.5 py-0.5 font-mono text-[10px] md:inline">⌘K</kbd>
            </button>
            <NotificationCenterHost />
            <button type="button" onClick={() => setRoute("settings")} aria-label={t("nav.settings")} title={t("nav.settings")} className="inline-flex min-h-[40px] items-center gap-1.5 rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] px-3 text-xs font-medium text-[var(--faserf-text)] transition hover:bg-[var(--faserf-surface-3)]">
              <Settings className="h-3.5 w-3.5" aria-hidden="true" /><span className="hidden sm:inline">{t("nav.settings")}</span>
            </button>
            <button type="button" onClick={() => openHandoffPicker()} aria-label={t("handoff.button")} title={t("handoff.button")} className="grid min-h-[40px] min-w-[40px] place-items-center rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface-2)] text-[var(--faserf-text)] transition hover:border-[var(--faserf-accent)]/50">
              <Share2 className="h-4 w-4" aria-hidden="true" />
            </button>
          </div>
        }
        banners={shellBanners} mobileMiniBar={hasTrack ? <MediaPlayerBar variant="pill" /> : undefined}
        bottomBar={hasTrack ? <MediaPlayerBar variant="bar" /> : undefined}
      >{shellBody}</ResponsiveAppShell>
      )}

      <AppModalsHost
        currentVersion={pkg.version}
        route={route}
        setRoute={setRoute}
        goMedia={goMedia}
        moreOpen={moreOpen}
        setMoreOpen={setMoreOpen}
        paletteOpen={paletteOpen}
        setPaletteOpen={setPaletteOpen}
        commands={commands}
        globalShortcutsOpen={globalShortcutsOpen}
        setGlobalShortcutsOpen={setGlobalShortcutsOpen}
        shortcutsOpen={mp.shortcutsOpen}
        setShortcutsOpen={mp.setShortcutsOpen}
        showWizard={showWizard}
        setupStatus={setupStatus}
        activePreset={activePreset}
        closeWizard={closeWizard}
        handleSetupCompleted={handleSetupCompleted}
        theme={theme}
        onThemeChange={handleThemeChange}
        meshEnabled={mp.appearance.meshEnabled}
        onToggleMesh={() => mp.setAppearance({ meshEnabled: !mp.appearance.meshEnabled })}
        isPlaying={mp.isPlaying}
        playTrack={(track) => void mp.playTrack(track)}
        pickerPayload={pickerPayload}
        setPickerPayload={setPickerPayload}
        onOpenHandoff={() => openHandoffPicker()}
        handoffTargets={handoff.targets}
        localDeviceId={handoff.deviceId}
        onRefreshTargets={() => void handoff.refreshTargets()}
        onDispatchHandoff={handoff.sendHandoff as never}
        onPullHandoff={(srcId) => handoff.pullHere(srcId)}
        pendingApproval={handoff.pendingApproval}
        onApprovePending={() => void handoff.approvePending()}
        onRejectPending={() => void handoff.rejectPending()}
      />
      {tvPairToken && (
        <TvPairApprovalModal
          token={tvPairToken}
          onClose={() => {
            setTvPairToken(null);
            if (typeof window !== "undefined") {
              const url = new URL(window.location.href);
              url.searchParams.delete("tv_pair");
              window.history.replaceState({}, "", url.toString());
            }
          }}
        />
      )}
    </div>
  );
}

export function App() {
  if (typeof window !== "undefined") {
    const params = new URLSearchParams(window.location.search);
    const nexscoreRoom = params.get("nexscore_room")?.trim();
    const guestToken = params.get("guest_token")?.trim();
    if (nexscoreRoom && guestToken) {
      return <CouchGuestControllerView roomCode={nexscoreRoom} guestToken={guestToken} />;
    }
  }
  const shareToken = typeof window !== "undefined" ? extractSharedSessionToken(window.location.pathname) : null;
  if (shareToken) return <GuestSessionJoinView shareToken={shareToken} />;
  return <MediaPlayerProvider><AppShellInner /></MediaPlayerProvider>;
}

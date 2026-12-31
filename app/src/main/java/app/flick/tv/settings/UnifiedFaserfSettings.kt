// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.flick.tv.BuildConfig
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FlickApplication
import app.flick.tv.settings.facets.CinemaSettingsPluginFacet
import app.flick.tv.settings.facets.HermesSettingsPluginFacet
import app.flick.tv.settings.facets.LauncherExtrasSettingsPluginFacet
import app.flick.tv.settings.facets.MediaHubSettingsPluginFacet
import app.flick.tv.settings.facets.PrivateDnsSettingsPluginFacet
import app.flick.tv.settings.facets.ServersAndCastSettingsPluginFacet
import app.flick.tv.settings.facets.VideoSettingsPluginFacet
import app.flick.tv.ui.components.LauncherSoundscapeHost
import app.flick.tv.updates.UpdatePhase
import app.flick.tv.updates.UpdateState
import de.faserf.cast.crypto.CastPairedPeer
import de.faserf.cinemaproto.settings.CinemaSettings
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.NewsletterPreferencesHelper
import de.faserf.common.TuningConfigStore
import de.faserf.designsystem.tokens.LocalFaserfIsDark
import de.faserf.designsystem.tokens.LocalFaserfIsOled
import de.faserf.hamqtt.FleetUpdateOrchestrator
import de.faserf.hamqtt.HaRemoteSettingsWsClient
import de.faserf.remotesettings.HybridRemoteSettingsTransport
import de.faserf.remotesettings.RemoteDevicePlatform
import de.faserf.remotesettings.RemoteSettingsSessionManager
import de.faserf.settingsui.AdaptiveFaserfSettingsHost
import de.faserf.settingsui.GoogleTvStreamerSettingsShell
import de.faserf.settingsui.PluginSettingsAggregator
import de.faserf.settingsui.RemoteSettingsSchemaAdapter
import de.faserf.settingsui.SettingsAccountHeader
import de.faserf.settingsui.SettingsBadge
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsDeviceSwitcher
import de.faserf.settingsui.SettingsDeviceTarget
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsSchema
import de.faserf.settingsui.SettingsSection
import de.faserf.settingsui.SettingsTone
import de.faserf.settingsui.SettingsTopPillarId

/**
 * Single unified adaptive Settings host composing core OS/General/Appearance/Advanced sections,
 * all built-in + third-party plugins via [PluginSettingsAggregator], and the embedded
 * `UnifiedPluginAndUpdateHub` inside the `plugins_updates` pillar.
 */
@Composable
fun UnifiedFaserfSettingsHost(
    configStore: EcosystemConfigStore,
    tuningStore: TuningConfigStore,
    ambilightStatusText: String,
    cinemaSettings: CinemaSettings = CinemaSettings(),
    onUpdateCinemaSettings: ((CinemaSettings) -> CinemaSettings) -> Unit = {},
    updateState: UpdateState = UpdateState(),
    castBoundPort: Int = -1,
    pairedCastPeers: List<CastPairedPeer> = emptyList(),
    onUnpairCastPeer: (String) -> Unit = {},
    openIntent: (Intent) -> Unit,
    onOpenCoreSettings: () -> Unit,
    onOpenRemote: () -> Unit,
    onOpenMediaHub: () -> Unit,
    onOpenCinema: () -> Unit = onOpenMediaHub,
    onOpenVideo: () -> Unit = {},
    onOpenStore: () -> Unit = {},
    onOpenHermes: () -> Unit,
    onOpenQrLogin: () -> Unit,
    onOpenUpdates: () -> Unit,
    onOpenScreensaverSettings: () -> Unit,
    onResetDefaultLayout: () -> Unit,
    onTriggerBackup: () -> Unit,
    onTriggerRestore: () -> Unit,
    onAmbilightCalibrate: () -> Unit,
    onAmbilightRestore: () -> Unit,
    onOpenDocsUrl: (String) -> Unit,
    onMessage: (String) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    initialSectionId: String? = null,
    initialEntryId: String? = null,
    soundscapeEngine: de.faserf.settingsui.sound.LauncherSoundscapeEngine? = null,
    onOpenWallpaperAndStyle: () -> Unit = {},
    onOpenPwaManager: () -> Unit = {},
) {
    val context = LocalContext.current
    val cfg by configStore.state.collectAsState()
    val tuning by tuningStore.state.collectAsState()
    val eco = remember(context) { (context.applicationContext as? FlickApplication)?.ecosystem }
    val orchestrator = remember(context) { FleetUpdateOrchestrator.getOrCreate(context) }
    val updateItems by orchestrator.allItems.collectAsState()
    val activeSoundscape = remember(context, soundscapeEngine) { soundscapeEngine ?: LauncherSoundscapeHost.engine(context) }
    LaunchedEffect(cfg.launcherSoundscapesEnabled, cfg.launcherSoundscapeProfile, cfg.launcherSoundscapeVolumePct, activeSoundscape) {
        activeSoundscape.updateConfig(LauncherSoundscapeHost.toSoundConfig(cfg))
    }
    val phoneCfg by remember(context) { app.flick.tv.phone.PhoneLauncherPrefsStore.get(context) }.state.collectAsState()
    val dsStore = remember(context) { app.flick.tv.phone.DiscoverAndSmartSpaceStore.get(context) }
    val discoverCfg by dsStore.discover.collectAsState()
    val smartSpaceCfg by dsStore.smartSpace.collectAsState()
    var localPrefRev by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            localPrefRev++
        }
        val names = listOf(
            "faserf_tv_dream_prefs",
            "faserf_default_home_prefs",
            "faserf_automation_sensor_prefs",
            "cevlon_performance_prefs",
        )
        val prefsList = names.map { context.applicationContext.getSharedPreferences(it, Context.MODE_PRIVATE) }
        prefsList.forEach { it.registerOnSharedPreferenceChangeListener(listener) }
        onDispose { prefsList.forEach { it.unregisterOnSharedPreferenceChangeListener(listener) } }
    }
    val isTv = BuildConfig.TV_ONLY || !DeviceModeHelper.isPhoneMode(context, cfg.formFactorOverride)
    val scope = rememberCoroutineScope()
    val clipboard = remember(context) { context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager }

    var showCredits by remember { mutableStateOf(false) }
    var showPresetPicker by remember { mutableStateOf(false) }
    var editingMpvConf by remember { mutableStateOf(false) }
    var editingVirtualAndroid by remember { mutableStateOf(false) }
    var editingPixelAi by remember { mutableStateOf(false) }
    var editingLibraryBadges by remember { mutableStateOf(false) }
    var editingRecFilter by remember { mutableStateOf<RecFilterField?>(null) }
    var editingVideoFilter by remember { mutableStateOf<VideoFilterField?>(null) }
    var editingNewsletterEmail by remember { mutableStateOf(false) }
    var newsletterPrefs by remember { mutableStateOf(NewsletterPreferencesHelper.defaultPreferences()) }
    var newsletterStatus by remember { mutableStateOf("Ready") }
    var activeSectionId by remember(initialSectionId) { mutableStateOf(initialSectionId) }
    var activeEntryId by remember(initialEntryId) { mutableStateOf(initialEntryId) }
    var osStatusTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(cfg.jellyfinUrl, cfg.jellyfinApiKey) {
        if (cfg.jellyfinUrl.isNotBlank() && cfg.jellyfinApiKey.isNotBlank()) {
            NewsletterPreferencesHelper.getPreferences(cfg)
                .onSuccess { newsletterPrefs = it; newsletterStatus = "Synced with StreamHub" }
        }
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) osStatusTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val liveOsStatus = remember(context, osStatusTick) { PixelOsLiveStatusProvider.read(context) }

    val haRemoteWsClient = remember(eco, context, configStore, tuningStore, isTv) {
        eco?.meshWsClient ?: run {
            val remoteProvider = AndroidRemoteSettingsProvider(
                context, configStore, tuningStore, isTv = isTv,
                pluginRegistry = eco?.pluginStoreController?.registry,
                pluginConfigStore = eco?.pluginStoreController?.configStore,
            )
            HaRemoteSettingsWsClient(
                localSchemaProvider = { remoteProvider.buildSchema() },
                localMutator = { req -> remoteProvider.applyMutation(req) },
            )
        }
    }
    val remoteSession = remember(cfg.deviceId, cfg.deviceName, isTv, haRemoteWsClient, scope) {
        val localId = cfg.deviceId.ifBlank { android.os.Build.MODEL.orEmpty().ifBlank { "android" } }
        val localName = if (!isTv && cfg.deviceName.equals("Android TV", ignoreCase = true)) {
            android.os.Build.MODEL.orEmpty().ifBlank { "Android Phone" }
        } else cfg.deviceName.ifBlank { "Android Device" }
        RemoteSettingsSessionManager(
            localDeviceId = localId,
            localDeviceName = localName,
            localPlatform = if (isTv) RemoteDevicePlatform.ANDROID_TV else RemoteDevicePlatform.ANDROID_PHONE,
            transport = HybridRemoteSettingsTransport(haTransport = haRemoteWsClient),
            scope = scope,
            onToast = onMessage,
        )
    }
    val remoteState by remoteSession.state.collectAsState()
    DisposableEffect(remoteSession, haRemoteWsClient, eco) {
        remoteSession.start()
        onDispose {
            remoteSession.stop()
            if (eco == null) haRemoteWsClient.disconnect()
        }
    }
    val deviceSwitcher = remember(remoteState.devices, remoteState.selectedDeviceId, remoteState.syncStatusLabel, remoteSession) {
        SettingsDeviceSwitcher(
            devices = remoteState.devices.map { d ->
                SettingsDeviceTarget(d.deviceId, d.name, d.platform.wireId, d.online, d.isLocal, d.lastSeenIso)
            },
            selectedDeviceId = remoteState.selectedDeviceId,
            onSelectDevice = { remoteSession.selectDevice(it) },
            statusLabel = remoteState.syncStatusLabel.takeIf { it.isNotBlank() },
        )
    }

    val pluginStoreUiState = if (eco != null) eco.pluginStoreController.uiState.collectAsState().value else null
    val pendingUpdateCount = remember(updateItems, updateState.phase, pluginStoreUiState) {
        val pendingEngineItems = updateItems.filter { it.isDetected() && it.hasUpdate && it.skippedVersion != it.latestVersion }
        val trackedPluginSlugs = pendingEngineItems
            .filter { it.kind == de.faserf.updater.UpdateTargetKind.LAUNCHER_PLUGINS }
            .mapTo(mutableSetOf()) { it.packageName.ifBlank { it.sourceRef } }
        val baseCount = if (pendingEngineItems.isNotEmpty()) pendingEngineItems.size
        else if (updateState.phase == UpdatePhase.Available || updateState.phase == UpdatePhase.Ready) 1 else 0
        resolvePluginsUpdatesBadgeCount(baseCount, eco?.pluginStoreController, trackedPluginSlugs)
    }

    val buttonMapperRev by de.faserf.hamqtt.ButtonMapperStore.revision.collectAsState()
    val buttonMapperDiagTick by de.faserf.hamqtt.LauncherAccessibilityService.buttonMapperEngine.diagnosticsTick.collectAsState()

    val schema = remember(
        context, cfg, phoneCfg, discoverCfg, smartSpaceCfg, localPrefRev, tuning, ambilightStatusText, isTv, cinemaSettings, castBoundPort,
        pairedCastPeers, updateState, liveOsStatus, newsletterPrefs, newsletterStatus, activeSoundscape,
        deviceSwitcher, pendingUpdateCount, buttonMapperRev, buttonMapperDiagTick,
    ) {
        val exportCinemaJson = { UnifiedSettingsClipboardHelper.exportCinemaJson(context, clipboard, cinemaSettings, onMessage) }
        val importCinemaJson = { UnifiedSettingsClipboardHelper.importCinemaJson(context, clipboard, onUpdateCinemaSettings, onMessage) }
        val openSettingsChildOverlay: (EcosystemOverlay) -> Unit = { target ->
            if (eco != null) eco.openOverlay(target, pushToBackStack = true)
            else onMessage("This screen is temporarily unavailable")
        }
        val osAndLauncher = buildOsAndLauncherSections(
            context = context, configStore = configStore, tuningStore = tuningStore, phoneCfg = phoneCfg,
            openIntent = openIntent, onOpenCoreSettings = onOpenCoreSettings,
            onOpenScreensaverSettings = onOpenScreensaverSettings, onResetDefaultLayout = onResetDefaultLayout,
            onTriggerBackup = onTriggerBackup, onTriggerRestore = onTriggerRestore,
            onEditRecFilterField = { editingRecFilter = it }, soundscapeEngine = activeSoundscape,
            onOpenPwaManager = onOpenPwaManager, liveStatus = liveOsStatus,
            onOpenUpdates = onOpenUpdates,
            onOpenPrivateDns = { openSettingsChildOverlay(EcosystemOverlay.PrivateDns) },
            onOpenNotificationBlocker = { openSettingsChildOverlay(EcosystemOverlay.NotificationBlocker) },
            onOpenNotificationChannels = { openSettingsChildOverlay(EcosystemOverlay.NotificationChannels) },
            onOpenTailscale = { openSettingsChildOverlay(EcosystemOverlay.Tailscale) },
            onOpenDbf = { openSettingsChildOverlay(EcosystemOverlay.DbfDepartures) },
            onOpenIssueReporter = { openSettingsChildOverlay(EcosystemOverlay.IssueReporter) },
            onRefreshOsStatus = { osStatusTick++ },
            onMessage = onMessage,
            onLocalPrefMutated = { localPrefRev++ },
        )
        val osSection = osAndLauncher.first().copy(id = SettingsTopPillarId.OS_SETTINGS.wireId, order = 0)
        val launcherGroups = if (isTv) osAndLauncher.getOrNull(1)?.groups.orEmpty() else {
            buildPhoneHomeSection(
                context, onMessage, onOpenWallpaperAndStyle, configStore,
                onOpenScreensaverSettings, onOpenPwaManager, osAndLauncher.getOrNull(1)?.groups.orEmpty(),
                phoneCfg = phoneCfg, onLocalPrefMutated = { localPrefRev++ },
            ).groups
        }
        val presetsSection = buildPresetsAndProfilesSection(
            context, configStore, tuningStore, isTv, scope,
            onOpenPresetPicker = { showPresetPicker = true },
            onOpenSetupWizard = { openSettingsChildOverlay(EcosystemOverlay.SetupWizard) },
            onMessage = onMessage,
        )
        val generalSection = SettingsSection(
            id = SettingsTopPillarId.GENERAL.wireId, title = "General",
            subtitle = "Home screen layout, presets, PWA apps & behavior",
            iconKey = "general", iconTint = SettingsTone.PRIMARY, order = 1,
            categoryGroup = SettingsTopPillarId.GENERAL.wireId,
            keywords = listOf("general", "launcher", "home", "grid", "presets", "backup", "pwa"),
            groups = launcherGroups + presetsSection.groups,
        )
        val appearanceSection = SettingsSection(
            id = SettingsTopPillarId.APPEARANCE.wireId, title = "Appearance",
            subtitle = "Wallpaper & style, Material You palettes, icons & clock",
            iconKey = "appearance", iconTint = SettingsTone.PURPLE, order = 2,
            categoryGroup = SettingsTopPillarId.APPEARANCE.wireId,
            keywords = listOf("appearance", "wallpaper", "style", "theme", "material you", "color", "oled"),
            groups = listOf(
                SettingsCardGroup(
                    id = "appearance_personalization", title = "Personalization",
                    entries = listOf(
                        SettingsEntry.Action("open_wallpaper_and_style", "Open Wallpaper & style", "Live Home preview, curated collections & Monet colors", iconKey = "palette", iconTint = SettingsTone.PURPLE, onClick = onOpenWallpaperAndStyle),
                        SettingsEntry.Toggle("ws_dynamic_color_quick", "Material You Dynamic Color", "Tint surfaces and accents across Phone & TV", iconKey = "palette", iconTint = SettingsTone.PRIMARY, checked = cfg.dynamicColorEnabled, onCheckedChange = { v -> configStore.update { it.copy(dynamicColorEnabled = v) } }),
                    ),
                ),
            ),
        )
        val connectionsSection = SettingsSection(
            id = SettingsTopPillarId.CONNECTIONS.wireId, title = "Connections",
            subtitle = "Servers, Cast, Cinema, Video Hub, Media Hub, Hermes & Private DNS",
            iconKey = "connections", iconTint = SettingsTone.TEAL, order = 3,
            categoryGroup = SettingsTopPillarId.CONNECTIONS.wireId,
            keywords = listOf("connections", "servers", "cast", "cinema", "video", "music", "media", "hermes", "dns", "preview"),
            groups = listOf(
                SettingsCardGroup(
                    id = "connections_facets_group", title = "Connected Services & Facets",
                    entries = listOf(
                        ServersAndCastSettingsPluginFacet.buildSubPage(context, configStore, castBoundPort, pairedCastPeers, onUnpairCastPeer, onOpenCinema, onOpenQrLogin, { editingVirtualAndroid = true }, { onOpenDocsUrl("faserf-app://virtual-android") }, onMessage, onOpenPixelAiSettings = { editingPixelAi = true }),
                        MediaHubSettingsPluginFacet.buildSubPage(context, configStore, tuningStore, ambilightStatusText, newsletterPrefs, newsletterStatus, scope, { newsletterPrefs = it }, { newsletterStatus = it }, { editingNewsletterEmail = true }, onOpenRemote, onOpenMediaHub, onAmbilightCalibrate, onAmbilightRestore, onMessage),
                        CinemaSettingsPluginFacet.buildSubPage(cinemaSettings, cfg.jellyfinLibraryBadgeMappings, onUpdateCinemaSettings, onOpenCinema, exportCinemaJson, importCinemaJson, { editingMpvConf = true }, { editingLibraryBadges = true }),
                        VideoSettingsPluginFacet.buildSubPage(context, configStore, scope, onOpenVideo, { editingVideoFilter = it }, onMessage),
                        HermesSettingsPluginFacet.buildSubPage(context, configStore, updateState, onOpenHermes, onOpenQrLogin, onOpenUpdates, onOpenDocsUrl, { showCredits = true }, onMessage),
                        PrivateDnsSettingsPluginFacet.buildSubPage { openSettingsChildOverlay(EcosystemOverlay.PrivateDns) },
                    ),
                ),
            ),
        )
        val pluginsUpdatesSection = SettingsSection(
            id = SettingsTopPillarId.PLUGINS_UPDATES.wireId, title = "Plugins & Updates",
            subtitle = if (pendingUpdateCount > 0) "$pendingUpdateCount pending update(s) · Installed & Marketplace" else "Updates, Installed plugins & Marketplace",
            iconKey = "plugins_updates", iconTint = if (pendingUpdateCount > 0) SettingsTone.PRIMARY else SettingsTone.TEAL,
            badge = if (pendingUpdateCount > 0) SettingsBadge("$pendingUpdateCount", SettingsTone.ERROR) else null,
            order = 4, categoryGroup = SettingsTopPillarId.PLUGINS_UPDATES.wireId,
            keywords = listOf("plugins", "updates", "store", "marketplace", "ota", "extensions", "sync"),
            groups = listOf(
                SettingsCardGroup(
                    id = "plugins_updates_hub_group", title = "Unified Hub",
                    entries = listOf(
                        SettingsEntry.CustomSlot(
                            id = "plugins_updates_hub_entry", title = "Plugins & Updates Hub",
                            summary = "Manage launcher OTA, fleet updates, installed plugins & marketplace",
                            iconKey = "plugins_updates", slotKey = PLUGINS_UPDATES_HUB_SLOT,
                            keywords = listOf("plugins", "updates", "ota", "marketplace"),
                        ),
                        SettingsEntry.Action("open_legacy_store", "Open Classic Store & AI Studio", "Full-screen plugin studio and audio extension tools", iconKey = "apps", onClick = onOpenStore),
                    ),
                ),
            ),
        )
        val aboutGroups = buildUnifiedUpdateHubGroups(context, configStore, updateState, onOpenUpdates, onOpenDocsUrl, { showCredits = true }, onMessage)
        val advancedSection = SettingsSection(
            id = SettingsTopPillarId.ADVANCED.wireId, title = "Advanced",
            subtitle = "Ambilight, Remote ADB, EyeCare, Diagnostics & About v${BuildConfig.VERSION_NAME}",
            iconKey = "advanced", iconTint = SettingsTone.AMBER, order = 5,
            categoryGroup = SettingsTopPillarId.ADVANCED.wireId,
            keywords = listOf("advanced", "ambilight", "adb", "diagnostics", "about", "version", "credits", "eyecare", "dnd"),
            groups = listOf(
                SettingsCardGroup(
                    id = "advanced_extras_group", title = "Device Utilities & Diagnostics",
                    entries = listOf(
                        LauncherExtrasSettingsPluginFacet.buildSubPage(
                            context, configStore, tuningStore, ambilightStatusText, onOpenRemote, onOpenMediaHub,
                            onAmbilightCalibrate, onAmbilightRestore,
                            { openSettingsChildOverlay(EcosystemOverlay.NotificationBlocker) },
                            { openSettingsChildOverlay(EcosystemOverlay.IssueReporter) },
                            { openSettingsChildOverlay(EcosystemOverlay.Tailscale) },
                            { openSettingsChildOverlay(EcosystemOverlay.DbfDepartures) },
                        ),
                    ),
                ),
            ) + aboutGroups,
        )
        val displayDevice = if (!isTv && cfg.deviceName.equals("Android TV", ignoreCase = true)) {
            android.os.Build.MODEL.orEmpty().ifBlank { de.faserf.common.ProjectIdentityDefaults.DISPLAY_NAME }
        } else cfg.deviceName
        val baseSchema = SettingsSchema(
            sections = listOf(osSection, generalSection, appearanceSection, connectionsSection, pluginsUpdatesSection, advancedSection),
            tvTopLevelOrder = listOf(
                SettingsTopPillarId.OS_SETTINGS.wireId, SettingsTopPillarId.GENERAL.wireId,
                SettingsTopPillarId.APPEARANCE.wireId, SettingsTopPillarId.CONNECTIONS.wireId,
                SettingsTopPillarId.PLUGINS_UPDATES.wireId, SettingsTopPillarId.ADVANCED.wireId,
            ),
            deviceSwitcher = deviceSwitcher,
            accountHeader = SettingsAccountHeader(
                displayName = displayDevice,
                subtitle = if (cfg.hermesConfigured) "Connected to Hermes Hub" else "Offline / Local Mode",
                deviceLabel = "v${BuildConfig.VERSION_NAME}",
                initials = displayDevice.take(2).uppercase().ifBlank { "SH" },
                badge = SettingsBadge(if (isTv) "TV" else "Phone", SettingsTone.INFO),
                onClick = onOpenQrLogin,
            ),
        )
        val controller = eco?.pluginStoreController
        if (controller != null) {
            PluginSettingsAggregator.mergeIntoSchema(
                baseSchema = baseSchema,
                registry = controller.registry,
                configStore = controller.configStore,
                platform = controller.currentPlatform,
                onAction = { slug, actionId, deepLink ->
                    if (!deepLink.isNullOrBlank()) onOpenDocsUrl(deepLink)
                    else onMessage("Action '$actionId' invoked on $slug")
                },
            )
        } else baseSchema
    }

    val activeSchema = remember(schema, remoteState.isViewingRemote, remoteState.activeRemoteSchema, deviceSwitcher, remoteSession) {
        val remote = remoteState.activeRemoteSchema
        if (remoteState.isViewingRemote && remote != null) {
            RemoteSettingsSchemaAdapter.toSettingsSchema(remote, deviceSwitcher) { req -> remoteSession.requestMutation(req) }
        } else schema
    }
    val customSlotRenderer: @Composable (String) -> Unit = { slotKey ->
        UnifiedFaserfCustomSlotContent(
            slotKey = slotKey, context = context, eco = eco, isTv = isTv,
            initialHubTabWire = activeEntryId, scope = scope,
            onOpenDocsUrl = onOpenDocsUrl,
            onOpenPluginSettings = { slug ->
                val (targetSection, targetEntry) = resolvePluginSettingsTarget(activeSchema, slug)
                activeSectionId = targetSection
                activeEntryId = targetEntry
            },
            onMessage = onMessage,
        )
    }
    val activeScheme = androidx.compose.material3.MaterialTheme.colorScheme
    if (isTv) {
        GoogleTvStreamerSettingsShell(
            schema = activeSchema, title = "Settings", oled = LocalFaserfIsOled.current,
            overrideColorScheme = activeScheme, soundscapeEngine = activeSoundscape,
            initialSectionId = activeSectionId, initialEntryId = activeEntryId,
            customSlotRenderer = customSlotRenderer, onDismissOverlay = onExit, modifier = modifier,
        )
    } else {
        AdaptiveFaserfSettingsHost(
            schema = activeSchema, title = "Settings", isTv = false,
            isDark = LocalFaserfIsDark.current, oled = LocalFaserfIsOled.current,
            followSystemTheme = cfg.dynamicColorEnabled, overrideColorScheme = activeScheme,
            initialSectionId = activeSectionId, initialEntryId = activeEntryId,
            customSlotRenderer = customSlotRenderer, onExit = onExit, modifier = modifier,
        )
    }

    UnifiedFaserfSettingsDialogs(
        cfg = cfg, isTv = isTv, configStore = configStore, tuningStore = tuningStore, eco = eco,
        remoteSession = remoteSession, scope = scope, cinemaSettings = cinemaSettings,
        onUpdateCinemaSettings = onUpdateCinemaSettings, newsletterPrefs = newsletterPrefs,
        onNewsletterPrefsChange = { p, st -> newsletterPrefs = p; if (st != null) newsletterStatus = st },
        editingNewsletterEmail = editingNewsletterEmail, onDismissNewsletterEmail = { editingNewsletterEmail = false },
        showCredits = showCredits, onDismissCredits = { showCredits = false },
        showPresetPicker = showPresetPicker, onDismissPresetPicker = { showPresetPicker = false },
        editingLibraryBadges = editingLibraryBadges, onDismissLibraryBadges = { editingLibraryBadges = false },
        editingMpvConf = editingMpvConf, onDismissMpvConf = { editingMpvConf = false },
        editingRecFilter = editingRecFilter, onDismissRecFilter = { editingRecFilter = null },
        editingVideoFilter = editingVideoFilter, onDismissVideoFilter = { editingVideoFilter = null },
        editingVirtualAndroid = editingVirtualAndroid, onDismissVirtualAndroid = { editingVirtualAndroid = false },
        onMessage = onMessage,
    )
    if (editingPixelAi) {
        PixelAiSettingsDialog(
            cfg = cfg,
            configStore = configStore,
            onDismiss = { editingPixelAi = false },
        )
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import app.flick.tv.cast.UniversalHandoffSheetHost
import app.flick.tv.home.HermesDjHandler
import app.flick.tv.phone.PhoneLauncherPrefsStore
import app.flick.tv.phone.PhoneWorkspaceStore
import app.flick.tv.ui.theme.FlickTheme
import app.flick.tv.vapp.VirtualAppIdentityCatalog
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.platform.Android18PlatformCompat
import de.faserf.feature.pixelai.LauncherAppFunctionsBridge
import de.faserf.notify.android.VirtualAppNotificationRegistry
import de.faserf.plugin.PluginAppIdentity
import de.faserf.virtualapps.VirtualAppCategory
import de.faserf.virtualapps.VirtualAppIdentity
import de.faserf.virtualapps.VirtualAppIdentityPrefs
import de.faserf.virtualapps.VirtualAppManifest
import de.faserf.virtualapps.VirtualAppRegistry
import de.faserf.virtualapps.VirtualAppSubAppInfoSheet
import de.faserf.virtualapps.VirtualAppTaskLauncher
import kotlinx.coroutines.launch

/**
 * Standalone multi-document Activity elevating every Virtual App to a first-class Android
 * Sub-App with a deduplicated Recents card, branded icon/title/accent color, `LocusId`,
 * process-death state restore, live `onNewIntent()` switching, and Sub-App Info sheet.
 */
open class VirtualAppHostActivity : FragmentActivity() {
    protected open val defaultSurfaceId: String? = null
    private var currentSurfaceId by mutableStateOf(VirtualAppRegistry.CORE_SETTINGS)
    private var currentSectionId by mutableStateOf<String?>(null)
    private var currentExtras by mutableStateOf<Bundle?>(null)
    private var launchNonce by mutableStateOf(0)
    private var showSubAppInfo by mutableStateOf(false)
    private var ownIdentityEnabled by mutableStateOf(true)
    private var localOverlayStack by mutableStateOf<List<EcosystemOverlay>>(emptyList())
    private var systemBackObserver: AutoCloseable? = null

    private val wallpaperPhotosLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        val app = application as FlickApplication
        lifecycleScope.launch {
            try {
                app.runtime.wallpapers.addSelectedPhotos(uris.map { it.toString() })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.widget.Toast.makeText(
                    this@VirtualAppHostActivity,
                    e.message?.take(160) ?: "Could not add selected photos",
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private val wallpaperFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val app = application as FlickApplication
        lifecycleScope.launch {
            try {
                app.runtime.wallpapers.selectFolder(uri.toString())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.widget.Toast.makeText(
                    this@VirtualAppHostActivity,
                    e.message?.take(160) ?: "Could not select photo folder",
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        if (!BuildConfig.TV_ONLY && !DeviceModeHelper.isTvHardware(this)) {
            Android18PlatformCompat.enableUltraHdrIfSupported(window)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { window.colorMode = android.content.pm.ActivityInfo.COLOR_MODE_DEFAULT }
        }
        systemBackObserver = Android18PlatformCompat.registerSystemBackObserver(this) {
            FaserfLogger.d("VirtualAppHost", "System Back-to-Home observed for $currentSurfaceId")
        }
        if (Build.VERSION.SDK_INT >= 34) {
            runCatching {
                clearOverrideActivityTransition(OVERRIDE_TRANSITION_OPEN)
                clearOverrideActivityTransition(OVERRIDE_TRANSITION_CLOSE)
            }
        }

        val initialSurface = VirtualAppTaskLauncher.restoreSurfaceId(savedInstanceState)
            ?: resolveSurfaceId(intent)
        val initialSection = VirtualAppTaskLauncher.restoreSectionId(savedInstanceState)
            ?: intent?.getStringExtra(EXTRA_SECTION)
        val initialExtras = savedInstanceState?.getBundle(STATE_EXTRAS)?.let { Bundle(it) }
            ?: intent?.extras?.let { Bundle(it) }
        if (maybeRedirectToFusedTvTab(initialSurface, initialSection, initialExtras)) return
        applyActiveSurface(initialSurface, initialSection, initialExtras)

        val app = application as FlickApplication
        val ecosystem = app.ecosystem
        val toastMsg: (String) -> Unit = { msg ->
            runOnUiThread {
                android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
            }
        }

        setContent {
            val ecoCfg by ecosystem.configStore.state.collectAsState()
            val tuning by ecosystem.tuning.state.collectAsState()
            val wallpaperSettings by app.runtime.wallpapers.settings.collectAsState()
            val currentWallpaper by app.runtime.wallpapers.current.collectAsState()
            val djScope = rememberCoroutineScope()
            val djHandler = remember(djScope) {
                HermesDjHandler(djScope, ecosystem.configStore, ecosystem.tuning, { ecosystem.playbackController }, {}, toastMsg)
            }
            val baseDensity = LocalDensity.current
            val scaledDensity = remember(baseDensity, tuning.uiTextScale) {
                Density(baseDensity.density, baseDensity.fontScale * tuning.uiTextScale.coerceIn(0.8f, 1.6f))
            }
            val baseOverlay = remember(currentSurfaceId, currentSectionId, currentExtras, launchNonce) {
                VirtualAppOverlayCodec.overlayForSurface(currentSurfaceId, currentSectionId, currentExtras)
            }
            val activeOverlay = localOverlayStack.lastOrNull() ?: baseOverlay
            val isTv = BuildConfig.TV_ONLY || DeviceModeHelper.isTvHardware(this@VirtualAppHostActivity)
            androidx.activity.compose.BackHandler(enabled = localOverlayStack.isNotEmpty() && !showSubAppInfo) {
                localOverlayStack = localOverlayStack.dropLast(1)
            }

            androidx.compose.runtime.CompositionLocalProvider(
                LocalDensity provides scaledDensity,
                de.faserf.designsystem.shell.LocalFaserfAutoHideBottomBarEnabled provides ecoCfg.autoHideBottomBarEnabled,
            ) {
                FlickTheme(largeText = false, useDynamicColor = ecoCfg.dynamicColorEnabled) {
                    androidx.compose.runtime.LaunchedEffect(Unit) {
                        // All VirtualAppHostActivity content renders inside FaserfOverlayContainer(darkTheme = true).
                        enableEdgeToEdge(
                            statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                        )
                    }
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = de.faserf.designsystem.tokens.FaserfDarkColors.Bg,
                        contentColor = de.faserf.designsystem.tokens.FaserfDarkColors.Text,
                    ) {
                        FaserfOverlayHost(
                            activity = this,
                            ecoOverlay = activeOverlay,
                            ecosystem = ecosystem,
                            ecoCfg = ecoCfg,
                            tuning = tuning,
                            djHandler = djHandler,
                            openAndroid = { target ->
                                runCatching { startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                    .onFailure { FaserfLogger.w("VirtualAppHost", "Failed opening intent", it) }
                            },
                            onSelectTab = { tab ->
                                startActivity(Intent(this, MainActivity::class.java).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                                    putExtra("select_tab", tab.name)
                                })
                                finish()
                            },
                            onResetDefaultLayout = {
                                PhoneWorkspaceStore.clearDisk(this@VirtualAppHostActivity)
                                PhoneLauncherPrefsStore.get(this@VirtualAppHostActivity).resetToDefaults()
                                toastMsg("Home layout reset to default")
                            },
                            onTriggerBackup = {
                                djScope.launch {
                                    val res = EcosystemGlueHelpers.exportAndUploadPhoneBackup(this@VirtualAppHostActivity, ecosystem)
                                    toastMsg(res.fold({ "Backup uploaded ($it)" }, { "Backup failed: ${it.message}" }))
                                }
                            },
                            onTriggerRestore = {
                                djScope.launch {
                                    val res = EcosystemGlueHelpers.downloadAndRestorePhoneBackup(this@VirtualAppHostActivity, ecosystem)
                                    toastMsg(res.fold({ it }, { "Restore failed: ${it.message}" }))
                                }
                            },
                            onMessage = toastMsg,
                            updateController = app.runtime.updates,
                            wallpaperSettings = wallpaperSettings,
                            currentWallpaperUri = currentWallpaper?.uri,
                            onSaveWallpaperSettings = { before, next ->
                                lifecycleScope.launch {
                                    try {
                                        app.runtime.wallpapers.saveChanges(before, next)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        toastMsg(e.message?.take(160) ?: "Wallpaper settings could not be saved")
                                    }
                                }
                            },
                            onNextWallpaper = { app.runtime.wallpapers.next() },
                            onChooseWallpaperPhotos = {
                                runCatching { wallpaperPhotosLauncher.launch(arrayOf("image/*")) }
                                    .onFailure { toastMsg("No photo picker is installed") }
                            },
                            onChooseWallpaperFolder = {
                                runCatching { wallpaperFolderLauncher.launch(null) }
                                    .onFailure { toastMsg("No folder picker is installed") }
                            },
                            onDismissLocalOverlay = {
                                if (localOverlayStack.isNotEmpty()) {
                                    localOverlayStack = localOverlayStack.dropLast(1)
                                    true
                                } else false
                            },
                            onOpenLocalOverlay = { target ->
                                localOverlayStack = localOverlayStack + target
                            },
                        )
                        UniversalHandoffSheetHost(
                            coordinator = ecosystem.universalHandoff,
                            onResultMessage = toastMsg,
                        )
                        if (showSubAppInfo) {
                            val activeManifest = VirtualAppRegistry.findById(currentSurfaceId)
                                ?: synthesizeUtilityManifest(currentSurfaceId)
                            if (activeManifest != null) {
                                val enriched = AliasIconManager.manifestWithResources(activeManifest)
                                val aliasEnabled = AliasIconManager.isAliasEnabled(
                                    this@VirtualAppHostActivity,
                                    activeManifest.id,
                                    defaultValue = activeManifest.defaultAliasEnabled(isTv),
                                )
                                VirtualAppSubAppInfoSheet(
                                    manifest = enriched,
                                    isTv = isTv,
                                    aliasEnabled = aliasEnabled,
                                    onToggleAlias = { enabled ->
                                        AliasIconManager.setAliasEnabled(this@VirtualAppHostActivity, activeManifest.id, enabled)
                                        toastMsg(if (enabled) "${activeManifest.title} shown in app drawer" else "${activeManifest.title} hidden from app drawer")
                                    },
                                    ownIdentityEnabled = ownIdentityEnabled,
                                    onToggleOwnIdentity = { enabled ->
                                        VirtualAppIdentityPrefs.setOwnIdentityEnabled(this@VirtualAppHostActivity, activeManifest.id, enabled)
                                        ownIdentityEnabled = enabled
                                        applyTaskDescription(currentSurfaceId)
                                        toastMsg(if (enabled) "${activeManifest.title} uses own Recents identity" else "${activeManifest.title} grouped under Cevlon in Recents")
                                    },
                                    onPinShortcut = {
                                        val ok = AliasIconManager.shortcutBridge(this@VirtualAppHostActivity).requestPinShortcut(enriched)
                                        toastMsg(if (ok) "Pinned ${activeManifest.title}" else "Pinned shortcuts not supported")
                                    },
                                    onClearCache = {
                                        VirtualAppNotificationRegistry.clearBadge(activeManifest.id)
                                        toastMsg("Cleared state for ${activeManifest.title}")
                                    },
                                    onDismiss = { showSubAppInfo = false },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val eco = (application as FlickApplication).ecosystem
        eco.onVirtualAppForegroundChanged(true)
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { eco.resumeLanDiscovery() }
        }
    }

    override fun onStop() {
        (application as FlickApplication).ecosystem.onVirtualAppForegroundChanged(false)
        super.onStop()
    }

    override fun onDestroy() {
        systemBackObserver?.close()
        systemBackObserver = null
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val surfaceId = resolveSurfaceId(intent)
        val sectionId = intent.getStringExtra(EXTRA_SECTION)
        val extras = intent.extras?.let { Bundle(it) }
        if (maybeRedirectToFusedTvTab(surfaceId, sectionId, extras)) return
        applyActiveSurface(surfaceId, sectionId, extras)
    }

    private fun maybeRedirectToFusedTvTab(surfaceId: String, sectionId: String?, extras: Bundle?): Boolean {
        val eco = (application as FlickApplication).ecosystem
        if (DeviceModeHelper.isPhoneMode(this, eco.configStore.current.formFactorOverride)) return false
        val hasDirectItem = !extras?.getString("item_id").isNullOrBlank() ||
            !extras?.getString("video_id").isNullOrBlank() ||
            !extras?.getString("short_id").isNullOrBlank()
        if (hasDirectItem) return false
        val tab = resolveTvFusedSurfaceTab(surfaceId, sectionId) ?: return false
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                .putExtra("select_tab", tab.name),
        )
        finish()
        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        VirtualAppTaskLauncher.saveState(outState, currentSurfaceId, currentSectionId)
        currentExtras?.let { outState.putBundle(STATE_EXTRAS, Bundle(it)) }
    }

    private fun applyActiveSurface(surfaceId: String, sectionId: String?, extras: Bundle?) {
        val canonicalId = VirtualAppIdentityCatalog.resolve(surfaceId)?.canonicalId
            ?: VirtualAppRegistry.findById(surfaceId)?.id
            ?: surfaceId
        currentSurfaceId = surfaceId
        currentSectionId = sectionId
        currentExtras = extras
        localOverlayStack = emptyList()
        launchNonce += 1
        val eco = (application as FlickApplication).ecosystem
        val globalEnabled = eco.configStore.current.virtualAppStandaloneIdentitiesEnabled
        val defaultEnabled = resolvePluginIdentity(eco, surfaceId)?.enabled
            ?: VirtualAppRegistry.findById(surfaceId)?.resolvedIdentity()?.enabledByDefault
            ?: true
        ownIdentityEnabled = VirtualAppIdentityPrefs.isOwnIdentityEnabled(this, canonicalId, globalEnabled, defaultEnabled)
        LauncherAppFunctionsBridge.setLocusContext(this, "locus:vapp_$canonicalId")
        VirtualAppNotificationRegistry.clearBadge(canonicalId)
        if (!BuildConfig.TV_ONLY && !DeviceModeHelper.isTvHardware(this)) {
            Android18PlatformCompat.requestHighRefreshSpringBurst(window?.decorView, targetFps = 120f)
        }
        applyTaskDescription(surfaceId)
    }

    private fun resolveSurfaceId(intent: Intent?): String {
        val fromUri = intent?.data?.takeIf { it.scheme.equals(SCHEME, ignoreCase = true) }?.host
        if (!fromUri.isNullOrBlank()) return fromUri.trim().lowercase()
        val fromExtra = intent?.getStringExtra(EXTRA_SURFACE) ?: intent?.getStringExtra(AliasIconManager.EXTRA_START_SURFACE)
        if (!fromExtra.isNullOrBlank()) return fromExtra.trim().lowercase()
        val fromMeta = intent?.component?.let { cmp ->
            runCatching {
                packageManager.getActivityInfo(cmp, PackageManager.GET_META_DATA)
                    .metaData?.getString(AliasIconManager.EXTRA_START_SURFACE)
            }.getOrNull()
        }
        if (!fromMeta.isNullOrBlank()) return fromMeta.trim().lowercase()
        return defaultSurfaceId?.takeIf { it.isNotBlank() } ?: VirtualAppRegistry.CORE_SETTINGS
    }

    private fun resolvePluginIdentity(eco: FaserfEcosystemHost, rawId: String): PluginAppIdentity? {
        val key = rawId.trim().lowercase()
        return runCatching {
            val reg = eco.pluginStoreController.registry
            val store = eco.pluginStoreController.configStore
            reg.activePlugins(store, null).firstNotNullOfOrNull { plugin ->
                val facet = plugin.virtualAppFacet()
                if (facet != null && facet.appId.equals(key, ignoreCase = true)) facet.identity else null
            }
        }.getOrNull()
    }

    private fun synthesizeUtilityManifest(rawId: String): VirtualAppManifest? {
        val entry = VirtualAppIdentityCatalog.resolve(rawId) ?: return null
        return VirtualAppManifest(
            id = entry.canonicalId,
            virtualPackage = "de.faserf.virtual.${entry.canonicalId}",
            title = entry.label,
            subtitle = "Built-in Cevlon utility surface",
            category = VirtualAppCategory.PLUGIN,
            iconKey = entry.canonicalId,
            iconRes = entry.iconRes,
            bannerRes = entry.bannerRes,
            aliasClassName = entry.activityClass.name,
            accentColorArgb = entry.accentColorArgb,
            identity = VirtualAppIdentity(
                recentsLabel = entry.label,
                iconKey = entry.canonicalId,
                accentColorArgb = entry.accentColorArgb,
                taskAffinitySuffix = entry.canonicalId,
                notificationChannelId = "vapp_${entry.canonicalId}",
            ),
        )
    }

    private fun applyTaskDescription(rawId: String) {
        val eco = (application as FlickApplication).ecosystem
        val catalogEntry = VirtualAppIdentityCatalog.resolve(rawId)
        val manifest = VirtualAppRegistry.findById(rawId)
        val pluginIdentity = resolvePluginIdentity(eco, rawId)
        val canonicalId = catalogEntry?.canonicalId ?: manifest?.id ?: rawId.trim().lowercase()
        val globalEnabled = eco.configStore.current.virtualAppStandaloneIdentitiesEnabled
        val defaultEnabled = pluginIdentity?.enabled ?: manifest?.resolvedIdentity()?.enabledByDefault ?: true
        val useOwn = VirtualAppIdentityPrefs.isOwnIdentityEnabled(this, canonicalId, globalEnabled, defaultEnabled)
        ownIdentityEnabled = useOwn
        val label: String
        val iconRes: Int
        val accentColor: Int
        if (!useOwn) {
            label = getString(R.string.app_name)
            iconRes = R.mipmap.ic_launcher
            accentColor = 0xFF0F172A.toInt()
        } else {
            label = pluginIdentity?.recentsLabel?.takeIf { it.isNotBlank() }
                ?: catalogEntry?.label
                ?: manifest?.resolvedIdentity()?.recentsLabel
                ?: manifest?.title
                ?: getString(R.string.app_name)
            iconRes = catalogEntry?.iconRes ?: AliasIconManager.iconResFor(rawId)
            accentColor = pluginIdentity?.accentColorArgb
                ?: catalogEntry?.accentColorArgb
                ?: manifest?.resolvedIdentity()?.accentColorArgb
                ?: 0xFF0F172A.toInt()
        }
        runCatching {
            setTaskDescription(VirtualAppTaskLauncher.buildTaskDescription(this, label, iconRes, accentColor))
        }.onFailure { FaserfLogger.d("VirtualAppHost", "TaskDescription update skipped: ${it.message}") }
    }

    fun openSubAppInfo() {
        showSubAppInfo = true
    }

    companion object {
        const val SCHEME = VirtualAppTaskLauncher.SCHEME
        const val EXTRA_SURFACE = VirtualAppTaskLauncher.EXTRA_SURFACE
        const val EXTRA_SECTION = VirtualAppTaskLauncher.EXTRA_SECTION
        private const val STATE_EXTRAS = "vapp_state_extras"

        /**
         * Launches any Virtual App surface as its own deduplicated document task in Android Recents.
         */
        fun launch(
            context: Context,
            surfaceId: String,
            sectionId: String? = null,
            extras: Bundle? = null,
            preferFreeform: Boolean = false,
        ): Boolean {
            val canonicalId = VirtualAppIdentityCatalog.resolve(surfaceId)?.canonicalId
                ?: VirtualAppRegistry.findById(surfaceId)?.id
                ?: surfaceId.trim().lowercase()
            val globalEnabled = (context.applicationContext as? FlickApplication)
                ?.ecosystem?.configStore?.current?.virtualAppStandaloneIdentitiesEnabled ?: true
            val defaultEnabled = VirtualAppRegistry.findById(canonicalId)?.resolvedIdentity()?.enabledByDefault ?: true
            val useOwnIdentity = VirtualAppIdentityPrefs.isOwnIdentityEnabled(context, canonicalId, globalEnabled, defaultEnabled)
            return VirtualAppTaskLauncher.launch(
                context = context,
                hostActivityClass = VirtualAppHostActivity::class.java,
                surfaceId = surfaceId,
                sectionId = sectionId,
                extras = extras,
                preferFreeform = preferFreeform,
                identityHostResolver = VirtualAppIdentityCatalog::activityClassFor,
                useOwnIdentity = useOwnIdentity,
            )
        }
    }
}

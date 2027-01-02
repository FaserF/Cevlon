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
import app.flick.tv.home.HermesDjHandler
import app.flick.tv.phone.PhoneLauncherPrefsStore
import app.flick.tv.phone.PhoneWorkspaceStore
import app.flick.tv.ui.theme.FlickTheme
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.platform.Android18PlatformCompat
import de.faserf.feature.pixelai.LauncherAppFunctionsBridge
import de.faserf.notify.android.VirtualAppNotificationRegistry
import de.faserf.virtualapps.VirtualAppRegistry
import de.faserf.virtualapps.VirtualAppSubAppInfoSheet
import de.faserf.virtualapps.VirtualAppTaskLauncher
import kotlinx.coroutines.launch

/**
 * Standalone multi-document Activity elevating every Virtual App to a first-class Android
 * Sub-App with a deduplicated Recents card, branded icon/title/accent color, `LocusId`,
 * process-death state restore, live `onNewIntent()` switching, and Sub-App Info sheet.
 */
class VirtualAppHostActivity : FragmentActivity() {
    private var currentSurfaceId by mutableStateOf(VirtualAppRegistry.CORE_SETTINGS)
    private var currentSectionId by mutableStateOf<String?>(null)
    private var currentExtras by mutableStateOf<Bundle?>(null)
    private var launchNonce by mutableStateOf(0)
    private var showSubAppInfo by mutableStateOf(false)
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
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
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
                        if (showSubAppInfo) {
                            val manifest = VirtualAppRegistry.findById(currentSurfaceId)
                            if (manifest != null) {
                                val enriched = AliasIconManager.manifestWithResources(manifest)
                                val aliasEnabled = AliasIconManager.isAliasEnabled(
                                    this@VirtualAppHostActivity,
                                    manifest.id,
                                    defaultValue = manifest.defaultAliasEnabled(isTv),
                                )
                                VirtualAppSubAppInfoSheet(
                                    manifest = enriched,
                                    isTv = isTv,
                                    aliasEnabled = aliasEnabled,
                                    onToggleAlias = { enabled ->
                                        AliasIconManager.setAliasEnabled(this@VirtualAppHostActivity, manifest.id, enabled)
                                        toastMsg(if (enabled) "${manifest.title} shown in app drawer" else "${manifest.title} hidden from app drawer")
                                    },
                                    onPinShortcut = {
                                        val ok = AliasIconManager.shortcutBridge(this@VirtualAppHostActivity).requestPinShortcut(enriched)
                                        toastMsg(if (ok) "Pinned ${manifest.title}" else "Pinned shortcuts not supported")
                                    },
                                    onClearCache = {
                                        VirtualAppNotificationRegistry.clearBadge(manifest.id)
                                        toastMsg("Cleared state for ${manifest.title}")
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
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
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
        val canonicalId = VirtualAppRegistry.findById(surfaceId)?.id ?: surfaceId
        currentSurfaceId = surfaceId
        currentSectionId = sectionId
        currentExtras = extras
        localOverlayStack = emptyList()
        launchNonce += 1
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
        return VirtualAppRegistry.CORE_SETTINGS
    }

    private fun applyTaskDescription(rawId: String) {
        val manifest = VirtualAppRegistry.findById(rawId)
        val label = when (rawId.lowercase()) {
            "pc-remote", "pc_remote", "pcremote", "windows-remote", "windows_remote" -> "PC Remote"
            "notification_blocker", "notif_blocker" -> "Notification Blocker"
            "private_dns", "privatedns", "dns" -> "Private DNS"
            "issue_reporter", "diagnostics" -> "Issue Reporter"
            "nexscore" -> "NexScore"
            "switchcraft" -> "SwitchCraft"
            "transit", "dbf", "dbf_transit", "dbf-transit", "bahnvorhersage" -> "Transit"
            else -> manifest?.title ?: getString(R.string.app_name)
        }
        val iconRes = AliasIconManager.iconResFor(rawId)
        val accentColor = manifest?.accentColorArgb ?: 0xFF0F172A.toInt()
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
        ): Boolean = VirtualAppTaskLauncher.launch(
            context = context,
            hostActivityClass = VirtualAppHostActivity::class.java,
            surfaceId = surfaceId,
            sectionId = sectionId,
            extras = extras,
            preferFreeform = preferFreeform,
        )
    }
}

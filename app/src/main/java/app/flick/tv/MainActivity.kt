// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.fragment.app.FragmentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import app.flick.tv.homeassistant.HaCamera
import app.flick.tv.profiles.Profile
import app.flick.tv.themes.ThemeCodec
import app.flick.tv.themes.ThemeDefinition
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfLocaleManager
import de.faserf.common.UnifiedWallpaperStore
import de.faserf.common.withAppLocale
import de.faserf.ecosystem.platform.Android18PlatformCompat
import de.faserf.feature.pixelai.LauncherAppFunctionsBridge
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    private lateinit var model: LauncherViewModel
    private val pendingSelectTab = MutableStateFlow<String?>(null)
    private var photoProfileId: String? = null
    private var choosingProfileWallpaper = false
    private val homeShortcutVersion = MutableStateFlow(0)
    private val searchShortcutVersion = MutableStateFlow(0)
    private var lastAliasSyncKey: String? = null
    private var lastWindowPhoneMode: Boolean? = null
    private val runtime get() = (application as FlickApplication).runtime
    private val ecosystem get() = (application as FlickApplication).ecosystem
    private var exportingTheme: ThemeDefinition? = null

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val continuePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        model.setContinueAccess(granted)
        if (granted) {
            val before = model.state.value.settings
            model.updateSettings(before, before.copy(showContinue = true))
        } else {
            model.message(tr(R.string.msg_allow_tv_listings))
        }
    }
    private val photoPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        handleProfilePhotoUri(uri)
    }
    private val photoDocumentFallback = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        handleProfilePhotoUri(uri)
    }
    private fun handleProfilePhotoUri(uri: Uri?) {
        val profile = model.state.value.settings.profiles.firstOrNull { it.id == photoProfileId }
        val wallpaper = choosingProfileWallpaper
        photoProfileId = null
        choosingProfileWallpaper = false
        if (uri != null && profile != null && model.canManage()) {
            val savedRef = resolvePersistentImageUri(uri)
            if (savedRef == null) {
                model.message(tr(R.string.msg_photo_provider_fail))
                return
            }
            runCatching {
                if (wallpaper) model.saveProfileWallpaper(profile, savedRef)
                else model.saveProfilePhoto(profile, savedRef)
            }.onFailure { model.message(tr(R.string.msg_photo_provider_fail)) }
        }
    }
    private fun resolvePersistentImageUri(uri: Uri): String? {
        val persisted = runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            true
        }.getOrDefault(false)
        if (persisted) return uri.toString()
        return runCatching {
            val dir = java.io.File(filesDir, "picked_media").apply { mkdirs() }
            val ext = contentResolver.getType(uri)?.substringAfter('/')?.take(8)?.ifBlank { "jpg" } ?: "jpg"
            val dest = java.io.File(dir, "img_${System.currentTimeMillis()}_${uri.hashCode().toUInt()}.$ext")
            contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            } ?: return@runCatching null
            Uri.fromFile(dest).toString()
        }.onFailure {
            FaserfLogger.w("MainActivity", "Failed copying non-persistable picker URI", it)
        }.getOrNull()
    }
    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && model.canManage()) {
            model.selectWallpaperFolder(uri.toString())
            model.message("Wallpaper folder saved")
        }
    }
    private val wallpaperPicker = activityResultRegistry.register("wallpaper.photos", this, ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        handleWallpaperUris(uris)
    }
    private val wallpaperDocumentFallback = activityResultRegistry.register("wallpaper.photos.fallback", this, ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        handleWallpaperUris(uris)
    }
    private fun handleWallpaperUris(uris: List<Uri>) {
        if (uris.isNotEmpty() && model.canManage()) {
            val uriStrings = uris.mapNotNull(::resolvePersistentImageUri)
            if (uriStrings.isEmpty()) {
                model.message(tr(R.string.msg_photo_provider_fail))
                return
            }
            model.addWallpaperPhotos(uriStrings)
            val isPhone = runCatching { DeviceModeHelper.isPhoneMode(this, ecosystem.configStore.current.formFactorOverride) }.getOrDefault(false)
            if (isPhone) {
                val chosen = uriStrings.last()
                lifecycleScope.launch {
                    val res = app.flick.tv.style.WallpaperSystemApplier.applySystemWallpaper(
                        this@MainActivity,
                        chosen,
                        de.faserf.wallpaperstyle.SystemWallpaperTarget.HOME_SCREEN,
                    )
                    model.message(res.fold({ "Wallpaper saved & applied" }, { "Saved in launcher (system apply failed: ${it.message})" }))
                }
            } else {
                model.message("Wallpaper saved")
            }
        }
    }
    private val themePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && model.canManage()) model.importTheme(uri)
    }
    private val themeWriter = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val theme = exportingTheme
        exportingTheme = null
        if (uri != null && theme != null && model.canManage()) model.exportTheme(theme, uri)
    }
    private val backupPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && model.canManage()) model.readBackup(uri)
    }
    private val backupWriter = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        model.saveBackup(uri)
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase.withAppLocale(FaserfLocaleManager.readPersistedMode(newBase)))
    }

    private fun tr(@StringRes id: Int, vararg args: Any): String {
        val ctx = withAppLocale(runCatching { ecosystem.configStore.current.appLanguage }.getOrDefault(FaserfLocaleManager.MODE_SYSTEM))
        return if (args.isEmpty()) ctx.getString(id) else ctx.getString(id, *args)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (runCatching { DeviceModeHelper.isPhoneMode(this, de.faserf.common.EcosystemConfigStore.readFastBootstrap(this).deviceRole) }.getOrDefault(false)) {
            setTheme(R.style.Theme_Flick_Phone)
        }
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState); excludeLauncherTaskFromRecents(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val isTvHdr = BuildConfig.TV_ONLY || DeviceModeHelper.isTvHardware(this)
        if (!isTvHdr) Android18PlatformCompat.enableUltraHdrIfSupported(window)
        else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) runCatching { window.colorMode = android.content.pm.ActivityInfo.COLOR_MODE_DEFAULT }
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            UnifiedWallpaperStore.init(applicationContext)
            de.faserf.common.SeerrWallpaperEngine.attachCacheContext(applicationContext)
            de.faserf.common.SeerrWallpaperEngine.hydrateFromDisk(applicationContext)
            app.flick.tv.home.WidgetDataRepository.hydrateFromCache(applicationContext)
        }
        model = ViewModelProvider(this)[LauncherViewModel::class.java]
        exportingTheme = savedInstanceState?.getString("exportingTheme")?.let { runCatching { ThemeCodec.read(it) }.getOrNull() }
        photoProfileId = savedInstanceState?.getString("photoProfileId")
        choosingProfileWallpaper = savedInstanceState?.getBoolean("choosingProfileWallpaper") ?: false

        val launchers = MainActivityLaunchers(
            openAndroid = ::openAndroid,
            openHomeCamera = ::openHomeCamera,
            chooseProfilePhoto = ::chooseProfilePhoto,
            chooseProfileWallpaper = ::chooseProfileWallpaper,
            launchFolderPicker = { folderPicker.launch(null) },
            launchWallpaperPicker = {
                runCatching {
                    wallpaperPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }.onFailure {
                    runCatching { wallpaperDocumentFallback.launch(arrayOf("image/*")) }
                        .onFailure { model.message("No photo picker is installed") }
                }
            },
            launchNotificationPermission = { notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS) },
            launchThemePicker = { themePicker.launch(arrayOf("application/json", "text/plain")) },
            launchThemeWriter = { theme -> exportingTheme = theme; themeWriter.launch("Flick.theme.json") },
            launchBackupWriter = { backupWriter.launch("Flick-backup.zip") },
            launchBackupPicker = { backupPicker.launch(arrayOf("*/*")) },
            launchContinuePermission = { continuePermission.launch(READ_TV_LISTINGS_PERMISSION) },
        )

        setContent {
            MainActivityRootContent(
                activity = this, model = model, runtime = runtime, ecosystem = ecosystem,
                homeShortcutVersion = homeShortcutVersion, searchShortcutVersion = searchShortcutVersion,
                pendingSelectTab = pendingSelectTab, launchers = launchers,
                openAndroid = ::openAndroid, openHomeCamera = ::openHomeCamera, configureWindowMode = ::configureWindowMode,
            )
        }
        if (intent?.hasExtra("select_tab") == true) { intent.getStringExtra("select_tab")?.takeIf { it.isNotBlank() }?.let { pendingSelectTab.value = it }; intent.removeExtra("select_tab") }
        ecosystem.handleIncomingIntent(intent)
    }

    private fun configureWindowMode(isPhoneMode: Boolean) {
        val isTvHardware = BuildConfig.TV_ONLY || DeviceModeHelper.isTvHardware(this)
        Android18PlatformCompat.applyAdaptiveOrientation(this, isTvHardware = isTvHardware)
        if (isPhoneMode && !isTvHardware) Android18PlatformCompat.enableUltraHdrIfSupported(window)
        else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) runCatching { window.colorMode = android.content.pm.ActivityInfo.COLOR_MODE_DEFAULT }
        LauncherAppFunctionsBridge.setLocusContext(this, if (isPhoneMode) "locus:phone_home" else "locus:tv_home")
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (isPhoneMode) {
            if (lastWindowPhoneMode != true) {
                window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
                controller.show(WindowInsetsCompat.Type.systemBars())
                controller.isAppearanceLightStatusBars = false
                controller.isAppearanceLightNavigationBars = false
                ViewCompat.setSystemGestureExclusionRects(window.decorView, emptyList())
            }
            if (Build.VERSION.SDK_INT >= 35) runCatching { window.setFrameRateBoostOnTouchEnabled(true) }
        } else if (lastWindowPhoneMode != false) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setBackgroundDrawable(ColorDrawable(0xFF10141A.toInt()))
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        lastWindowPhoneMode = isPhoneMode
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Always clear overrides so SystemUI owns native Home <-> App <-> Recents Shell Transitions.
            runCatching {
                clearOverrideActivityTransition(OVERRIDE_TRANSITION_OPEN)
                clearOverrideActivityTransition(OVERRIDE_TRANSITION_CLOSE)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                // Phones use 0 (default LTPO 1-120Hz adaptive); TVs only switch mode if currently > 60.5Hz to prevent HDMI blanking.
                if (isPhoneMode) {
                    if (window.attributes.preferredDisplayModeId != 0) {
                        window.attributes = window.attributes.apply { preferredDisplayModeId = 0 }
                    }
                } else {
                    val curRate = display?.refreshRate ?: 60f
                    if (curRate > 60.5f) {
                        val targetId = display?.supportedModes.orEmpty().filter { it.refreshRate <= 60.5f }.maxByOrNull { it.refreshRate }?.modeId ?: 0
                        if (targetId != 0 && window.attributes.preferredDisplayModeId != targetId) {
                            window.attributes = window.attributes.apply { preferredDisplayModeId = targetId }
                        }
                    }
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_SEARCH && (event?.repeatCount ?: 0) == 0) {
            val isPhone = runCatching { DeviceModeHelper.isPhoneMode(this, ecosystem.configStore.current.formFactorOverride) }.getOrDefault(false)
            if (isPhone) {
                ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "search"))
            } else {
                searchShortcutVersion.value += 1
            }
            return true
        }
        if (app.flick.tv.media.InternalMediaCommandRegistrar.handleMediaKeyEvent(keyCode, event?.repeatCount ?: 0)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); excludeLauncherTaskFromRecents(this)
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)) {
            setIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
            app.flick.tv.platform.TvIdlePowerController.markActive()
            app.flick.tv.platform.TvLowRamInteractionGuard.markUserInteraction()
            app.flick.tv.ambilight.ScreenCaptureService.pauseForInteraction(1_500L)
            app.flick.tv.ambilight.AmbilightIpcBridge.sendPauseInteraction(this, 1_500L)
            val isPhone = runCatching { DeviceModeHelper.isPhoneMode(this, ecosystem.configStore.current.formFactorOverride) }.getOrDefault(false)
            if (isPhone) Android18PlatformCompat.requestHighRefreshSpringBurst(window?.decorView, targetFps = 120f)
            val protectedAutoGrant = de.faserf.hamqtt.AutoGrantSessionGuard.isProtected()
            if (ecosystem.overlay.value != EcosystemOverlay.None) {
                val keepForAutoGrant = protectedAutoGrant && ecosystem.overlay.value.let { it is EcosystemOverlay.AppUpdated || it is EcosystemOverlay.SetupWizard }
                if (!keepForAutoGrant) ecosystem.closeOverlay()
            }
            TvRemoteSessionCoordinator.closeFloatingRemote(); ecosystem.universalHandoff.dismissPicker(); runtime.notifications.closeLauncherCamera()
            if (isPhone) { homeShortcutVersion.value += 1 }
            else if (shouldResetTvHomeOnNewIntent(isActivityStarted, isPhone = false) && !protectedAutoGrant) { homeShortcutVersion.value += 1; model.requestHome() }
            return
        }
        setIntent(intent)
        if (intent.hasExtra(de.faserf.notify.android.RichNotificationRequest.EXTRA_NOTIFICATION_ID)) {
            val nId = intent.getIntExtra(de.faserf.notify.android.RichNotificationRequest.EXTRA_NOTIFICATION_ID, 0)
            val nTag = intent.getStringExtra(de.faserf.notify.android.RichNotificationRequest.EXTRA_NOTIFICATION_TAG)
            de.faserf.notify.android.RichNotificationDispatcher.cancel(this, nId, nTag)
        }
        if (intent?.hasExtra("select_tab") == true) { intent.getStringExtra("select_tab")?.takeIf { it.isNotBlank() }?.let { pendingSelectTab.value = it }; intent.removeExtra("select_tab") }
        ecosystem.handleIncomingIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        exportingTheme?.let { outState.putString("exportingTheme", ThemeCodec.write(it)) }
        photoProfileId?.let { outState.putString("photoProfileId", it) }
        outState.putBoolean("choosingProfileWallpaper", choosingProfileWallpaper)
        super.onSaveInstanceState(outState)
    }

    private var aliasSyncJob: kotlinx.coroutines.Job? = null
    private fun scheduleAliasSync() {
        val cfg = runCatching { ecosystem.configStore.current }.getOrNull() ?: return
        val isTv = BuildConfig.TV_ONLY || !DeviceModeHelper.isPhoneMode(this, cfg.formFactorOverride)
        val key = if (isTv) "tv|${cfg.agyPluginEnabled}|${cfg.mediaHubNativeEnabled}|${cfg.tvHomeTabEnabled}|${cfg.tvHermesTabEnabled}"
        else "phone|${cfg.agyPluginEnabled}|${cfg.mediaHubNativeEnabled}"
        if (lastAliasSyncKey == key) return
        aliasSyncJob?.cancel()
        aliasSyncJob = lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            delay(250L)
            runCatching {
                AliasIconManager.sync(this@MainActivity, cfg)
                lastAliasSyncKey = key
            }
        }
    }

    private var isActivityStarted = false
    private var profileReceiverRegistered = false
    private val profileAvailabilityReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            app.flick.tv.phone.PhoneProfileSupport.notifyProfilesChanged()
            runCatching { runtime.catalogue.invalidateProfiles() }
                .onFailure { FaserfLogger.d("MainActivity", "Catalogue profile refresh skipped: ${it.message}") }
        }
    }
    private var lastUpdatesRefreshAtMs = 0L
    private var lastStoppedAtMs = 0L
    private var bgTeardownJob: kotlinx.coroutines.Job? = null
    private var resumeRefreshJob: kotlinx.coroutines.Job? = null
    override fun onStart() {
        super.onStart()
        isActivityStarted = true
        bgTeardownJob?.cancel(); bgTeardownJob = null
        val wasWarmReturn = TvWarmReturnPolicy.isWarmReturn(lastStoppedAtMs, android.os.SystemClock.elapsedRealtime())
        if (!profileReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE)
                addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                    addAction(Intent.ACTION_PROFILE_AVAILABLE)
                    addAction(Intent.ACTION_PROFILE_UNAVAILABLE)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) registerReceiver(profileAvailabilityReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else @Suppress("DEPRECATION") registerReceiver(profileAvailabilityReceiver, filter)
            profileReceiverRegistered = true
        }
        if (::model.isInitialized) {
            app.flick.tv.platform.TvLowRamInteractionGuard.markUserInteraction()
            app.flick.tv.ambilight.ScreenCaptureService.pauseForInteraction(1_500L)
            app.flick.tv.ambilight.AmbilightIpcBridge.sendPauseInteraction(this, 1_500L)
            model.setContinueAccess(checkSelfPermission(READ_TV_LISTINGS_PERMISSION) == PackageManager.PERMISSION_GRANTED)
            model.setActive(true)
            ecosystem.setLauncherActivityForeground(true)
            app.flick.tv.platform.TvIdlePowerController.markActive()
            resumeRefreshJob?.cancel()
            resumeRefreshJob = lifecycleScope.launch {
                val isPhone = runCatching { DeviceModeHelper.isPhoneMode(this@MainActivity, ecosystem.configStore.current.formFactorOverride) }.getOrDefault(false)
                // Stage 1: Keep Frame 1 and the Home/Recents shell transition free of binder/IPC stalls.
                delay(if (isPhone) 320L else if (wasWarmReturn) 800L else 450L)
                kotlinx.coroutines.withContext(app.flick.tv.platform.TvBackgroundDispatcher.dispatcher) {
                    if (!wasWarmReturn) {
                        runCatching { ecosystem.configStore.awaitSecureLoaded() }
                        runCatching { ecosystem.prewarmer.scheduleDiskHydration() }
                        runCatching { runtime.resume() }
                        runCatching { runtime.homeAssistant.resume() }
                        runCatching { runtime.bridge.resume() }
                        runCatching { ecosystem.onForegroundChanged(true) }
                        runCatching { ecosystem.refreshContinueWatchingOnReturn() }
                    }
                    delay(if (isPhone) 1_200L else 2_000L)
                    app.flick.tv.platform.TvLowRamInteractionGuard.awaitIdleWindow(this@MainActivity, 1_500L)
                    app.flick.tv.platform.TvIdlePowerController.awaitActive()
                    if (!wasWarmReturn) {
                        runCatching { ecosystem.startBridge() }
                        runCatching { ecosystem.ensureBridgeRunning() }
                        runCatching { ecosystem.resumeLanDiscovery() }
                    }
                    val nowMs = System.currentTimeMillis()
                    if (lastUpdatesRefreshAtMs <= 0L || (nowMs - lastUpdatesRefreshAtMs) !in 0L until UPDATES_REFRESH_COOLDOWN_MS) {
                        lastUpdatesRefreshAtMs = nowMs
                        runCatching { runtime.updates.refresh() }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume(); excludeLauncherTaskFromRecents(this)
        val isPhone = runCatching { DeviceModeHelper.isPhoneMode(this, ecosystem.configStore.current.formFactorOverride) }.getOrDefault(false)
        if (isPhone) Android18PlatformCompat.requestHighRefreshSpringBurst(window?.decorView, targetFps = 120f)
        if (de.faserf.hamqtt.LauncherNotificationListenerService.instance != null) {
            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { de.faserf.hamqtt.LauncherNotificationListenerService.refreshMediaSession(this@MainActivity) }
            }
        }
        scheduleAliasSync()
    }
    override fun onPause() { if (::model.isInitialized) runtime.notifications.closeLauncherCamera(); if (ecosystem.isShortsInitialized.value) ecosystem.shortsHubController.pauseActivePlayback(); super.onPause() }
    override fun onStop() {
        isActivityStarted = false
        lastStoppedAtMs = android.os.SystemClock.elapsedRealtime()
        if (profileReceiverRegistered) {
            runCatching { unregisterReceiver(profileAvailabilityReceiver) }
                .onFailure { FaserfLogger.d("MainActivity", "Profile receiver unregister skipped: ${it.message}") }
            profileReceiverRegistered = false
        }
        resumeRefreshJob?.cancel()
        app.flick.tv.platform.TvIdlePowerController.setIdle(false)
        ecosystem.setLauncherActivityForeground(false)
        de.faserf.common.DirectPaletteBus.clear("launcher")
        val isTv = BuildConfig.TV_ONLY || runCatching { DeviceModeHelper.isTvHardware(this) }.getOrDefault(false)
        val isInteractive = (getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager)?.isInteractive != false
        val delayMs = TvWarmReturnPolicy.teardownDelayMs(isTv, isInteractive)
        bgTeardownJob?.cancel()
        val performTeardown: () -> Unit = {
            if (::model.isInitialized) { model.setActive(false); runtime.pause(); runtime.homeAssistant.pause(); runtime.bridge.pause() }
            ecosystem.onForegroundChanged(false)
            if (!isTv) ecosystem.pauseLanDiscovery()
        }
        if (delayMs > 0L) {
            bgTeardownJob = lifecycleScope.launch { delay(delayMs); if (!isActivityStarted) performTeardown() }
        } else {
            performTeardown()
        }
        scheduleAliasSync()
        super.onStop()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        runCatching { app.flick.tv.phone.PhoneIconCache.trim(level) }
    }

    override fun finish() {
        if (isDefaultHomeLauncher()) {
            ecosystem.closeOverlay()
            return
        }
        super.finish()
    }

    private fun isDefaultHomeLauncher(): Boolean =
        packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName == packageName

    private fun openAndroid(intent: Intent) {
        runCatching { startActivity(intent) }.onFailure { model.message("This Android screen is unavailable") }
    }

    private fun openHomeCamera(entityId: String) {
        if (!model.canManage() || runtime.switchingProfile || !runtime.isScreenOn() || !HaCamera.isEntity(entityId)) return
        val camera = runtime.homeAssistant.configuration.value.controls.firstOrNull { it.entityId == entityId } ?: return
        if (!runtime.notifications.showCamera(camera.name, camera.entityId, activity = this)) model.message("The camera viewer could not open.")
    }

    private fun launchProfilePhotoPicker() {
        runCatching { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            .onFailure { runCatching { photoDocumentFallback.launch(arrayOf("image/*")) }.onFailure { model.message("No photo picker is installed") } }
    }

    private fun chooseProfilePhoto(profile: Profile) {
        if (!model.canManage()) return
        photoProfileId = profile.id; choosingProfileWallpaper = false; launchProfilePhotoPicker()
    }
    private fun chooseProfileWallpaper(profile: Profile) {
        if (!model.canManage()) return
        photoProfileId = profile.id; choosingProfileWallpaper = true; launchProfilePhotoPicker()
    }
}
internal const val UPDATES_REFRESH_COOLDOWN_MS = 30 * 60 * 1000L
internal fun shouldResetTvHomeOnNewIntent(isActivityStarted: Boolean, isPhone: Boolean): Boolean = !isPhone && isActivityStarted

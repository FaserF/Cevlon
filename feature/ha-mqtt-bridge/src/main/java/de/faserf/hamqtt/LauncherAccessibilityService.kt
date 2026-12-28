package de.faserf.hamqtt

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Path
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import de.faserf.common.DeviceModeHelper

/** Pure policy governing opt-in stock launcher auto-override. */
object DefaultHomeOverridePolicy {
    const val DEBOUNCE_MS = 750L
    const val POLICY_VERSION = 2

    val STOCK_LAUNCHER_PACKAGES = setOf(
        "com.google.android.apps.nexuslauncher",
        "com.google.android.tvlauncher",
        "com.google.android.apps.tv.launcherx",
        "com.google.android.leanbacklauncher",
        "com.android.launcher3",
        "com.sec.android.app.launcher",
        "com.oneplus.launcher",
        "com.miui.home",
        "com.amazon.tv.launcher",
    )

    /** Strict allowlist of real Home Activity class names (never match generic containers/Recents/IME). */
    val HOME_ACTIVITY_CLASSES = setOf(
        "com.google.android.apps.nexuslauncher.NexusLauncherActivity",
        "com.google.android.apps.tv.launcherx.home.HomeActivity",
        "com.google.android.apps.tv.launcherx.home.HomeActivityWrapper",
        "com.google.android.tvlauncher.MainActivity",
        "com.google.android.leanbacklauncher.MainActivity",
        "com.android.launcher3.Launcher",
        "com.amazon.tv.launcher.ui.HomeActivity_vNext",
        "com.amazon.tv.launcher.ui.HomeActivity",
    )

    fun defaultEnabledForFormFactor(isTv: Boolean): Boolean = isTv

    fun shouldResetImplicitDefaultOnPhone(isTv: Boolean, storedPolicyVersion: Int): Boolean =
        !isTv && storedPolicyVersion < POLICY_VERSION

    fun shouldRedirectToHome(
        foregroundPkg: String,
        selfPkg: String,
        overrideEnabled: Boolean,
        nowMs: Long,
        bypassUntilMs: Long,
        lastRedirectMs: Long,
        foregroundClass: String = "",
        isDefaultHome: Boolean = false,
        knownHomeClasses: Set<String> = emptySet(),
    ): Boolean {
        if (!overrideEnabled || isDefaultHome) return false
        if (foregroundPkg.isBlank() || foregroundPkg == selfPkg) return false
        if (foregroundPkg !in STOCK_LAUNCHER_PACKAGES) return false
        val cls = foregroundClass.trim()
        if (cls.isEmpty()) return false
        if (cls !in HOME_ACTIVITY_CLASSES && cls !in knownHomeClasses) return false
        if (nowMs < bypassUntilMs) return false
        if (nowMs - lastRedirectMs < DEBOUNCE_MS) return false
        return true
    }
}

/**
 * Opt-in AccessibilityService supporting global navigation, remote text input,
 * foreground package tracking, and UI button clicking for Play Store / OTA updates.
 */
class LauncherAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                event.packageName?.toString()?.let { pkg ->
                    foregroundPackage = pkg
                    onForegroundChanged?.invoke(pkg)
                    val cls = event.className?.toString().orEmpty()
                    GoogleClockAlarmMonitor.onForegroundWindow(pkg, cls)
                    AutomationRuntimeBridge.dispatchForegroundApp(pkg)
                    if (pkg != packageName && pkg != "android" && pkg != "com.android.systemui") {
                        AutomationRuntimeBridge.notifyUserInteraction("app:$pkg")
                    }
                    if (!maybeInterceptOemButton(pkg)) {
                        maybeOverrideStockLauncher(pkg, cls)
                    }
                }
                checkInputFocusState()
            }
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            -> {
                val now = SystemClock.uptimeMillis()
                if (event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED || now - lastFocusCheckUptimeMs >= 150L) {
                    checkInputFocusState()
                }
                maybeInspectBrowserUrl(event)
            }
        }
    }

    private var lastDispatchedUrl: String = ""

    private fun maybeInspectBrowserUrl(event: AccessibilityEvent) {
        if (HomePresenceMonitor.lastAtHome) return
        val pkg = event.packageName?.toString() ?: return
        val id = BROWSER_URL_IDS[pkg] ?: return
        val root = rootInActiveWindow ?: return
        val text = root.findAccessibilityNodeInfosByViewId(id)?.firstOrNull()?.text?.toString().orEmpty().trim()
        if (text.isNotBlank() && text != lastDispatchedUrl) {
            lastDispatchedUrl = text
            AutomationRuntimeBridge.dispatchUrlDomain(text)
        }
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            AutomationRuntimeBridge.notifyUserInteraction("key:${event.keyCode}")
        }
        val cfg = ButtonMapperStore.load(this)
        if (!cfg.enabled && !buttonMapperEngine.isRecording) return false
        val isDown = event.action == KeyEvent.ACTION_DOWN
        val ctx = buildEvalContext()
        val matched = buttonMapperEngine.onKeyEvent(
            config = cfg,
            keyCode = event.keyCode,
            scanCode = event.scanCode,
            isDown = isDown,
            repeatCount = event.repeatCount,
            nowMs = System.currentTimeMillis(),
            ctx = ctx,
            deviceName = event.device?.name.orEmpty(),
        ) ?: return buttonMapperEngine.isRecording && isDown
        executeButtonAction(matched.action)
        return true
    }

    private fun buildEvalContext(): ButtonEvalContext {
        val uiMode = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        val isTv = uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val screenOn = pm?.isInteractive ?: true
        return ButtonEvalContext(
            foregroundPackage = foregroundPackage,
            isTv = isTv,
            screenOn = screenOn,
        )
    }

    private fun maybeInterceptOemButton(pkg: String): Boolean {
        val cfg = ButtonMapperStore.load(this)
        if (!cfg.enabled) return false
        val matched = buttonMapperEngine.onWindowPackageChanged(
            config = cfg,
            pkg = pkg,
            nowMs = System.currentTimeMillis(),
            ctx = buildEvalContext(),
        ) ?: return false
        executeButtonAction(matched.action)
        return true
    }

    private fun executeButtonAction(action: ButtonAction) {
        when (action.kind) {
            ButtonActionKind.LAUNCH_CHAIN -> {
                val target = ButtonMapperEngine.resolveLaunchTarget(action.launchTargets) { pkg ->
                    packageManager.getLaunchIntentForPackage(pkg) != null ||
                        packageManager.getLeanbackLaunchIntentForPackage(pkg) != null
                } ?: return
                if (target.startsWith("virtual:")) {
                    val overlayKey = target.removePrefix("virtual:")
                    val deepLink = Intent(
                        Intent.ACTION_VIEW,
                        android.net.Uri.parse("faserf-app://$overlayKey"),
                    ).apply {
                        setPackage(packageName)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    }
                    runCatching { startActivity(deepLink) }
                } else if (target.startsWith("package:")) {
                    val pkg = target.removePrefix("package:")
                    buttonMapperEngine.allowPackageTemporarily(pkg, System.currentTimeMillis(), 15_000L)
                    val launch = packageManager.getLeanbackLaunchIntentForPackage(pkg)
                        ?: packageManager.getLaunchIntentForPackage(pkg)
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching { startActivity(launch) }
                    }
                }
            }
            ButtonActionKind.SYSTEM_ACTION -> performGlobalKey(action.systemAction)
            ButtonActionKind.CUSTOM_INTENT -> {
                if (action.intentUri.isNotBlank()) {
                    runCatching {
                        val intent = Intent.parseUri(action.intentUri, Intent.URI_INTENT_SCHEME).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        startActivity(intent)
                    }
                }
            }
            ButtonActionKind.HA_SERVICE,
            ButtonActionKind.REMAP_KEY,
            -> onButtonActionRequested?.invoke(action)
        }
    }

    private fun checkInputFocusState() {
        lastFocusCheckUptimeMs = SystemClock.uptimeMillis()
        val focused = if (isProtectedForeground()) {
            null
        } else {
            runCatching { rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        }
        val isEditable = focused != null && focused.isEditable && !focused.isPassword
        val hint = if (isEditable) {
            (focused?.hintText?.toString() ?: focused?.contentDescription?.toString() ?: "").trim().take(40)
        } else {
            ""
        }
        if (isEditable != lastInputFocused || hint != lastInputHint) {
            lastInputFocused = isEditable
            isInputFocused = isEditable
            lastInputHint = hint
            onInputFocusChanged?.invoke(isEditable, hint)
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun isProtectedForeground(): Boolean {
        val pkg = foregroundPackage.lowercase()
        return SENSITIVE_TOKENS.any { pkg.contains(it) }
    }

    fun performGlobalKey(action: String): Boolean {
        if (isProtectedForeground()) return false
        return when (action.lowercase()) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            "quick_settings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            "lock_screen" -> if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            } else {
                false
            }
            "power_dialog" -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
            else -> false
        }
    }

    fun injectText(text: String): Boolean {
        if (isProtectedForeground()) return false
        val root = rootInActiveWindow ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun clickNodeByText(candidates: List<String>): Boolean {
        if (isProtectedForeground()) return false
        val root = rootInActiveWindow ?: return false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val label = (node.text?.toString() ?: node.contentDescription?.toString() ?: "").trim()
            if (label.isNotEmpty() && candidates.any { label.equals(it, ignoreCase = true) || label.contains(it, ignoreCase = true) }) {
                var target: AccessibilityNodeInfo? = node
                while (target != null && !target.isClickable) target = target.parent
                if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return false
    }

    fun performTap(xPct: Float, yPct: Float): Boolean {
        if (isProtectedForeground()) return false
        val dm = resources.displayMetrics
        val path = Path().apply {
            moveTo(xPct.coerceIn(0f, 1f) * dm.widthPixels, yPct.coerceIn(0f, 1f) * dm.heightPixels)
        }
        return dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 45L)).build(),
            null,
            null,
        )
    }

    /** AutoInput helper: clicks the first node matching [text] or its clickable ancestor. */
    fun clickByText(text: String): Boolean = clickNodeByText(listOf(text))

    /** AutoInput helper: clicks the first node matching full Android view ID (`pkg:id/name`). */
    fun clickByViewId(viewId: String): Boolean {
        if (isProtectedForeground() || viewId.isBlank()) return false
        val root = rootInActiveWindow ?: return false
        val matches = root.findAccessibilityNodeInfosByViewId(viewId) ?: return false
        for (node in matches) {
            var target: AccessibilityNodeInfo? = node
            while (target != null && !target.isClickable) target = target.parent
            if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        }
        return false
    }

    /** AutoInput helper: dispatches a normalized swipe gesture encoded as `"x1,y1,x2,y2[,durationMs]"`. */
    fun performSwipeString(spec: String): Boolean {
        if (isProtectedForeground()) return false
        val parts = spec.split(",").mapNotNull { it.trim().toFloatOrNull() }
        if (parts.size < 4) return false
        val dm = resources.displayMetrics
        val path = Path().apply {
            moveTo(parts[0].coerceIn(0f, 1f) * dm.widthPixels, parts[1].coerceIn(0f, 1f) * dm.heightPixels)
            lineTo(parts[2].coerceIn(0f, 1f) * dm.widthPixels, parts[3].coerceIn(0f, 1f) * dm.heightPixels)
        }
        val duration = parts.getOrNull(4)?.toLong()?.coerceIn(60L, 2_000L) ?: 260L
        return dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, duration)).build(),
            null,
            null,
        )
    }

    /** AutoInput helper: sets text on the currently focused editable field. */
    fun typeTextIntoFocused(text: String): Boolean = injectText(text)

    private fun maybeOverrideStockLauncher(pkg: String, cls: String = "") {
        if (!isOverrideStockLauncherEnabled(this)) return
        if (pkg !in DefaultHomeOverridePolicy.STOCK_LAUNCHER_PACKAGES) return
        if (DefaultHomePersistence.isHomeRoleOrDefaultHeld(this)) return
        val now = System.currentTimeMillis()
        val resolvedHomeClasses = resolveKnownHomeClasses(pkg, now)
        if (!DefaultHomeOverridePolicy.shouldRedirectToHome(
                foregroundPkg = pkg,
                selfPkg = packageName,
                overrideEnabled = true,
                nowMs = now,
                bypassUntilMs = temporaryBypassUntilMs,
                lastRedirectMs = lastHomeRedirectMs,
                foregroundClass = cls,
                isDefaultHome = false,
                knownHomeClasses = resolvedHomeClasses,
            )
        ) {
            return
        }
        lastHomeRedirectMs = now
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            setPackage(packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        runCatching { startActivity(homeIntent) }
    }

    private fun resolveKnownHomeClasses(pkg: String, nowMs: Long): Set<String> {
        if (nowMs - lastHomeClassesFetchMs < 60_000L && cachedHomeClasses.isNotEmpty()) {
            return cachedHomeClasses[pkg].orEmpty()
        }
        lastHomeClassesFetchMs = nowMs
        val resolved = runCatching {
            val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            packageManager.queryIntentActivities(query, PackageManager.MATCH_DEFAULT_ONLY)
                .mapNotNull { it.activityInfo }
                .groupBy({ it.packageName }, { it.name })
                .mapValues { (_, names) -> names.toSet() }
        }.getOrDefault(emptyMap())
        cachedHomeClasses = resolved
        return resolved[pkg].orEmpty()
    }

    companion object {
        private const val PREFS_NAME = "faserf_default_home_prefs"
        private const val KEY_OVERRIDE_ENABLED = "override_stock_launcher_enabled"
        private const val KEY_OVERRIDE_POLICY_VERSION = "override_stock_launcher_policy_version"

        @Volatile
        var instance: LauncherAccessibilityService? = null
            private set

        val buttonMapperEngine = ButtonMapperEngine()

        @Volatile
        var onButtonActionRequested: ((ButtonAction) -> Unit)? = null

        @Volatile
        private var temporaryBypassUntilMs: Long = 0L

        @Volatile
        private var lastHomeRedirectMs: Long = 0L

        @Volatile
        private var lastFocusCheckUptimeMs: Long = 0L

        @Volatile
        private var lastHomeClassesFetchMs: Long = 0L

        @Volatile
        private var cachedHomeClasses: Map<String, Set<String>> = emptyMap()

        fun isOverrideStockLauncherEnabled(context: Context): Boolean {
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val isTv = DeviceModeHelper.isTvHardware(appCtx)
            val storedVersion = prefs.getInt(KEY_OVERRIDE_POLICY_VERSION, 0)
            if (DefaultHomeOverridePolicy.shouldResetImplicitDefaultOnPhone(isTv, storedVersion)) {
                prefs.edit()
                    .putBoolean(KEY_OVERRIDE_ENABLED, false)
                    .putInt(KEY_OVERRIDE_POLICY_VERSION, DefaultHomeOverridePolicy.POLICY_VERSION)
                    .apply()
                return false
            }
            return prefs.getBoolean(KEY_OVERRIDE_ENABLED, DefaultHomeOverridePolicy.defaultEnabledForFormFactor(isTv))
        }

        fun setOverrideStockLauncherEnabled(context: Context, enabled: Boolean) {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_OVERRIDE_ENABLED, enabled)
                .putInt(KEY_OVERRIDE_POLICY_VERSION, DefaultHomeOverridePolicy.POLICY_VERSION)
                .apply()
        }

        fun grantTemporaryBypass(durationMs: Long = 30_000L) {
            temporaryBypassUntilMs = System.currentTimeMillis() + durationMs.coerceAtLeast(1_000L)
        }

        @Volatile
        var foregroundPackage: String = ""

        @Volatile
        var isInputFocused: Boolean = false
            private set

        @Volatile
        var onForegroundChanged: ((String) -> Unit)? = null

        @Volatile
        var onInputFocusChanged: ((focused: Boolean, hint: String) -> Unit)? = null

        @Volatile
        private var lastInputFocused: Boolean = false

        @Volatile
        private var lastInputHint: String = ""

        private val SENSITIVE_TOKENS = listOf("bank", "sparkasse", "paypal", "bitwarden", "keepass", "1password", "authenticator")
        private val BROWSER_URL_IDS = mapOf(
            "com.android.chrome" to "com.android.chrome:id/url_bar",
            "org.mozilla.firefox" to "org.mozilla.firefox:id/mozac_browser_toolbar_url_view",
            "com.brave.browser" to "com.brave.browser:id/url_bar",
            "com.microsoft.emmx" to "com.microsoft.emmx:id/url_bar",
            "com.vivaldi.browser" to "com.vivaldi.browser:id/url_bar",
        )
    }
}

package de.faserf.hamqtt

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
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
import de.faserf.common.FaserfLogger

/**
 * Opt-in AccessibilityService supporting global navigation, remote text input,
 * foreground package tracking, and UI button clicking for Play Store / OTA updates.
 */
class LauncherAccessibilityService : AccessibilityService() {

    private var lastInterceptedWindowPkg: String = ""

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo = serviceInfo?.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        }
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
                        maybeOverrideStockLauncher(pkg, cls, event.isFullScreen)
                    }
                }
                checkInputFocusState()
            }
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            -> {
                val now = SystemClock.uptimeMillis()
                event.packageName?.toString()?.let { pkg ->
                    if (pkg != lastInterceptedWindowPkg && pkg != packageName && pkg != "android" && pkg != "com.android.systemui") {
                        lastInterceptedWindowPkg = pkg
                        maybeInterceptOemButton(pkg)
                    }
                }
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
        if (!buttonMapperEngine.isRecording && de.faserf.hamqtt.companion.VolumeInputDebouncer
                .shouldConsumeHardwareKey(event.keyCode, event.action == KeyEvent.ACTION_DOWN, event.repeatCount)
        ) return true
        val cfg = ButtonMapperStore.load(this)
        if (!cfg.enabled && !buttonMapperEngine.isRecording) return false
        val isDown = event.action == KeyEvent.ACTION_DOWN
        val ctx = buildEvalContext()
        val decision = buttonMapperEngine.handleKeyEvent(
            config = cfg,
            keyCode = event.keyCode,
            scanCode = event.scanCode,
            isDown = isDown,
            repeatCount = event.repeatCount,
            nowMs = System.currentTimeMillis(),
            ctx = ctx,
            deviceName = event.device?.name.orEmpty(),
        )
        decision.matchedRule?.let { executeButtonAction(it.action) }
        return decision.consume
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
        if (pkg.contains("overlay", ignoreCase = true)) {
            performGlobalAction(GLOBAL_ACTION_BACK)
        } else {
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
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
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP,
                        )
                    }
                    runCatching { startActivity(deepLink) }.onFailure { err ->
                        FaserfLogger.w("ButtonMapper", "Failed to launch virtual target '$overlayKey': ${err.message}")
                    }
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

    private fun maybeOverrideStockLauncher(pkg: String, cls: String = "", isFullScreen: Boolean = true) {
        if (!isOverrideStockLauncherEnabled(this)) return
        if (pkg !in DefaultHomeOverridePolicy.STOCK_LAUNCHER_PACKAGES) return
        val isDefaultHome = DefaultHomePersistence.isHomeRoleOrDefaultHeld(this)
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val isInteractive = pm?.isInteractive ?: true
        val isLocked = km?.isKeyguardLocked ?: false
        val isTv = DeviceModeHelper.isTvHardware(this)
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
                isDefaultHome = isDefaultHome,
                knownHomeClasses = resolvedHomeClasses,
                isScreenInteractive = isInteractive,
                isKeyguardLocked = isLocked,
                isFullScreenWindow = isFullScreen,
                isTv = isTv,
            )
        ) {
            return
        }
        val breakerUntil = circuitBreaker.recordRedirect(now)
        if (breakerUntil > now) {
            circuitBreakerUntilMs = breakerUntil
            temporaryBypassUntilMs = maxOf(temporaryBypassUntilMs, breakerUntil)
            FaserfLogger.w(
                "LauncherA11y",
                "Home override loop guard tripped after redirecting $pkg/$cls — auto-paused for ${DefaultHomeOverridePolicy.CIRCUIT_BREAKER_COOLDOWN_MS / 1_000L}s",
            )
            HomeOverrideDiagnostics.record(this, pkg, cls, now)
            return
        }
        lastHomeRedirectMs = now
        HomeOverrideDiagnostics.record(this, pkg, cls, now)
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

        private val circuitBreaker = HomeOverrideCircuitBreaker()

        @Volatile
        var instance: LauncherAccessibilityService? = null
            private set

        val buttonMapperEngine = ButtonMapperEngine()

        @Volatile
        var onButtonActionRequested: ((ButtonAction) -> Unit)? = null

        @Volatile
        private var temporaryBypassUntilMs: Long = 0L

        @Volatile
        private var circuitBreakerUntilMs: Long = 0L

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

        fun grantTemporaryBypass(durationMs: Long = DefaultHomeOverridePolicy.SYSTEM_LAUNCHER_BYPASS_MS) {
            val now = System.currentTimeMillis()
            temporaryBypassUntilMs = maxOf(temporaryBypassUntilMs, now + durationMs.coerceAtLeast(1_000L))
        }

        fun clearBypass() {
            temporaryBypassUntilMs = 0L
            circuitBreakerUntilMs = 0L
            circuitBreaker.reset()
        }

        fun remainingBypassMs(nowMs: Long = System.currentTimeMillis()): Long =
            (temporaryBypassUntilMs - nowMs).coerceAtLeast(0L)

        fun isCircuitBreakerActive(nowMs: Long = System.currentTimeMillis()): Boolean =
            circuitBreakerUntilMs > nowMs

        fun lastRedirectSummary(context: Context? = null): String =
            HomeOverrideDiagnostics.summary(context)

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

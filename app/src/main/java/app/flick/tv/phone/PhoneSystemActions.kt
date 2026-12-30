// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Rect as AndroidRect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.View
import androidx.compose.ui.geometry.Rect
import app.flick.tv.R
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.platform.PixelHapticsEngine
import de.faserf.hamqtt.LauncherAccessibilityService
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Android system gestures, StatusBar expansion, screen lock, clip-reveal launches,
 * and tactile haptics for the smartphone launcher.
 */
object PhoneSystemActions {
    @SuppressLint("WrongConstant", "PrivateApi")
    fun expandNotificationsShade(context: Context): Boolean {
        val reflected = runCatching {
            val service = context.getSystemService("statusbar") ?: return@runCatching false
            val cls = Class.forName("android.app.StatusBarManager")
            cls.getMethod("expandNotificationsPanel").invoke(service)
            true
        }.onFailure {
            FaserfLogger.d("PhoneSystemActions", "StatusBar expandNotifications failed: ${it.message}")
        }.getOrDefault(false)
        if (reflected) return true
        return LauncherAccessibilityService.instance?.performGlobalKey("notifications") == true
    }

    @SuppressLint("WrongConstant", "PrivateApi")
    fun expandQuickSettingsShade(context: Context): Boolean {
        val reflected = runCatching {
            val service = context.getSystemService("statusbar") ?: return@runCatching false
            val cls = Class.forName("android.app.StatusBarManager")
            cls.getMethod("expandSettingsPanel").invoke(service)
            true
        }.onFailure {
            FaserfLogger.d("PhoneSystemActions", "StatusBar expandSettings failed: ${it.message}")
        }.getOrDefault(false)
        if (reflected) return true
        return LauncherAccessibilityService.instance?.performGlobalKey("quick_settings") == true
    }

    fun isAccessibilityEnabled(): Boolean = LauncherAccessibilityService.instance != null

    fun tryLockScreen(): Boolean =
        LauncherAccessibilityService.instance?.performGlobalKey("lock_screen") == true

    fun openRecents(): Boolean =
        LauncherAccessibilityService.instance?.performGlobalKey("recents") == true

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure { FaserfLogger.w("PhoneSystemActions", "Unable to open accessibility settings", it) }
    }

    fun buildClipRevealOptions(view: View?, bounds: Rect?): Bundle? =
        de.faserf.designsystem.launcher.PixelAppLaunchTransitions.buildIconLaunchOptions(
            view = view,
            anchorRectInRoot = bounds,
            reducedMotion = false,
            fallbackEnterAnim = R.anim.launcher_app_open_enter,
            fallbackExitAnim = R.anim.launcher_app_open_exit,
        )

    fun launchPackageWithReveal(
        context: Context,
        view: View?,
        bounds: Rect?,
        packageName: String,
        userSerial: Long = 0L,
        componentName: String = "",
    ): Boolean {
        if (packageName == context.packageName) return false
        de.faserf.ecosystem.platform.Android18PlatformCompat.requestHighRefreshSpringBurst(view, targetFps = 120f)
        val sourceBounds = de.faserf.designsystem.launcher.PixelAppLaunchTransitions.toSourceBounds(bounds)
        val opts = buildClipRevealOptions(view, bounds)
        if (userSerial > 0L) {
            val la = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
            val handle = PhoneProfileSupport.findUserHandle(context, userSerial)
            val comp = componentName.takeIf { it.isNotBlank() }?.let(ComponentName::unflattenFromString)
                ?: la?.getActivityList(packageName, handle)?.firstOrNull()?.componentName
            if (la != null && comp != null) {
                return runCatching {
                    la.startMainActivity(comp, handle, sourceBounds, opts)
                    PhoneRecentAppsTracker.recordLaunch(packageName)
                    ContextualAppPredictor.recordLaunch(context, packageName)
                    true
                }.onFailure {
                    FaserfLogger.w("PhoneSystemActions", "Profile launch failed for $packageName (u$userSerial)", it)
                }.getOrDefault(false)
            }
        }
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: context.packageManager.getLeanbackLaunchIntentForPackage(packageName)
            ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (sourceBounds != null) intent.sourceBounds = sourceBounds
        return runCatching {
            if (opts != null) context.startActivity(intent, opts) else context.startActivity(intent)
            PhoneRecentAppsTracker.recordLaunch(packageName)
            ContextualAppPredictor.recordLaunch(context, packageName)
            true
        }.onFailure {
            FaserfLogger.w("PhoneSystemActions", "Launch failed for $packageName", it)
        }.getOrDefault(false)
    }

    fun openWebSearch(context: Context, query: String): Boolean {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return openGoogleAiSearch(context, "")
        val searchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
            putExtra(android.app.SearchManager.QUERY, trimmed)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = runCatching {
            context.startActivity(searchIntent)
            true
        }.onFailure {
            FaserfLogger.d("PhoneSystemActions", "ACTION_WEB_SEARCH unavailable: ${it.message}")
        }.getOrDefault(false)
        if (launched) return true
        val url = "https://www.google.com/search?q=" + Uri.encode(trimmed)
        return openViewUrl(context, url, "Web search failed")
    }

    /** Opens Google AI Search mode (`udm=50`) in a real browser / Custom Tab (bypasses Google App stripping). */
    fun openGoogleAiSearch(context: Context, query: String = ""): Boolean =
        de.faserf.pixelai.GoogleAiSearchLauncher.openGoogleAiSearch(context, query)

    /** Hands [query] off to the native Gemini app (ACTION_SEND or clipboard fallback) with helpful feedback. */
    fun openAskGemini(context: Context, query: String = ""): de.faserf.pixelai.GeminiDispatchResult {
        val result = de.faserf.pixelai.GeminiAppBridge.askGemini(context, query)
        if (result == de.faserf.pixelai.GeminiDispatchResult.OPENED_APP_WITH_CLIPBOARD && query.isNotBlank()) {
            android.widget.Toast.makeText(
                context,
                context.getString(R.string.phone_gemini_prompt_copied),
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        }
        return result
    }

    /** Opens Gemini Live voice conversation directly when available. */
    fun openGeminiLive(context: Context): Boolean =
        de.faserf.pixelai.GeminiAppBridge.launch(context, de.faserf.pixelai.GeminiLaunchAction.LIVE)

    /**
     * Opens Google Lens via dedicated package, `googleapp://lens` (Google app first, then generic),
     * Lens activities, `lens.google.com` in a real browser / Custom Tab, and finally [onFallbackQr].
     */
    fun openGoogleLens(context: Context, onFallbackQr: (() -> Unit)? = null): Boolean {
        val pm = context.packageManager
        val candidates = listOfNotNull(
            pm.getLaunchIntentForPackage(de.faserf.pixelai.GeminiAppBridge.LENS_PACKAGE),
            Intent(Intent.ACTION_VIEW, Uri.parse("googleapp://lens"))
                .setPackage(de.faserf.pixelai.GeminiAppBridge.GOOGLE_APP_PACKAGE),
            Intent(Intent.ACTION_VIEW, Uri.parse("googleapp://lens")),
            Intent(Intent.ACTION_MAIN).setClassName(
                de.faserf.pixelai.GeminiAppBridge.GOOGLE_APP_PACKAGE,
                "com.google.android.apps.search.lens.LensActivity",
            ),
            Intent(Intent.ACTION_MAIN).setClassName(
                de.faserf.pixelai.GeminiAppBridge.GOOGLE_APP_PACKAGE,
                de.faserf.pixelai.GeminiAppBridge.LENS_ACTIVITY,
            ),
            Intent("com.google.android.gms.lens.ACTION_LENS")
                .setPackage(de.faserf.pixelai.GeminiAppBridge.GOOGLE_APP_PACKAGE),
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val started = runCatching {
                context.startActivity(intent)
                true
            }.onFailure {
                FaserfLogger.d("PhoneSystemActions", "Lens candidate unavailable: ${it.message}")
            }.getOrDefault(false)
            if (started) return true
        }
        if (de.faserf.pixelai.GoogleAiSearchLauncher.openUrlInBrowser(context, "https://lens.google.com/")) {
            return true
        }
        onFallbackQr?.invoke()
        return onFallbackQr != null
    }

    /** Launches external Google / Gemini Voice Assistant directly, falling back to [onFallbackInApp]. */
    fun openVoiceAssistant(context: Context, onFallbackInApp: (() -> Unit)? = null): Boolean {
        val candidates = buildList {
            if (de.faserf.pixelai.GeminiAppBridge.isGeminiInstalled(context)) {
                add(
                    Intent(Intent.ACTION_VOICE_COMMAND)
                        .setPackage(de.faserf.pixelai.GeminiAppBridge.GEMINI_PACKAGE),
                )
            }
            add(
                Intent(Intent.ACTION_VOICE_COMMAND)
                    .setPackage(de.faserf.pixelai.GeminiAppBridge.GOOGLE_APP_PACKAGE),
            )
            add(Intent(Intent.ACTION_VOICE_COMMAND))
            add(Intent(Intent.ACTION_ASSIST))
            add(Intent(RecognizerIntent.ACTION_WEB_SEARCH))
        }
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val started = runCatching {
                context.startActivity(intent)
                true
            }.onFailure {
                FaserfLogger.d("PhoneSystemActions", "Voice assistant candidate unavailable: ${it.message}")
            }.getOrDefault(false)
            if (started) return true
        }
        onFallbackInApp?.invoke()
        return onFallbackInApp != null
    }

    internal fun resolveEffectiveAiTarget(
        target: PhoneQsbAiTarget,
        hermesConfigured: Boolean,
        preferGeminiFallback: Boolean = false,
    ): PhoneQsbAiTarget = when {
        target == PhoneQsbAiTarget.HERMES_AI && !hermesConfigured ->
            if (preferGeminiFallback) PhoneQsbAiTarget.GEMINI_APP else PhoneQsbAiTarget.GOOGLE_AI_SEARCH
        else -> target
    }

    /** Launches the configured QSB AI shortcut target with graceful fallbacks. */
    fun openAiShortcut(
        context: Context,
        target: PhoneQsbAiTarget,
        query: String = "",
        hermesConfigured: Boolean = true,
        preferGeminiFallback: Boolean = false,
        onOpenHermes: (String) -> Unit,
    ): Boolean = when (resolveEffectiveAiTarget(target, hermesConfigured, preferGeminiFallback)) {
        PhoneQsbAiTarget.GOOGLE_AI_SEARCH -> openGoogleAiSearch(context, query)
        PhoneQsbAiTarget.HERMES_AI -> {
            onOpenHermes(query)
            true
        }
        PhoneQsbAiTarget.GEMINI_APP -> {
            openAskGemini(context, query) != de.faserf.pixelai.GeminiDispatchResult.FAILED
        }
    }

    /** Builds a standard Android speech-recognition intent for Voice Search. */
    fun buildVoiceSearchIntent(prompt: String = "Speak to search"): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
        }

    /** Extracts the highest-confidence recognized phrase from a speech activity result. */
    fun extractTopVoiceResult(data: Intent?): String? =
        data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull { !it.isNullOrBlank() }
            ?.trim()

    private fun openViewUrl(context: Context, url: String, failureLog: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            true
        }.onFailure {
            FaserfLogger.w("PhoneSystemActions", failureLog, it)
        }.getOrDefault(false)
    }
}

object PhoneHaptics {
    fun tick(view: View) {
        runCatching { PixelHapticsEngine.elasticTick(view.context, view) }
    }

    fun longPress(view: View) {
        runCatching { PixelHapticsEngine.springDetent(view.context, view) }
    }

    fun confirm(view: View) {
        runCatching { PixelHapticsEngine.confirmWave(view.context, view) }
    }

    fun gestureSnap(view: View) {
        runCatching { PixelHapticsEngine.springDetent(view.context, view) }
    }

    fun gestureEnd(view: View) {
        runCatching { PixelHapticsEngine.confirmWave(view.context, view) }
    }

    fun segmentTick(view: View) {
        runCatching { PixelHapticsEngine.elasticTick(view.context, view) }
    }

    fun reject(view: View) {
        runCatching { PixelHapticsEngine.rejectPulse(view.context, view) }
    }

    fun edgeBump(view: View) {
        runCatching { PixelHapticsEngine.elasticTick(view.context, view) }
    }
}

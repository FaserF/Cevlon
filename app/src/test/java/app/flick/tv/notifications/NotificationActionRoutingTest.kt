// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.notifications

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * CI guard ensuring notification buttons ("Open Updater", deep-link actions, routine links)
 * stay trampoline-free on Android 12+ and route to registered schemes/activities.
 */
class NotificationActionRoutingTest {
    private fun repoRoot(): File =
        generateSequence(File(System.getProperty("user.dir") ?: ".")) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").exists() }
            ?: File(".")

    @Test
    fun manifestRegistersAllInternalSchemes() {
        val manifest = File(repoRoot(), "app/src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        for (scheme in listOf("faserf", "faserf-app", "cevlon", "smarthome-launcher")) {
            assertTrue(
                "AndroidManifest.xml must register scheme '$scheme'",
                "android:scheme=\"$scheme\"" in manifest,
            )
        }
    }

    @Test
    fun deepLinkRouterAcceptsFaserfScheme() {
        val router = File(repoRoot(), "app/src/main/java/app/flick/tv/EcosystemDeepLinkRouter.kt").readText(Charsets.UTF_8)
        assertTrue(
            "EcosystemDeepLinkRouter must accept faserf:// scheme for updater notifications",
            "scheme != \"faserf\"" in router,
        )
    }

    @Test
    fun launcherUpdateNotifierUsesExplicitMainActivityIntent() {
        val notifier = File(repoRoot(), "app/src/main/java/app/flick/tv/updates/LauncherUpdateNotifier.kt").readText(Charsets.UTF_8)
        assertTrue(
            "LauncherUpdateNotifier.deepLinkIntent must target MainActivity explicitly",
            "MainActivity::class.java" in notifier && "FLAG_ACTIVITY_CLEAR_TOP" in notifier,
        )
    }

    @Test
    fun richNotificationDispatcherUsesDirectActivityForUriActionsIfAvailable() {
        val sibling = File(repoRoot(), "../repo-template/android-packages/notify-android/src/main/kotlin/de/faserf/notify/android/RichNotificationDispatcher.kt")
        if (!sibling.exists()) return
        val src = sibling.readText(Charsets.UTF_8)
        assertTrue(
            "RichNotificationDispatcher must resolve URI actions directly to PendingIntent.getActivity",
            "resolveDirectActivityIntent(" in src && "PendingIntent.getActivity(" in src,
        )
    }
}

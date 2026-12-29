// SPDX-License-Identifier: GPL-3.0-only
// Shared FaserF/repo-template composite-build substitutions for both root and desktop/ Gradle roots.
import java.io.File

fun resolveTemplatePackagesDir(envVar: String, relPath: String): File? {
    val fromEnv = providers.environmentVariable(envVar).orNull
        ?.takeIf { it.isNotBlank() }
        ?.let { File(it) }
    if (fromEnv != null && fromEnv.resolve("settings.gradle.kts").exists()) {
        return fromEnv
    }
    return listOf(
        settingsDir.resolve("../repo-template/$relPath"),
        settingsDir.resolve("../../repo-template/$relPath"),
    ).firstOrNull { it.resolve("settings.gradle.kts").exists() }
}

val androidPackagesModules = listOf(
    "compose-designsystem",
    "media-core",
    "hermes-domain-core",
    "ecosystem-core",
    "updater-core",
    "updater-ui",
    "updater-shizuku",
    "updater-root",
    "virtual-apps-model",
    "virtual-apps-core",
    "settings-ui",
    "tv-remote-core",
    "tv-shell-core",
    "tv-ui-core",
    "hermes-virtual-apps",
    "automation-core",
    "cast-core",
    "cinema-protocol-core",
    "app-control-core",
    "video-bridge-core",
    "plugin-core",
    "plugin-hub-ui",
    "mini-os-kernel",
    "agy-core",
    "integration-core",
    "integration-android-ui",
    "privatedns-core",
    "pixel-ai-core",
    "universal-search-engine",
    "universal-search-core",
    "streaming-hub-core",
    "messaging-hub-core",
    "app-store-core",
    "google-home-core",
    "recommendation-core",
    "wallpaper-style-core",
    "notify-core",
    "notify-android",
    "issue-reporter-core",
    "pwa-engine-core",
    "design-tokens",
    "network-core",
    "ai-transport-core",
    "wellbeing-core",
    "shorts-core",
    "nexscore-core",
    "remote-control-core",
    "remote-settings-core",
    "device-mesh-core",
    "config-backup-core",
    "switchcraft-core",
    "profiles-core",
    "weather-core",
    "transit-core",
    "phone-link-core",
    "ambilight-core",
    "faserf-common",
    "widget-ui",
    "widget-glance",
    "video-engine",
)

val localPackagesDir = resolveTemplatePackagesDir("REPO_TEMPLATE_PACKAGES_DIR", "android-packages")
if (localPackagesDir != null) {
    includeBuild(localPackagesDir) {
        dependencySubstitution {
            androidPackagesModules.forEach { mod ->
                substitute(module("de.faserf:$mod")).using(project(":$mod"))
            }
        }
    }
}

val desktopPackagesModules = mapOf(
    "desktop-shell-core" to ":desktop-shell-core",
    "desktop-windows-core" to ":desktop-windows-core",
    "desktop-linux-core" to ":desktop-linux-core",
    "tv-ui-core-desktop" to ":tv-ui-core",
    "desktop-remote-agent" to ":desktop-remote-agent",
    "desktop-updater-core" to ":desktop-updater-core",
)

val localDesktopPackagesDir = resolveTemplatePackagesDir("REPO_TEMPLATE_DESKTOP_PACKAGES_DIR", "desktop-packages")
if (localDesktopPackagesDir != null) {
    includeBuild(localDesktopPackagesDir) {
        dependencySubstitution {
            desktopPackagesModules.forEach { (artifact, proj) ->
                substitute(module("de.faserf:$artifact")).using(project(proj))
            }
        }
    }
}

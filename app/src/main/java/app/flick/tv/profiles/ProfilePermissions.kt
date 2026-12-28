package app.flick.tv.profiles

import app.flick.tv.settings.LauncherSettings
import app.flick.tv.settings.SettingsCodec
import de.faserf.profiles.Profile as CoreProfile
import de.faserf.profiles.ProfilePermissionsCore

private fun Profile.toCore(): CoreProfile = CoreProfile(
    id = id,
    name = name,
    child = child,
    avatar = avatar,
    allowedApps = allowedApps,
    pinSalt = pinSalt,
    pinHash = pinHash,
    wallpaperUri = wallpaperUri,
    appOrder = appOrder,
)

private fun List<Profile>.mergeAllowedApps(updatedCore: List<CoreProfile>): List<Profile> {
    val byId = updatedCore.associateBy { it.id }
    return mapNotNull { original ->
        byId[original.id]?.let { core -> original.copy(allowedApps = core.allowedApps) }
    }
}

/** Apply one permission to the latest saved profile, preserving unrelated edits and permissions. */
internal fun LauncherSettings.withChildApp(profileId: String, app: String, allowed: Boolean): LauncherSettings {
    val updated = ProfilePermissionsCore.withChildApp(
        profiles = profiles.map { it.toCore() },
        profileId = profileId,
        appPackage = app,
        allowed = allowed,
        packageValidator = SettingsCodec::validPackageName,
    )
    return copy(profiles = profiles.mergeAllowedApps(updated))
}

internal fun LauncherSettings.withoutProfile(profileId: String): LauncherSettings {
    val (remainingCore, selected) = ProfilePermissionsCore.withoutProfile(
        profiles = profiles.map { it.toCore() },
        activeProfileId = activeProfileId,
        profileId = profileId,
    )
    return copy(profiles = profiles.mergeAllowedApps(remainingCore), activeProfileId = selected)
}

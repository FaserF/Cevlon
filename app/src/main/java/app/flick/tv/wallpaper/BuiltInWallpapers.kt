package app.flick.tv.wallpaper

import app.flick.tv.BuildConfig
import app.flick.tv.R

internal data class BuiltInWallpaper(
    val id: String,
    val title: String,
    val drawable: Int,
    val drawableName: String,
) {
    // Resource names remain stable when Android reassigns numeric IDs in an app update.
    val uri: String get() = "android.resource://${BuildConfig.APPLICATION_ID}/drawable/$drawableName"
}

internal object BuiltInWallpapers {
    val items = listOf(
        BuiltInWallpaper("cevlon-tv", "Cevlon TV", R.drawable.cevlon_tv_default, "cevlon_tv_default"),
        BuiltInWallpaper("cevlon-phone-home", "Cevlon Phone Home", R.drawable.cevlon_phone_home, "cevlon_phone_home"),
        BuiltInWallpaper("cevlon-phone-lock", "Cevlon Phone Lock", R.drawable.cevlon_phone_lock, "cevlon_phone_lock"),
    )

    val defaultTv: BuiltInWallpaper get() = items.first { it.id == "cevlon-tv" }
    val defaultPhoneHome: BuiltInWallpaper get() = items.first { it.id == "cevlon-phone-home" }
    val defaultPhoneLock: BuiltInWallpaper get() = items.first { it.id == "cevlon-phone-lock" }

    private const val legacyResourcePrefix = "android.resource://app.flick/"
    private val legacyDrawableNames = setOf(
        "flick_alpine_dusk",
        "flick_ivory_fold",
        "flick_midnight_ribbon",
        "flick_ember_arc",
        "flick_deep_current",
        "flick_sunny_block_garden",
        "flick_twilight_floating_islands",
        "flick_midnight_herbarium",
        "flick_fern_after_rain",
        "flick_petal_nocturne",
    )

    fun find(uri: String): BuiltInWallpaper? {
        val currentPrefix = "android.resource://${BuildConfig.APPLICATION_ID}/"
        val resource = if (uri.startsWith(legacyResourcePrefix)) {
            currentPrefix + uri.removePrefix(legacyResourcePrefix)
        } else uri
        items.firstOrNull { it.uri == resource }?.let { return it }
        val drawablePrefix = "${currentPrefix}drawable/"
        if (resource.startsWith(drawablePrefix)) {
            val name = resource.removePrefix(drawablePrefix)
            if (name in legacyDrawableNames) return defaultTv
        }
        return null
    }

    fun initialSettings(isTv: Boolean = true) =
        WallpaperSettings(photos = listOf(WallpaperPhoto((if (isTv) defaultTv else defaultPhoneHome).uri)))
}

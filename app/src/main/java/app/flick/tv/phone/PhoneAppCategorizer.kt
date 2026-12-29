// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import androidx.annotation.StringRes
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.VirtualAppCatalogueBuilder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Ultra-lean 6-group App Drawer categories (+ `ALL` & `OTHER`).
 * Apps may belong to at most [MAX_GROUPS_PER_APP] (2) non-`OTHER` groups automatically.
 */
enum class PhoneAppCategory(
    val label: String,
    @StringRes val labelRes: Int,
) {
    ALL("All", R.string.phone_cat_all),
    COMMUNICATION("Social & Chat", R.string.phone_cat_communication),
    MEDIA("Media", R.string.phone_cat_media),
    GAMES("Games", R.string.phone_cat_games),
    PRODUCTIVITY("Productivity", R.string.phone_cat_productivity),
    SMART_HOME_TRAVEL("Smart Home & Travel", R.string.phone_cat_smart_home_travel),
    TOOLS("Tools", R.string.phone_cat_tools),
    OTHER("Other", R.string.phone_cat_other),
    ;

    companion object {
        const val MAX_GROUPS_PER_APP = 2

        /** Parses current or legacy cached enum names into the consolidated 6-group model. */
        fun fromWireOrLegacy(raw: String?): PhoneAppCategory? = when (raw?.trim()?.uppercase(Locale.US)) {
            "COMMUNICATION", "SOCIAL" -> COMMUNICATION
            "MEDIA", "PHOTO_VIDEO", "CAMERA", "VIDEO", "AUDIO", "MUSIC" -> MEDIA
            "GAMES", "GAME" -> GAMES
            "PRODUCTIVITY", "NEWS", "BROWSERS_WEB", "WEB", "OFFICE", "FINANCE", "SHOPPING" -> PRODUCTIVITY
            "SMART_HOME_TRAVEL", "SMART_HOME", "NAVIGATION", "MAPS", "TRAVEL" -> SMART_HOME_TRAVEL
            "TOOLS", "SYSTEM_TOOLS", "INTEGRATED", "UTILITIES", "SYSTEM" -> TOOLS
            "OTHER" -> OTHER
            else -> null
        }
    }
}

/** Snapshot of package capabilities discovered dynamically via `PackageManager`. */
data class CapabilitySnapshot(
    val browsers: Set<String> = emptySet(),
    val communication: Set<String> = emptySet(),
    val media: Set<String> = emptySet(),
    val photoVideo: Set<String> = emptySet(),
    val productivity: Set<String> = emptySet(),
    val navigation: Set<String> = emptySet(),
    val smartHome: Set<String> = emptySet(),
    val systemTools: Set<String> = emptySet(),
) {
    fun isEmpty(): Boolean =
        browsers.isEmpty() && communication.isEmpty() && media.isEmpty() &&
            photoVideo.isEmpty() && productivity.isEmpty() && navigation.isEmpty() &&
            smartHome.isEmpty() && systemTools.isEmpty()
}

object PhoneAppCategorizer {
    private const val CATEGORY_APP_FILES_COMPAT = "android.intent.category.APP_FILES"
    private const val ACTION_CONTROLS_PROVIDER = "android.service.controls.ControlsProviderService"
    private const val ACTION_ACCESSIBILITY_SERVICE = "android.accessibilityservice.AccessibilityService"

    private val _capabilities = MutableStateFlow(CapabilitySnapshot())
    val capabilities: StateFlow<CapabilitySnapshot> = _capabilities.asStateFlow()

    fun refreshCapabilities(context: Context): CapabilitySnapshot {
        val pm = context.packageManager
        val snapshot = CapabilitySnapshot(
            browsers = queryActivities(
                pm,
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER),
                Intent(Intent.ACTION_VIEW, Uri.parse("http://example.invalid")).addCategory(Intent.CATEGORY_BROWSABLE),
            ),
            communication = queryActivities(
                pm,
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING),
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_EMAIL),
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CONTACTS),
                Intent(Intent.ACTION_DIAL),
            ),
            media = queryActivities(pm, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC)),
            photoVideo = queryActivities(
                pm,
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY),
                Intent(MediaStore.ACTION_IMAGE_CAPTURE),
            ),
            productivity = queryActivities(
                pm,
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR),
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR),
            ),
            navigation = queryActivities(pm, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MAPS)),
            smartHome = queryServices(pm, Intent(ACTION_CONTROLS_PROVIDER)),
            systemTools = queryActivities(
                pm,
                Intent(Intent.ACTION_MAIN).addCategory(CATEGORY_APP_FILES_COMPAT),
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                Intent(Settings.ACTION_SETTINGS),
                Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS),
            ) + queryServices(pm, Intent(ACTION_ACCESSIBILITY_SERVICE)),
        )
        _capabilities.value = snapshot
        return snapshot
    }

    /**
     * Multi-group classifier (max 2 non-`OTHER` groups per app):
     * 1. Cached Play/Aurora/F-Droid store categories
     * 2. AI/manual overrides
     * 3. Official Android `ApplicationInfo.category`
     * 4. `PackageManager` capability intent filters
     * 5. `OTHER` fallback when nothing matches
     */
    fun classifyAll(
        app: AppEntry,
        capabilities: CapabilitySnapshot = _capabilities.value,
        overrides: Map<String, PhoneAppCategory> = emptyMap(),
        storeCategories: Map<String, List<PhoneAppCategory>> = emptyMap(),
    ): Set<PhoneAppCategory> {
        val groups = LinkedHashSet<PhoneAppCategory>()
        fun add(cat: PhoneAppCategory?) {
            if (cat == null || cat == PhoneAppCategory.ALL || cat == PhoneAppCategory.OTHER) return
            if (groups.size < PhoneAppCategory.MAX_GROUPS_PER_APP) groups.add(cat)
        }

        if (VirtualAppCatalogueBuilder.isVirtualPackage(app.packageName)) {
            val id = (app.packageName + " " + app.name).lowercase(Locale.US)
            when {
                app.category == ApplicationInfo.CATEGORY_GAME || id.contains("nexscore") || id.contains("game") -> add(PhoneAppCategory.GAMES)
                id.contains("media") || id.contains("cinema") || id.contains("music") || id.contains("video") || id.contains("short") || id.contains("stream") -> add(PhoneAppCategory.MEDIA)
                id.contains("messag") || id.contains("chat") || id.contains("mail") -> add(PhoneAppCategory.COMMUNICATION)
                id.contains("transit") || id.contains("home") || id.contains("weather") -> add(PhoneAppCategory.SMART_HOME_TRAVEL)
                else -> add(PhoneAppCategory.TOOLS)
            }
            return groups.ifEmpty { setOf(PhoneAppCategory.TOOLS) }
        }

        storeCategories[app.packageName]?.forEach(::add)
        add(overrides[app.packageName])
        add(fromAndroidCategory(app.category))

        val pkg = app.packageName
        if (pkg in capabilities.smartHome) add(PhoneAppCategory.SMART_HOME_TRAVEL)
        if (pkg in capabilities.navigation) add(PhoneAppCategory.SMART_HOME_TRAVEL)
        if (pkg in capabilities.communication) add(PhoneAppCategory.COMMUNICATION)
        if (pkg in capabilities.media || pkg in capabilities.photoVideo) add(PhoneAppCategory.MEDIA)
        if (pkg in capabilities.browsers || pkg in capabilities.productivity) add(PhoneAppCategory.PRODUCTIVITY)
        if (pkg in capabilities.systemTools) add(PhoneAppCategory.TOOLS)

        return if (groups.isEmpty()) setOf(PhoneAppCategory.OTHER) else groups
    }

    /** Primary category helper preserving single-value callers. */
    fun classify(
        app: AppEntry,
        capabilities: CapabilitySnapshot = _capabilities.value,
        overrides: Map<String, PhoneAppCategory> = emptyMap(),
        storeCategories: Map<String, List<PhoneAppCategory>> = emptyMap(),
    ): PhoneAppCategory = classifyAll(app, capabilities, overrides, storeCategories).first()

    /** Maps official Android `ApplicationInfo.category` constants (API 26+). */
    fun fromAndroidCategory(category: Int): PhoneAppCategory? = when (category) {
        ApplicationInfo.CATEGORY_GAME -> PhoneAppCategory.GAMES
        ApplicationInfo.CATEGORY_AUDIO,
        ApplicationInfo.CATEGORY_VIDEO,
        ApplicationInfo.CATEGORY_IMAGE,
        -> PhoneAppCategory.MEDIA
        ApplicationInfo.CATEGORY_SOCIAL -> PhoneAppCategory.COMMUNICATION
        ApplicationInfo.CATEGORY_NEWS,
        ApplicationInfo.CATEGORY_PRODUCTIVITY,
        -> PhoneAppCategory.PRODUCTIVITY
        ApplicationInfo.CATEGORY_MAPS -> PhoneAppCategory.SMART_HOME_TRAVEL
        ApplicationInfo.CATEGORY_ACCESSIBILITY -> PhoneAppCategory.TOOLS
        else -> null
    }

    /** Deterministically maps Google Play / Aurora / F-Droid genre strings into max 2 groups. */
    fun mapPlayGenreToCategories(rawGenre: String?): List<PhoneAppCategory> {
        val g = rawGenre.orEmpty().trim().uppercase(Locale.US)
            .replace('&', '_')
            .replace(Regex("[^A-Z0-9]+"), "_")
            .trim('_')
        if (g.isEmpty()) return emptyList()
        val out = LinkedHashSet<PhoneAppCategory>()
        when {
            g.startsWith("GAME") -> out.add(PhoneAppCategory.GAMES)
            g.contains("SOCIAL") || g.contains("COMMUNICATION") || g.contains("DATING") -> out.add(PhoneAppCategory.COMMUNICATION)
            g.contains("VIDEO") || g.contains("MUSIC") || g.contains("AUDIO") || g.contains("ENTERTAINMENT") ||
                g.contains("PHOTOGRAPHY") || g.contains("COMICS") || g.contains("ART_DESIGN") -> out.add(PhoneAppCategory.MEDIA)
            g.contains("MAPS") || g.contains("NAVIGATION") || g.contains("TRAVEL") || g.contains("AUTO") ||
                g.contains("WEATHER") || g.contains("HOUSE_HOME") || g.contains("SMART_HOME") -> out.add(PhoneAppCategory.SMART_HOME_TRAVEL)
            g.contains("PRODUCTIVITY") || g.contains("BUSINESS") || g.contains("FINANCE") || g.contains("NEWS") ||
                g.contains("BOOKS") || g.contains("EDUCATION") || g.contains("SHOPPING") || g.contains("OFFICE") ||
                g.contains("FOOD_DRINK") || g.contains("HEALTH") || g.contains("LIFESTYLE") -> out.add(PhoneAppCategory.PRODUCTIVITY)
            g.contains("TOOLS") || g.contains("PERSONALIZATION") || g.contains("SYSTEM") || g.contains("LIBRARIES") ||
                g.contains("UTILITIES") || g.contains("SECURITY") -> out.add(PhoneAppCategory.TOOLS)
        }
        return out.take(PhoneAppCategory.MAX_GROUPS_PER_APP)
    }

    fun resolveAllMulti(
        apps: List<AppEntry>,
        capabilities: CapabilitySnapshot = _capabilities.value,
        cachedOverrides: Map<String, PhoneAppCategory> = emptyMap(),
        storeCategories: Map<String, List<PhoneAppCategory>> = emptyMap(),
    ): Map<String, Set<PhoneAppCategory>> {
        val result = HashMap<String, Set<PhoneAppCategory>>(apps.size)
        for (app in apps) {
            result[app.packageName] = classifyAll(app, capabilities, cachedOverrides, storeCategories)
        }
        return result
    }

    fun resolveAll(
        apps: List<AppEntry>,
        capabilities: CapabilitySnapshot = _capabilities.value,
        cachedOverrides: Map<String, PhoneAppCategory> = emptyMap(),
        storeCategories: Map<String, List<PhoneAppCategory>> = emptyMap(),
    ): Map<String, PhoneAppCategory> =
        resolveAllMulti(apps, capabilities, cachedOverrides, storeCategories).mapValues { it.value.first() }

    /** Counts apps across multi-group memberships (`ALL` first, ordered by count, `OTHER` last). */
    fun availableCategoriesMulti(
        apps: List<AppEntry>,
        resolvedMulti: Map<String, Set<PhoneAppCategory>>,
    ): List<PhoneAppCategory> {
        if (apps.isEmpty()) return emptyList()
        val counts = HashMap<PhoneAppCategory, Int>()
        for (app in apps) {
            val cats = resolvedMulti[app.packageName] ?: setOf(PhoneAppCategory.OTHER)
            for (cat in cats) {
                if (cat != PhoneAppCategory.ALL) counts[cat] = (counts[cat] ?: 0) + 1
            }
        }
        if (counts.size < 2) return emptyList()
        val ordered = counts.entries
            .filter { it.key != PhoneAppCategory.OTHER && it.value > 0 }
            .sortedWith(compareByDescending<Map.Entry<PhoneAppCategory, Int>> { it.value }.thenBy { it.key.ordinal })
            .map { it.key }
        val result = ArrayList<PhoneAppCategory>(counts.size + 1)
        result.add(PhoneAppCategory.ALL)
        result.addAll(ordered)
        if ((counts[PhoneAppCategory.OTHER] ?: 0) > 0) result.add(PhoneAppCategory.OTHER)
        return result
    }

    fun availableCategories(
        apps: List<AppEntry>,
        resolved: Map<String, PhoneAppCategory>,
    ): List<PhoneAppCategory> = availableCategoriesMulti(apps, resolved.mapValues { setOf(it.value) })

    private fun queryActivities(pm: PackageManager, vararg intents: Intent): Set<String> {
        val pkgs = HashSet<String>()
        for (intent in intents) {
            runCatching { pm.queryIntentActivities(intent, 0) }
                .getOrNull()
                ?.forEach { info ->
                    val pkg = info.activityInfo?.packageName
                    if (!pkg.isNullOrBlank()) pkgs.add(pkg)
                }
        }
        return pkgs
    }

    private fun queryServices(pm: PackageManager, vararg intents: Intent): Set<String> {
        val pkgs = HashSet<String>()
        for (intent in intents) {
            runCatching { pm.queryIntentServices(intent, 0) }
                .getOrNull()
                ?.forEach { info ->
                    val pkg = info.serviceInfo?.packageName
                    if (!pkg.isNullOrBlank()) pkgs.add(pkg)
                }
        }
        return pkgs
    }
}

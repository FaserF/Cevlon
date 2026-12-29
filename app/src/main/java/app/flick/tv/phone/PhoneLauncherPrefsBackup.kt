// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import org.json.JSONArray
import org.json.JSONObject

/**
 * Lossless backup/restore codec for [PhoneLauncherConfig] fields that live outside
 * cross-device sync payloads (`exportFullJson` / `applyFullJson`).
 */
internal object PhoneLauncherPrefsBackup {
    fun writeExtraFullFields(target: JSONObject, c: PhoneLauncherConfig): JSONObject =
        target
            .put("phone_drawer_category_chips", c.drawerCategoryChips)
            .put("phone_swipe_on_icon", c.swipeOnIconEnabled)
            .put("phone_hidden_packages", JSONArray(c.hiddenPackages.sorted()))
            .put("phone_hidden_apps_auth_required", c.hiddenAppsAuthRequired)
            .put("phone_locked_packages", JSONArray(c.lockedPackages.sorted()))
            .put("phone_locked_folder_ids", JSONArray(c.lockedFolderIds.sorted()))
            .put("phone_themed_drawer_icons", c.themedDrawerIcons)
            .put("phone_dock_suggestion_ring", c.dockSuggestionRingEnabled)
            .put("phone_home_aag_compact", c.homeAtAGlanceCompact)
            .put("phone_popup_diagnostics", c.popupShowDiagnostics)
            .put("phone_popup_bubble_action", c.popupShowBubbleAction)
            .put("phone_minus_one_calm_mode", c.minusOneCalmMode)
            .put("phone_qsb_position", c.qsbPosition.name)
            .put("phone_drawer_search_position", c.drawerSearchPosition.name)
            .put("phone_show_top_smartspace", c.showTopSmartSpace)
            .put("phone_global_widget_theme_json", c.globalWidgetThemeJson)
            .put("phone_drawer_thumb_oriented", c.drawerThumbOriented)
            .put("phone_drawer_bottom_up_grid", c.drawerBottomUpGrid)

    fun readExtraFullFields(obj: JSONObject, cur: PhoneLauncherConfig): PhoneLauncherConfig {
        fun strSet(key: String, fallback: Set<String>): Set<String> {
            val arr = obj.optJSONArray(key) ?: return fallback
            return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.toSet()
        }
        fun boolOr(key: String, fallback: Boolean): Boolean =
            if (obj.has(key)) obj.optBoolean(key, fallback) else fallback
        fun <T : Enum<T>> enumOr(key: String, values: Array<T>, fallback: T): T =
            if (obj.has(key)) {
                val name = obj.optString(key)
                values.firstOrNull { it.name == name } ?: fallback
            } else fallback

        return cur.copy(
            drawerCategoryChips = boolOr("phone_drawer_category_chips", cur.drawerCategoryChips),
            swipeOnIconEnabled = boolOr("phone_swipe_on_icon", cur.swipeOnIconEnabled),
            hiddenPackages = strSet("phone_hidden_packages", cur.hiddenPackages),
            hiddenAppsAuthRequired = boolOr("phone_hidden_apps_auth_required", cur.hiddenAppsAuthRequired),
            lockedPackages = strSet("phone_locked_packages", cur.lockedPackages),
            lockedFolderIds = strSet("phone_locked_folder_ids", cur.lockedFolderIds),
            themedDrawerIcons = boolOr("phone_themed_drawer_icons", cur.themedDrawerIcons),
            dockSuggestionRingEnabled = boolOr("phone_dock_suggestion_ring", cur.dockSuggestionRingEnabled),
            homeAtAGlanceCompact = boolOr("phone_home_aag_compact", cur.homeAtAGlanceCompact),
            popupShowDiagnostics = boolOr("phone_popup_diagnostics", cur.popupShowDiagnostics),
            popupShowBubbleAction = boolOr("phone_popup_bubble_action", cur.popupShowBubbleAction),
            minusOneCalmMode = boolOr("phone_minus_one_calm_mode", cur.minusOneCalmMode),
            qsbPosition = enumOr("phone_qsb_position", PhoneSearchBarPosition.entries.toTypedArray(), cur.qsbPosition),
            drawerSearchPosition = enumOr("phone_drawer_search_position", PhoneSearchBarPosition.entries.toTypedArray(), cur.drawerSearchPosition),
            showTopSmartSpace = boolOr("phone_show_top_smartspace", cur.showTopSmartSpace),
            globalWidgetThemeJson = if (obj.has("phone_global_widget_theme_json")) obj.optString("phone_global_widget_theme_json", cur.globalWidgetThemeJson) else cur.globalWidgetThemeJson,
            drawerThumbOriented = boolOr("phone_drawer_thumb_oriented", cur.drawerThumbOriented),
            drawerBottomUpGrid = boolOr("phone_drawer_bottom_up_grid", cur.drawerBottomUpGrid),
        )
    }
}

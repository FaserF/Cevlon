// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.control

import app.flick.tv.ConfigStoreAdapter
import app.flick.tv.EcosystemOverlay
import app.flick.tv.home.LauncherTab
import org.json.JSONArray
import org.json.JSONObject

/**
 * Thin host abstraction isolating Android framework APIs so `AndroidControlTarget`
 * can be exhaustively unit tested on the JVM without Robolectric.
 */
internal interface AndroidControlHost {
    val configAdapter: ConfigStoreAdapter
    val versionName: String
    val versionCode: Int
    val isPhoneMode: Boolean
    val currentOverlayName: String

    fun openOverlay(overlay: EcosystemOverlay)
    fun closeOverlay()
    fun requestTab(tab: LauncherTab)
    fun currentTabName(): String

    fun getWallpaperSetting(key: String): Any?
    fun setWallpaperSetting(key: String, rawValue: String): Result<Any?>
    fun wallpaperStatus(): JSONObject

    fun getPhonePref(key: String): Any?
    fun setPhonePref(key: String, rawValue: String): Result<Any?>

    fun mediaCommand(action: String): Result<JSONObject>
    fun playbackState(): JSONObject

    fun connectJellyfin(url: String, apiKey: String): JSONObject
    fun playJellyfinItem(itemId: String?, serverId: String?)
    fun startHaSso(): JSONObject
    fun triggerAccountSync(): JSONObject
    fun logout(): JSONObject

    fun mqttBridgeStatus(): JSONObject
    fun syncMqttBridge(): JSONObject

    fun listVirtualApps(): JSONArray
    fun launchVirtualApp(id: String): Boolean
    fun dispatchDpadKeys(keys: List<String>): JSONObject

    fun checkUpdates(): JSONObject
    fun updateStatus(): JSONObject

    fun ambilightStatus(): JSONObject
    fun ambilightCalibrate(): JSONObject
    fun ambilightRestore(): JSONObject

    fun companionInfo(): JSONObject
    fun companionRotatePin(): JSONObject

    fun setDebugHud(enabled: Boolean): JSONObject
    fun hermesQuery(query: String): JSONObject

    fun readLogs(tail: Int, level: String?): JSONArray
    fun writeControlArtifact(id: String, extension: String, content: String): String
    fun snapshotToFile(id: String, path: String?): JSONObject

    fun handlesExtendedSetting(key: String): Boolean = false
    fun getExtendedSetting(key: String): Any? = null
    fun setExtendedSetting(key: String, rawValue: String): Result<Any?> =
        Result.failure(IllegalArgumentException("Unknown extended setting '$key'"))
    fun resetExtendedSetting(key: String): Result<Any?> =
        Result.failure(IllegalArgumentException("Unknown extended setting '$key'"))
    fun listExtendedSettings(): JSONArray = JSONArray()
    fun extendedStoreSnapshot(store: String): JSONObject =
        JSONObject().put("ok", true).put("store", store).put("settings", JSONArray())
    fun invokeExtendedAction(id: String, args: JSONObject): JSONObject? = null
    fun uiPingState(): JSONObject = JSONObject()
        .put("ok", true)
        .put("eventSeq", ControlTelemetryTracker.currentSeq())
        .put("overlay", currentOverlayName)
        .put("tab", currentTabName())
        .put("isPhone", isPhoneMode)
    fun uiTelemetrySnapshot(): JSONObject = uiPingState().put("events", JSONArray())
    fun uiTelemetryReset(): JSONObject = ControlTelemetryTracker.resetBaseline()
    fun authState(): JSONObject = JSONObject().put("authenticated", false).put("auth_method", "none")
    fun accountsState(): JSONObject = JSONObject().put("synced", false).put("revision", 0L)
}

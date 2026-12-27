// SPDX-License-Identifier: MIT
package de.faserf.feature.pixelai

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import de.faserf.pixelai.FaserfAgentToolSpec
import de.faserf.pixelai.FaserfAppFunctionsRegistry
import de.faserf.pixelai.ToolRiskLevel
import org.json.JSONObject

/**
 * Exposes core SmartHome Launcher actions as Android 16/17 QPR3/18 `AppFunctions` via
 * [FaserfAppFunctionsRegistry], enforces risk-tiered confirmation, publishes dynamic Magic Cue
 * `LocusId` shortcuts, and routes assistant invocations to the bound [LauncherAppFunctionHost].
 */
object LauncherAppFunctionsBridge {
    val registry: FaserfAppFunctionsRegistry = FaserfAppFunctionsRegistry()
    val defaultFunctions: List<LauncherAppFunction> = LauncherAppTasksCatalog.defaultFunctions
    val defaultToolSpecs: List<FaserfAgentToolSpec> = LauncherAppTasksCatalog.defaultToolSpecs

    @Volatile
    private var host: LauncherAppFunctionHost? = null

    init {
        defaultToolSpecs.forEach { registry.register(it) }
    }

    fun requiresConfirmation(functionId: String): Boolean {
        val spec = registry.get(functionId) ?: return false
        return spec.riskLevel == ToolRiskLevel.MEDIUM || spec.riskLevel == ToolRiskLevel.HIGH
    }

    fun bindHost(actionHost: LauncherAppFunctionHost) {
        host = actionHost
        val byId = defaultToolSpecs.associateBy { it.id }
        fun reg(id: String, handler: suspend (JSONObject) -> Result<String>) {
            val spec = byId[id] ?: return
            registry.register(spec) { args -> handler(runCatching { JSONObject(args.ifBlank { "{}" }) }.getOrDefault(JSONObject())) }
        }
        reg("ha.toggle_entity") { o ->
            val id = o.optString("entity_id").trim()
            if (id.isEmpty()) Result.failure(IllegalArgumentException("Missing entity_id")) else actionHost.toggleHaEntity(id)
        }
        reg("ha.activate_scene") { o ->
            val id = o.optString("scene_id").trim()
            if (id.isEmpty()) Result.failure(IllegalArgumentException("Missing scene_id")) else actionHost.activateHaScene(id)
        }
        reg("ha.get_status") { actionHost.haGetStatus() }
        reg("ha.set_climate") { o ->
            val id = o.optString("entity_id").trim()
            val temp = o.optDouble("temperature_c", Double.NaN)
            if (id.isEmpty() || temp.isNaN()) Result.failure(IllegalArgumentException("Missing entity_id or temperature_c"))
            else actionHost.haSetClimate(id, temp)
        }
        reg("routine.execute") { o ->
            val id = o.optString("routine_id").trim()
            if (id.isEmpty()) Result.failure(IllegalArgumentException("Missing routine_id")) else actionHost.executeRoutine(id)
        }
        reg("media.control") { o -> actionHost.mediaControl(o.optString("action", "play_pause").trim()) }
        reg("media.search") { o -> actionHost.mediaSearch(o.optString("query").trim()) }
        reg("jellyfin.play_pick") { o -> actionHost.jellyfinPlayPick(o.optString("query").trim()) }
        reg("tv.remote_action") { o -> actionHost.tvRemoteAction(o.optString("action", "open").trim()) }
        reg("hermes.ask_assistant") { o -> actionHost.askHermes(o.optString("prompt").trim()) }
        reg("wellbeing.manage") { o -> actionHost.manageWellbeing(o.optString("action", "status").trim(), o.optInt("minutes", 5)) }
        reg("dns.toggle_private_dns") { o -> actionHost.togglePrivateDns(o.optString("mode", "toggle").trim()) }
        reg("launcher.open_surface") { o -> actionHost.openSurface(o.optString("surface", "settings").trim()) }
        reg("launcher.search_apps") { o -> actionHost.searchApps(o.optString("query").trim()) }
        reg("nexscore.open") { o ->
            val tab = o.optString("tab").trim()
            actionHost.openSurface(if (tab.isNotBlank()) "nexscore?tab=$tab" else "nexscore")
        }
        reg("nexscore.start_game") { o ->
            val gameId = o.optString("game_id").trim()
            val roomCode = o.optString("room_code").trim()
            if (gameId.isEmpty()) Result.failure(IllegalArgumentException("Missing game_id"))
            else actionHost.startNexScoreGame(gameId, roomCode)
        }
        reg("nexscore.resume_game") { actionHost.openSurface("nexscore?resume=1") }
        reg("nexscore.get_career") { actionHost.getNexScoreCareer() }
    }

    suspend fun executeFunction(
        functionId: String,
        argsJson: String = "{}",
        confirmed: Boolean = false,
    ): Result<String> {
        val spec = registry.get(functionId)
            ?: return Result.failure(NoSuchElementException("Unknown AppFunction: $functionId"))
        if ((spec.riskLevel == ToolRiskLevel.MEDIUM || spec.riskLevel == ToolRiskLevel.HIGH) && !confirmed) {
            return Result.failure(SecurityException("confirmation_required:$functionId"))
        }
        return registry.execute(functionId, argsJson, confirmed)
    }

    fun capabilityManifestJson(): String =
        registry.toCapabilityManifestJson(namespace = "smarthome_launcher", version = "12.0.0")

    fun setLocusContext(activity: Activity?, tag: String, extras: Bundle? = null) {
        FaserfAppFunctionsRegistry.setLocusContext(activity, tag, extras)
    }

    fun openAndroidAutomationSettings(context: Context): Boolean {
        val detailsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(detailsIntent) }.isSuccess
    }

    fun publishDynamicShortcuts(context: Context) {
        val shortcuts = defaultFunctions.take(4).map { fn ->
            ShortcutInfoCompat.Builder(context, fn.id)
                .setShortLabel(fn.title)
                .setLongLabel(fn.description)
                .setIcon(IconCompat.createWithResource(context, android.R.drawable.ic_menu_compass))
                .setIntent(Intent(Intent.ACTION_VIEW, Uri.parse(fn.deepLinkUri)).setPackage(context.packageName))
                .build()
        }
        runCatching { ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts) }
        defaultToolSpecs.forEach { spec ->
            val launchIntent = Intent(Intent.ACTION_VIEW, Uri.parse(LauncherAppTasksCatalog.deepLinkForTool(spec.id)))
                .setPackage(context.packageName)
            FaserfAppFunctionsRegistry.publishLocusShortcut(context, spec, launchIntent)
        }
    }
}

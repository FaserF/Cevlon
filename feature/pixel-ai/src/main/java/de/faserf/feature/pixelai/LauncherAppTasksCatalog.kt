// SPDX-License-Identifier: MIT
package de.faserf.feature.pixelai

import de.faserf.pixelai.FaserfAgentToolSpec
import de.faserf.pixelai.ToolRiskLevel

data class LauncherAppFunction(
    val id: String,
    val title: String,
    val deepLinkUri: String,
    val description: String,
)

/**
 * Host callbacks executed by [LauncherAppFunctionsBridge.registry] tools without creating a
 * dependency cycle back into `:app`.
 */
interface LauncherAppFunctionHost {
    suspend fun toggleHaEntity(entityId: String): Result<String>
    suspend fun activateHaScene(sceneId: String): Result<String>
    suspend fun executeRoutine(routineId: String): Result<String>
    suspend fun mediaControl(action: String): Result<String>
    suspend fun mediaSearch(query: String): Result<String>
    suspend fun tvRemoteAction(action: String): Result<String>

    suspend fun haGetStatus(): Result<String> = Result.success("""{"status":"unavailable"}""")
    suspend fun haSetClimate(entityId: String, temperatureC: Double): Result<String> =
        Result.failure(UnsupportedOperationException("Climate control not bound"))
    suspend fun jellyfinPlayPick(query: String): Result<String> = mediaSearch(query)
    suspend fun askHermes(prompt: String): Result<String> = openSurface("hermes")
    suspend fun manageWellbeing(action: String, minutes: Int): Result<String> =
        Result.success("wellbeing:$action:$minutes")
    suspend fun togglePrivateDns(mode: String): Result<String> = openSurface("private_dns")
    suspend fun openSurface(surface: String): Result<String> = Result.success("surface:$surface")
    suspend fun searchApps(query: String): Result<String> = openSurface("search")
    suspend fun startNexScoreGame(gameId: String, roomCode: String = ""): Result<String> =
        openSurface("nexscore?game=$gameId" + if (roomCode.isNotBlank()) "&room=$roomCode" else "")
    suspend fun getNexScoreCareer(): Result<String> = openSurface("nexscore?tab=career")
}

internal object LauncherAppTasksCatalog {
    val defaultFunctions: List<LauncherAppFunction> = listOf(
        LauncherAppFunction("run_routine", "Routine starten", "faserf-app://routines", "Opens Routine Studio and runs tasks"),
        LauncherAppFunction("tv_remote", "TV Remote", "faserf-app://tv_remote", "Controls Android TV over the local network"),
        LauncherAppFunction("private_dns", "Private DNS", "faserf-app://private_dns", "Toggles ShieldDNS / Private DNS protection"),
        LauncherAppFunction("media_hub", "Media Hub", "faserf-app://music", "Opens Music, IPTV, and Streaming Hub"),
        LauncherAppFunction("smarthome", "Smart Home", "faserf-app://settings", "Opens Home Assistant controls and devices"),
        LauncherAppFunction("hermes_ai", "Hermes AI", "faserf-app://hermes", "Opens Jarvis / Hermes AI assistant"),
        LauncherAppFunction("nexscore_games", "NexScore Games", "faserf-app://nexscore", "Opens NexScore Super-App, boards, couch rooms & career"),
    )

    val defaultToolSpecs: List<FaserfAgentToolSpec> = listOf(
        FaserfAgentToolSpec(
            id = "ha.toggle_entity",
            title = "Toggle Smart Home Entity",
            description = "Toggles a Home Assistant light, switch, cover, or script entity.",
            parametersSchemaJson = """{"type":"object","properties":{"entity_id":{"type":"string"}},"required":["entity_id"]}""",
            riskLevel = ToolRiskLevel.LOW,
            haDomain = "homeassistant",
            haService = "toggle",
            locusTag = "locus:smarthome",
        ),
        FaserfAgentToolSpec(
            id = "ha.activate_scene",
            title = "Activate Scene",
            description = "Activates a Home Assistant scene by entity id.",
            parametersSchemaJson = """{"type":"object","properties":{"scene_id":{"type":"string"}},"required":["scene_id"]}""",
            riskLevel = ToolRiskLevel.LOW,
            haDomain = "scene",
            haService = "turn_on",
            locusTag = "locus:smarthome",
        ),
        FaserfAgentToolSpec(
            id = "ha.get_status",
            title = "Get Smart Home Status",
            description = "Returns a compact summary of active lights, climate, and entities.",
            parametersSchemaJson = """{"type":"object","properties":{}}""",
            riskLevel = ToolRiskLevel.LOW,
            locusTag = "locus:smarthome",
        ),
        FaserfAgentToolSpec(
            id = "ha.set_climate",
            title = "Set Thermostat Temperature",
            description = "Sets target temperature (°C) on a Home Assistant climate entity.",
            parametersSchemaJson = """{"type":"object","properties":{"entity_id":{"type":"string"},"temperature_c":{"type":"number"}},"required":["entity_id","temperature_c"]}""",
            riskLevel = ToolRiskLevel.MEDIUM,
            haDomain = "climate",
            haService = "set_temperature",
            locusTag = "locus:smarthome",
        ),
        FaserfAgentToolSpec(
            id = "routine.execute",
            title = "Run Automation Routine",
            description = "Executes a configured SmartHome Launcher automation routine.",
            parametersSchemaJson = """{"type":"object","properties":{"routine_id":{"type":"string"}},"required":["routine_id"]}""",
            riskLevel = ToolRiskLevel.MEDIUM,
            locusTag = "locus:routines",
        ),
        FaserfAgentToolSpec(
            id = "media.control",
            title = "Control Media Playback",
            description = "Controls playback: play, pause, play_pause, next, or prev.",
            parametersSchemaJson = """{"type":"object","properties":{"action":{"type":"string"}},"required":["action"]}""",
            riskLevel = ToolRiskLevel.LOW,
            locusTag = "locus:media",
        ),
        FaserfAgentToolSpec(
            id = "media.search",
            title = "Search Media",
            description = "Opens Media Hub search for the requested movie, series, or song.",
            parametersSchemaJson = """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}""",
            riskLevel = ToolRiskLevel.LOW,
            locusTag = "locus:media",
        ),
        FaserfAgentToolSpec(
            id = "jellyfin.play_pick",
            title = "Play Jellyfin Pick",
            description = "Searches or opens a Jellyfin movie/series pick in Media Hub.",
            parametersSchemaJson = """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}""",
            riskLevel = ToolRiskLevel.LOW,
            locusTag = "locus:media",
        ),
        FaserfAgentToolSpec(
            id = "tv.remote_action",
            title = "TV Remote Action",
            description = "Opens the TV remote surface or sends a named remote command.",
            parametersSchemaJson = """{"type":"object","properties":{"action":{"type":"string"}},"required":["action"]}""",
            riskLevel = ToolRiskLevel.LOW,
            locusTag = "locus:tv_remote",
        ),
        FaserfAgentToolSpec(
            id = "hermes.ask_assistant",
            title = "Ask Hermes AI",
            description = "Sends a prompt to Hermes / Jarvis or opens the assistant view.",
            parametersSchemaJson = """{"type":"object","properties":{"prompt":{"type":"string"}},"required":["prompt"]}""",
            riskLevel = ToolRiskLevel.LOW,
            locusTag = "locus:hermes",
        ),
        FaserfAgentToolSpec(
            id = "wellbeing.manage",
            title = "Manage Eye Care & Wellbeing",
            description = "Acknowledges or snoozes a wellbeing break reminder (ack, snooze, status).",
            parametersSchemaJson = """{"type":"object","properties":{"action":{"type":"string"},"minutes":{"type":"integer"}},"required":["action"]}""",
            riskLevel = ToolRiskLevel.LOW,
            locusTag = "locus:wellbeing",
        ),
        FaserfAgentToolSpec(
            id = "dns.toggle_private_dns",
            title = "Toggle Private DNS / ShieldDNS",
            description = "Opens or switches Private DNS / ShieldDNS protection mode.",
            parametersSchemaJson = """{"type":"object","properties":{"mode":{"type":"string"}}}""",
            riskLevel = ToolRiskLevel.HIGH,
            locusTag = "locus:security",
        ),
        FaserfAgentToolSpec(
            id = "launcher.open_surface",
            title = "Open Launcher Surface",
            description = "Opens a named surface: settings, routines, music, cinema, video, hermes, tv_remote.",
            parametersSchemaJson = """{"type":"object","properties":{"surface":{"type":"string"}},"required":["surface"]}""",
            riskLevel = ToolRiskLevel.LOW,
            locusTag = "locus:home",
        ),
        FaserfAgentToolSpec(
            id = "launcher.search_apps",
            title = "Search Apps & Home",
            description = "Opens universal launcher search prefilled with a query.",
            parametersSchemaJson = """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}""",
            riskLevel = ToolRiskLevel.LOW,
            locusTag = "locus:home",
        ),
        FaserfAgentToolSpec(
            id = "nexscore.open",
            title = "Open NexScore Gaming Super-App",
            description = "Opens NexScore (home, arcade, couch, discover, career, rankings).",
            parametersSchemaJson = """{"type":"object","properties":{"tab":{"type":"string"}}}""",
            riskLevel = ToolRiskLevel.LOW,
            locusTag = "locus:games",
        ),
        FaserfAgentToolSpec(
            id = "nexscore.start_game",
            title = "Start NexScore Game or Board",
            description = "Launches one of the 29 NexScore games or joins a 5-char Couch room.",
            parametersSchemaJson = """{"type":"object","properties":{"game_id":{"type":"string"},"room_code":{"type":"string"}},"required":["game_id"]}""",
            riskLevel = ToolRiskLevel.LOW,
            locusTag = "locus:games",
        ),
        FaserfAgentToolSpec(
            id = "nexscore.resume_game",
            title = "Resume Active NexScore Match",
            description = "Resumes the latest saved NexScore scoreboard, board, card game, or Sudoku.",
            parametersSchemaJson = """{"type":"object","properties":{}}""",
            riskLevel = ToolRiskLevel.LOW,
            locusTag = "locus:games",
        ),
        FaserfAgentToolSpec(
            id = "nexscore.get_career",
            title = "Get Gaming Career Summary",
            description = "Opens NexScore Career & returns level, XP, Elo, streak, and daily quests.",
            parametersSchemaJson = """{"type":"object","properties":{}}""",
            riskLevel = ToolRiskLevel.LOW,
            locusTag = "locus:games",
        ),
    )

    fun deepLinkForTool(toolId: String): String = when (toolId) {
        "routine.execute" -> "faserf-app://routines"
        "tv.remote_action" -> "faserf-app://tv_remote"
        "media.control", "media.search" -> "faserf-app://music"
        "jellyfin.play_pick" -> "faserf-app://cinema"
        "hermes.ask_assistant" -> "faserf-app://hermes"
        "dns.toggle_private_dns" -> "faserf-app://private_dns"
        "nexscore.open", "nexscore.resume_game" -> "faserf-app://nexscore"
        "nexscore.start_game" -> "faserf-app://nexscore?tab=arcade"
        "nexscore.get_career" -> "faserf-app://nexscore?tab=career"
        else -> "faserf-app://settings"
    }
}

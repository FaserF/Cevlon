// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.control

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import app.flick.tv.BuildConfig
import de.faserf.common.FaserfLocaleManager
import app.flick.tv.FlickApplication
import app.flick.tv.backup.AutoBackupScheduler
import app.flick.tv.backup.AutoBackupWorker
import app.flick.tv.backup.UnifiedLauncherConfigAdapter
import app.flick.tv.home.SetupStep
import app.flick.tv.home.parseSetupStep
import app.flick.tv.themes.ThemeCatalog
import app.flick.tv.updates.LauncherAutoUpdatePolicy
import app.flick.tv.updates.LauncherNotifyMode
import app.flick.tv.updates.LauncherOtaSettings
import de.faserf.cinema.state.CinemaSettingsStore
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.common.SettingParser
import de.faserf.common.SettingSpec
import de.faserf.common.SettingType
import de.faserf.configbackup.ConfigSection
import de.faserf.configbackup.ImportMode
import de.faserf.configbackup.LauncherConfigBundle
import de.faserf.feature.privatedns.PrivateDnsTileController
import de.faserf.feature.privatedns.PrivateDnsTileMode
import de.faserf.hamqtt.ButtonMapperStore
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.NotificationHideRule
import de.faserf.hamqtt.NotificationHideStrategy
import de.faserf.hamqtt.NotificationHiderStore
import de.faserf.hamqtt.NotificationMatchMode
import de.faserf.hamqtt.phonelink.PhoneLinkConfigStore
import de.faserf.hermesjarvis.HermesTvDreamConfig
import de.faserf.hermesjarvis.tiles.AodTileHelper
import de.faserf.plugin.PluginPlatform
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdatePreferencesStore
import java.io.File
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * Full-parity ADB bridge for extended stores (OTA, Dream, Cinema/MPV, Phone Link,
 * Private DNS, Appearance, Profiles, Locale, Theme) and management actions
 * (Plugins, Notification Hider, Button Mapper, AOD, Eye Care, Setup Wizard, Backup).
 */
internal object AndroidExtendedStoresBridge {
    private const val PREFS_DREAM = "faserf_tv_dream_prefs"
    private const val PREFS_APPEARANCE = "faserf_control_appearance_prefs"

    val SPECS: List<SettingSpec> = listOf(
        // OTA
        SettingSpec("ota_channel", SettingType.Enum, "stable", enumValues = listOf("stable", "beta", "dev"), description = "Launcher OTA update channel", store = "ota"),
        SettingSpec("ota_check_interval_hours", SettingType.Int, "24", 4.0, 168.0, description = "OTA check cadence in hours", store = "ota"),
        SettingSpec("ota_auto_update_policy", SettingType.Enum, "check_notify", enumValues = listOf("check_notify", "background_download", "auto_install"), description = "Auto-update policy", store = "ota"),
        SettingSpec("ota_silent_install", SettingType.Bool, "true", description = "Enable silent OTA install", store = "ota"),
        SettingSpec("ota_notify_mode", SettingType.Enum, "os_and_badge", enumValues = listOf("os_and_badge", "in_app_only", "silent"), description = "OTA notification mode", store = "ota"),
        SettingSpec("ota_defer_during_playback", SettingType.Bool, "true", description = "Defer OTA install during media playback", store = "ota"),
        // Dream / Screensaver
        SettingSpec("dream_ken_burns", SettingType.Bool, "true", description = "Screensaver Ken Burns pan/zoom", store = "dream"),
        SettingSpec("dream_oled_shift", SettingType.Bool, "true", description = "Screensaver OLED pixel shift", store = "dream"),
        SettingSpec("dream_layout_mode", SettingType.String, "unified", description = "Screensaver layout mode", store = "dream"),
        SettingSpec("dream_reddit_subs", SettingType.String, "EarthPorn+SpacePorn+CityPorn+MinimalWallpaper", description = "Screensaver subreddit sources", store = "dream"),
        SettingSpec("dream_show_weather", SettingType.Bool, "true", description = "Show weather on screensaver", store = "dream"),
        SettingSpec("dream_show_smarthome", SettingType.Bool, "true", description = "Show smart home on screensaver", store = "dream"),
        SettingSpec("dream_show_agents", SettingType.Bool, "false", description = "Show AI agents on screensaver", store = "dream"),
        SettingSpec("dream_show_media", SettingType.Bool, "true", description = "Show media on screensaver", store = "dream"),
        SettingSpec("dream_show_calendar", SettingType.Bool, "true", description = "Show calendar on screensaver", store = "dream"),
        SettingSpec("dream_show_timers", SettingType.Bool, "true", description = "Show timers on screensaver", store = "dream"),
        SettingSpec("dream_show_alerts", SettingType.Bool, "true", description = "Show alerts on screensaver", store = "dream"),
        SettingSpec("dream_show_transit", SettingType.Bool, "true", description = "Show transit on screensaver", store = "dream"),
        SettingSpec("dream_show_news", SettingType.Bool, "false", description = "Show news on screensaver", store = "dream"),
        SettingSpec("dream_show_seconds", SettingType.Bool, "false", description = "Show clock seconds on screensaver", store = "dream"),
        SettingSpec("dream_energy_saver", SettingType.Bool, "true", description = "Enable screensaver energy saver", store = "dream"),
        SettingSpec("dream_calendar_lookahead_hours", SettingType.Int, "48", 12.0, 168.0, description = "Calendar lookahead hours on screensaver", store = "dream"),
        // Cinema / MPV
        SettingSpec("cinema_dolby_vision_enabled", SettingType.Bool, "true", description = "Enable Dolby Vision playback", store = "cinema"),
        SettingSpec("cinema_hdr_to_sdr", SettingType.Bool, "true", description = "Enable HDR-to-SDR tone mapping", store = "cinema"),
        SettingSpec("cinema_match_frame_rate", SettingType.Bool, "true", description = "Auto-match display frame rate", store = "cinema"),
        SettingSpec("cinema_match_resolution", SettingType.Bool, "false", description = "Match display resolution", store = "cinema"),
        SettingSpec("cinema_audio_passthrough", SettingType.Bool, "true", description = "Enable audio passthrough", store = "cinema"),
        SettingSpec("cinema_max_volume", SettingType.Int, "150", 100.0, 200.0, description = "Cinema max volume percent", store = "cinema"),
        SettingSpec("cinema_subtitle_scale", SettingType.Float, "1.0", 0.25, 1.0, description = "Cinema subtitle render scale", store = "cinema"),
        SettingSpec("cinema_shader_preset", SettingType.Enum, "NONE", enumValues = listOf("NONE", "ANIME4K_FAST", "ANIME4K_HQ", "ARTCNN_C4F16", "NVSCALER"), description = "MPV shader preset", store = "cinema"),
        SettingSpec("cinema_ambient_lighting", SettingType.Bool, "false", description = "Enable cinema ambient lighting", store = "cinema"),
        SettingSpec("cinema_debug_logging", SettingType.Bool, "false", description = "Enable cinema debug logging", store = "cinema"),
        SettingSpec("cinema_trailer_backend", SettingType.String, "auto", description = "Trailer backend override", store = "cinema"),
        // Phone Link
        SettingSpec("phone_link_enabled", SettingType.Bool, "false", description = "Enable Phone Link service", store = "phone_link"),
        SettingSpec("phone_link_auto_clipboard", SettingType.Bool, "false", description = "Auto-sync clipboard via Phone Link", store = "phone_link"),
        SettingSpec("phone_link_hub_url", SettingType.String, "", description = "Phone Link Hub URL", store = "phone_link"),
        // Private DNS
        SettingSpec("pdns_tile_mode", SettingType.Enum, "OFF_ON", enumValues = listOf("OFF_ON", "OFF_ON_AUTO", "CYCLE_ALL"), description = "Private DNS quick tile cycle mode", store = "private_dns"),
        // Appearance / Locale / Profiles
        SettingSpec("selected_theme_id", SettingType.String, "midnight", description = "Selected launcher appearance theme id", store = "appearance"),
        SettingSpec("active_profile_id", SettingType.String, "home", description = "Active launcher profile id", store = "appearance"),
        SettingSpec("language", SettingType.Enum, "system", enumValues = listOf("system", "en", "de"), description = "Persisted app locale mode", store = "appearance"),
        SettingSpec("theme", SettingType.Enum, "dark", enumValues = listOf("dark", "light", "system"), description = "Persisted app night mode", store = "appearance"),
    )

    private val byKey = SPECS.associateBy { it.key }
    fun specFor(key: String): SettingSpec? = byKey[key.trim()]
    fun handlesKey(key: String): Boolean = specFor(key) != null

    fun listSpecsWithValues(context: Context, app: FlickApplication): JSONArray = JSONArray().apply {
        for (spec in SPECS) put(spec.toJson(getSetting(context, app, spec.key)))
    }

    fun getSetting(context: Context, app: FlickApplication, key: String): Any? {
        val k = key.trim()
        val ota by lazy { LauncherOtaSettings(context) }
        val dreamSp by lazy { context.getSharedPreferences(PREFS_DREAM, Context.MODE_PRIVATE) }
        val cinema by lazy { CinemaSettingsStore(context) }
        val phoneLink by lazy { PhoneLinkConfigStore(context) }
        return when (k) {
            "ota_channel" -> ota.channel.wire
            "ota_check_interval_hours" -> ota.checkIntervalHours
            "ota_auto_update_policy" -> ota.autoUpdatePolicy.wire
            "ota_silent_install" -> ota.silentInstallEnabled
            "ota_notify_mode" -> ota.notifyMode.wire
            "ota_defer_during_playback" -> ota.deferDuringPlayback
            "dream_ken_burns" -> dreamSp.getBoolean("screensaver_ken_burns", true)
            "dream_oled_shift" -> dreamSp.getBoolean("screensaver_oled_shift", true)
            "dream_layout_mode" -> dreamSp.getString("screensaver_layout_mode", "unified").orEmpty()
            "dream_reddit_subs" -> dreamSp.getString("screensaver_reddit_subs", "").orEmpty()
            "dream_show_weather" -> dreamSp.getBoolean("screensaver_show_weather", true)
            "dream_show_smarthome" -> dreamSp.getBoolean("screensaver_show_smarthome", true)
            "dream_show_agents" -> dreamSp.getBoolean("screensaver_show_agents", false)
            "dream_show_media" -> dreamSp.getBoolean("screensaver_show_media", true)
            "dream_show_calendar" -> dreamSp.getBoolean("screensaver_show_calendar", true)
            "dream_show_timers" -> dreamSp.getBoolean("screensaver_show_timers", true)
            "dream_show_alerts" -> dreamSp.getBoolean("screensaver_show_smarthome_alerts", true)
            "dream_show_transit" -> dreamSp.getBoolean("screensaver_show_transit", true)
            "dream_show_news" -> dreamSp.getBoolean("screensaver_show_news", false)
            "dream_show_seconds" -> dreamSp.getBoolean("screensaver_show_seconds", false)
            "dream_energy_saver" -> dreamSp.getBoolean("screensaver_energy_saver", true)
            "dream_calendar_lookahead_hours" -> dreamSp.getInt("screensaver_calendar_lookahead_hours", 48)
            "cinema_dolby_vision_enabled" -> cinema.current.dolbyVisionEnabled
            "cinema_hdr_to_sdr" -> cinema.current.hdrToSdrToneMapping
            "cinema_match_frame_rate" -> cinema.current.autoFrameRate
            "cinema_match_resolution" -> cinema.current.matchDisplayResolution
            "cinema_audio_passthrough" -> cinema.current.audioPassthroughEnabled
            "cinema_max_volume" -> cinema.current.maxVolumePercent
            "cinema_subtitle_scale" -> cinema.current.subtitleRenderScale
            "cinema_shader_preset" -> cinema.current.shaderPreset.name
            "cinema_ambient_lighting" -> cinema.ambientLightingEnabled.value
            "cinema_debug_logging" -> cinema.debugLoggingEnabled.value
            "cinema_trailer_backend" -> cinema.trailerBackendOverride.value
            "phone_link_enabled" -> phoneLink.enabled
            "phone_link_auto_clipboard" -> phoneLink.autoClipboard
            "phone_link_hub_url" -> phoneLink.hubUrl
            "pdns_tile_mode" -> PrivateDnsTileController.create(context).tileMode().name
            "selected_theme_id" -> app.runtime.store.state.value.appearance.selectedThemeId
            "active_profile_id" -> app.runtime.store.state.value.activeProfileId
            "language" -> FaserfLocaleManager.normalizeMode(app.ecosystem.configStore.current.appLanguage)
            "theme" -> context.getSharedPreferences(PREFS_APPEARANCE, Context.MODE_PRIVATE).getString("theme_mode", "dark") ?: "dark"
            else -> null
        }
    }

    fun setSetting(context: Context, app: FlickApplication, key: String, rawValue: String): Result<Any?> = runCatching {
        val spec = specFor(key) ?: throw IllegalArgumentException("Unknown extended setting '$key'")
        SettingParser.parse(spec, rawValue).getOrThrow()
        val k = spec.key
        val boolVal = rawValue.equals("true", true) || rawValue == "1"
        val dreamSp = context.getSharedPreferences(PREFS_DREAM, Context.MODE_PRIVATE)
        when (k) {
            "ota_channel" -> LauncherOtaSettings(context).setChannel(UpdateChannel.fromWire(rawValue))
            "ota_check_interval_hours" -> LauncherOtaSettings(context).checkIntervalHours = rawValue.toInt()
            "ota_auto_update_policy" -> LauncherOtaSettings(context).autoUpdatePolicy = LauncherAutoUpdatePolicy.fromWire(rawValue)
            "ota_silent_install" -> LauncherOtaSettings(context).silentInstallEnabled = boolVal
            "ota_notify_mode" -> LauncherOtaSettings(context).notifyMode = LauncherNotifyMode.fromWire(rawValue)
            "ota_defer_during_playback" -> LauncherOtaSettings(context).deferDuringPlayback = boolVal
            "dream_ken_burns" -> dreamSp.edit().putBoolean("screensaver_ken_burns", boolVal).apply()
            "dream_oled_shift" -> dreamSp.edit().putBoolean("screensaver_oled_shift", boolVal).apply()
            "dream_layout_mode" -> dreamSp.edit().putString("screensaver_layout_mode", rawValue.trim()).apply()
            "dream_reddit_subs" -> dreamSp.edit().putString("screensaver_reddit_subs", rawValue.trim()).apply()
            "dream_show_weather" -> dreamSp.edit().putBoolean("screensaver_show_weather", boolVal).apply()
            "dream_show_smarthome" -> dreamSp.edit().putBoolean("screensaver_show_smarthome", boolVal).apply()
            "dream_show_agents" -> dreamSp.edit().putBoolean("screensaver_show_agents", boolVal).apply()
            "dream_show_media" -> dreamSp.edit().putBoolean("screensaver_show_media", boolVal).apply()
            "dream_show_calendar" -> dreamSp.edit().putBoolean("screensaver_show_calendar", boolVal).apply()
            "dream_show_timers" -> dreamSp.edit().putBoolean("screensaver_show_timers", boolVal).apply()
            "dream_show_alerts" -> dreamSp.edit().putBoolean("screensaver_show_smarthome_alerts", boolVal).apply()
            "dream_show_transit" -> dreamSp.edit().putBoolean("screensaver_show_transit", boolVal).apply()
            "dream_show_news" -> dreamSp.edit().putBoolean("screensaver_show_news", boolVal).apply()
            "dream_show_seconds" -> dreamSp.edit().putBoolean("screensaver_show_seconds", boolVal).apply()
            "dream_energy_saver" -> dreamSp.edit().putBoolean("screensaver_energy_saver", boolVal).apply()
            "dream_calendar_lookahead_hours" -> dreamSp.edit().putInt("screensaver_calendar_lookahead_hours", rawValue.toInt().coerceIn(12, 168)).apply()
            "cinema_dolby_vision_enabled" -> CinemaSettingsStore(context).update { it.copy(dolbyVisionEnabled = boolVal) }
            "cinema_hdr_to_sdr" -> CinemaSettingsStore(context).update { it.copy(hdrToSdrToneMapping = boolVal) }
            "cinema_match_frame_rate" -> CinemaSettingsStore(context).update { it.copy(autoFrameRate = boolVal) }
            "cinema_match_resolution" -> CinemaSettingsStore(context).update { it.copy(matchDisplayResolution = boolVal) }
            "cinema_audio_passthrough" -> CinemaSettingsStore(context).update { it.copy(audioPassthroughEnabled = boolVal) }
            "cinema_max_volume" -> CinemaSettingsStore(context).update { it.copy(maxVolumePercent = rawValue.toInt().coerceIn(100, 200)) }
            "cinema_subtitle_scale" -> CinemaSettingsStore(context).update { it.copy(subtitleRenderScale = rawValue.toDouble().coerceIn(0.25, 1.0)) }
            "cinema_shader_preset" -> {
                val preset = ShaderPreset.valueOf(rawValue.trim().uppercase())
                CinemaSettingsStore(context).update { it.copy(shaderPreset = preset) }
            }
            "cinema_ambient_lighting" -> CinemaSettingsStore(context).setAmbientLightingEnabled(boolVal)
            "cinema_debug_logging" -> CinemaSettingsStore(context).setDebugLoggingEnabled(boolVal)
            "cinema_trailer_backend" -> CinemaSettingsStore(context).setTrailerBackendOverride(rawValue)
            "phone_link_enabled" -> PhoneLinkConfigStore(context).enabled = boolVal
            "phone_link_auto_clipboard" -> PhoneLinkConfigStore(context).autoClipboard = boolVal
            "phone_link_hub_url" -> PhoneLinkConfigStore(context).hubUrl = rawValue.trim()
            "pdns_tile_mode" -> PrivateDnsTileController.create(context).setTileMode(PrivateDnsTileMode.valueOf(rawValue.trim().uppercase()))
            "selected_theme_id" -> {
                val themeId = rawValue.trim()
                val cur = app.runtime.store.state.value
                val next = ThemeCatalog.select(cur.appearance, themeId)
                app.runtime.scope.launch { app.runtime.store.update { it.copy(appearance = next) } }
            }
            "active_profile_id" -> {
                val profileId = rawValue.trim()
                require(app.runtime.store.state.value.profiles.any { it.id == profileId }) { "Unknown profile '$profileId'" }
                app.runtime.scope.launch { app.runtime.store.update { it.copy(activeProfileId = profileId) } }
            }
            "language" -> {
                val mode = FaserfLocaleManager.normalizeMode(rawValue)
                app.ecosystem.configStore.update { it.copy(appLanguage = mode) }
                Handler(Looper.getMainLooper()).post { FaserfLocaleManager.syncPlatformPerAppLocale(context, mode) }
            }
            "theme" -> {
                val mode = rawValue.trim().lowercase()
                require(mode in setOf("dark", "light", "system")) { "Unsupported theme '$mode'" }
                context.getSharedPreferences(PREFS_APPEARANCE, Context.MODE_PRIVATE).edit().putString("theme_mode", mode).apply()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val uiMode = context.getSystemService(UiModeManager::class.java)
                    val target = when (mode) {
                        "dark" -> UiModeManager.MODE_NIGHT_YES
                        "light" -> UiModeManager.MODE_NIGHT_NO
                        else -> UiModeManager.MODE_NIGHT_AUTO
                    }
                    runCatching { uiMode?.setApplicationNightMode(target) }
                }
            }
            else -> throw IllegalArgumentException("Unhandled extended setting '$k'")
        }
        ControlTelemetryTracker.record("setting_set", "$k=$rawValue")
        getSetting(context, app, k)
    }

    fun resetSetting(context: Context, app: FlickApplication, key: String): Result<Any?> =
        specFor(key)?.let { setSetting(context, app, it.key, it.defaultValue) }
            ?: Result.failure(IllegalArgumentException("Unknown extended setting '$key'"))

    fun storeSnapshot(context: Context, app: FlickApplication, store: String): JSONObject {
        val arr = JSONArray()
        for (spec in SPECS) {
            if (store == "all" || spec.store == store) arr.put(spec.toJson(getSetting(context, app, spec.key)))
        }
        val out = JSONObject().put("ok", true).put("store", store).put("settings", arr)
        if (store == "dream") out.put("intervalSeconds", HermesTvDreamConfig.getSettings(context).intervalSeconds)
        return out
    }

    fun invokeAction(context: Context, app: FlickApplication, id: String, args: JSONObject): JSONObject? {
        val host = app.ecosystem
        return when (id.trim().lowercase()) {
            "plugins.list" -> pluginsListJson(app)
            "plugins.set_enabled" -> {
                val slug = args.optString("slug").ifBlank { throw IllegalArgumentException("Missing 'slug'") }
                val ok = host.pluginStoreController.setEnabled(slug, args.optBoolean("enabled", true))
                ControlTelemetryTracker.record("plugin_toggle", "$slug=${args.optBoolean("enabled", true)}")
                JSONObject().put("ok", ok).put("slug", slug)
            }
            "plugins.set_platform_enabled" -> {
                val slug = args.optString("slug").ifBlank { throw IllegalArgumentException("Missing 'slug'") }
                val platform = PluginPlatform.valueOf(args.optString("platform", "ANDROID_PHONE").uppercase())
                val ok = host.pluginStoreController.setPlatformEnabled(slug, platform, args.optBoolean("enabled", true))
                JSONObject().put("ok", ok).put("slug", slug).put("platform", platform.name)
            }
            "plugins.configure" -> {
                val slug = args.optString("slug").ifBlank { throw IllegalArgumentException("Missing 'slug'") }
                val optsObj = args.optJSONObject("options") ?: JSONObject()
                val opts = buildMap<String, Any?> { optsObj.keys().forEach { put(it, optsObj.opt(it)) } }
                val ok = host.pluginStoreController.savePluginConfig(slug, opts)
                JSONObject().put("ok", ok).put("slug", slug)
            }
            "plugins.reset" -> {
                val slug = args.optString("slug").ifBlank { throw IllegalArgumentException("Missing 'slug'") }
                JSONObject().put("ok", host.pluginStoreController.resetPluginToDefaults(slug, args.optBoolean("clearSecrets", false))).put("slug", slug)
            }
            "plugins.uninstall" -> {
                val slug = args.optString("slug").ifBlank { throw IllegalArgumentException("Missing 'slug'") }
                val res = host.pluginStoreController.uninstallPlugin(slug)
                JSONObject().put("ok", res.isSuccess).put("slug", slug).put("error", res.exceptionOrNull()?.message ?: JSONObject.NULL)
            }
            "notif_hide.list" -> {
                val rules = JSONArray()
                NotificationHiderStore.get(context).loadRules().forEach { r ->
                    rules.put(JSONObject().put("id", r.id).put("label", r.label).put("pkg", r.packageName).put("enabled", r.enabled).put("blockedCount", r.blockedCount))
                }
                JSONObject().put("ok", true).put("listenerConnected", LauncherNotificationListenerService.instance != null).put("rules", rules)
            }
            "notif_hide.add" -> {
                val ruleId = args.optString("id").ifBlank { "adb_${System.currentTimeMillis()}" }
                val mode = runCatching { NotificationMatchMode.valueOf(args.optString("mode", "CONTAINS").uppercase()) }.getOrDefault(NotificationMatchMode.CONTAINS)
                val strategy = runCatching { NotificationHideStrategy.valueOf(args.optString("strategy", "AUTO").uppercase()) }.getOrDefault(NotificationHideStrategy.AUTO)
                NotificationHiderStore.get(context).upsertRule(
                    NotificationHideRule(
                        id = ruleId,
                        label = args.optString("label").ifBlank { args.optString("pkg") },
                        packageName = args.optString("pkg"),
                        titlePattern = args.optString("title"),
                        textPattern = args.optString("text"),
                        channelId = args.optString("channel"),
                        matchMode = mode,
                        strategy = strategy,
                        enabled = true,
                    ),
                )
                JSONObject().put("ok", true).put("id", ruleId).put("swept", LauncherNotificationListenerService.sweepHiddenNotifications())
            }
            "notif_hide.remove" -> {
                val ruleId = args.optString("id")
                NotificationHiderStore.get(context).removeRule(ruleId)
                JSONObject().put("ok", true).put("removed", ruleId)
            }
            "notif_hide.sweep" -> JSONObject().put("ok", true).put("swept", LauncherNotificationListenerService.sweepHiddenNotifications())
            "button_mapper.status" -> {
                val cfg = ButtonMapperStore.load(context)
                JSONObject().put("ok", true).put("enabled", cfg.enabled).put("ruleCount", cfg.rules.size)
            }
            "button_mapper.set_enabled" -> {
                val cfg = ButtonMapperStore.setEnabled(context, args.optBoolean("enabled", true))
                JSONObject().put("ok", true).put("enabled", cfg.enabled)
            }
            "button_mapper.reset" -> {
                val cfg = ButtonMapperStore.applyPreset(context, args.optString("preset", "clear"), args.optBoolean("enabled", false))
                JSONObject().put("ok", true).put("enabled", cfg.enabled).put("ruleCount", cfg.rules.size)
            }
            "pdns.toggle" -> {
                val ctrl = PrivateDnsTileController.create(context)
                val res = ctrl.toggleNext()
                val st = ctrl.currentState()
                JSONObject().put("ok", true).put("result", res::class.java.simpleName).put("mode", st.mode.settingValue).put("hostname", st.hostname)
            }
            "pdns.set_tile_mode" -> {
                val mode = PrivateDnsTileMode.valueOf(args.optString("mode", "OFF_ON").uppercase())
                PrivateDnsTileController.create(context).setTileMode(mode)
                JSONObject().put("ok", true).put("tileMode", mode.name)
            }
            "aod.toggle" -> {
                val res = AodTileHelper.toggle(context)
                JSONObject().put("ok", res.isSuccess).put("enabled", res.getOrDefault(AodTileHelper.readEnabled(context)))
            }
            "eye_care.status" -> host.eyeCare.statusJson().put("ok", true)
            "eye_care.test_break" -> { host.eyeCare.triggerTestBreakReminder(); JSONObject().put("ok", true) }
            "eye_care.cinema_pause" -> JSONObject().put("ok", true).put("cinemaPaused", host.eyeCare.toggleCinemaPause2h())
            "snooze.list" -> host.eyeCare.snoozeLedger.toJson().put("ok", true)
            "snooze.clear" -> {
                val topic = args.optString("topic")
                if (topic.isBlank()) host.eyeCare.clearAllSnoozes() else host.eyeCare.clearSnooze(topic)
                JSONObject().put("ok", true).put("cleared", topic.ifBlank { "all" })
            }
            "profiles.list" -> {
                val cur = app.runtime.store.state.value
                val arr = JSONArray().apply { cur.profiles.forEach { put(JSONObject().put("id", it.id).put("name", it.name)) } }
                JSONObject().put("ok", true).put("activeProfileId", cur.activeProfileId).put("profiles", arr)
            }
            "profiles.select" -> {
                val idArg = args.optString("id").ifBlank { throw IllegalArgumentException("Missing 'id'") }
                require(app.runtime.store.state.value.profiles.any { it.id == idArg }) { "Unknown profile '$idArg'" }
                app.runtime.scope.launch { app.runtime.store.update { it.copy(activeProfileId = idArg) } }
                JSONObject().put("ok", true).put("activeProfileId", idArg)
            }
            "setup.status" -> JSONObject().put("ok", true).put("setupCompleted", host.configStore.current.setupCompleted)
                .put("sessionSkipped", host.setupSessionSkipped.value).put("step", host.setupWizardStep.value.name)
            "setup.show" -> { val step = parseSetupStep(args.optString("step")) ?: SetupStep.WELCOME; host.openSetupWizard(step); JSONObject().put("ok", true).put("step", step.name) }
            "setup.step" -> { val step = parseSetupStep(args.optString("step")) ?: throw IllegalArgumentException("Invalid step"); host.setSetupWizardStep(step); JSONObject().put("ok", true).put("step", step.name) }
            "setup.skip" -> {
                val perm = args.optBoolean("permanent", false)
                if (perm) {
                    host.configStore.update { it.copy(setupCompleted = true) }
                    UpdatePreferencesStore(context).recordInstalledVersion(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong(), BuildConfig.BUILD_DATE)
                } else host.skipSetupForSession()
                host.closeOverlay()
                JSONObject().put("ok", true).put("permanent", perm)
            }
            "setup.complete" -> {
                host.configStore.update { it.copy(setupCompleted = true) }
                host.clearSetupSessionSkip()
                host.closeOverlay()
                JSONObject().put("ok", true).put("setupCompleted", true)
            }
            "setup.reset" -> { host.configStore.update { it.copy(setupCompleted = false) }; host.openSetupWizard(SetupStep.WELCOME); JSONObject().put("ok", true).put("setupCompleted", false) }
            "config.export_full" -> runBlocking {
                withTimeoutOrNull(30_000L) {
                    val adapter = UnifiedLauncherConfigAdapter(app)
                    val defaultFile = File(context.getExternalFilesDir(null) ?: context.filesDir, "launcher-export.json")
                    val outPath = args.optString("path").takeIf { it.isNotBlank() }?.let(::File) ?: defaultFile
                    val (doc, bytes) = adapter.exportBytes(false, args.optBoolean("includeSecrets", false), args.optString("passphrase").ifBlank { null }, ConfigSection.parseCsv(args.optString("sections").ifBlank { null }))
                    outPath.parentFile?.mkdirs(); outPath.writeBytes(bytes)
                    JSONObject().put("ok", true).put("path", outPath.absolutePath).put("sha256", doc.meta.contentSha256).put("bytes", bytes.size)
                } ?: JSONObject().put("ok", false).put("error", "export_timeout")
            }
            "config.import_full" -> runBlocking {
                withTimeoutOrNull(30_000L) {
                    val path = args.optString("path").ifBlank { throw IllegalArgumentException("Missing 'path'") }
                    val bundle = LauncherConfigBundle.read(File(path).readBytes())
                    UnifiedLauncherConfigAdapter(app).importDocument(bundle.document, ConfigSection.parseCsv(args.optString("sections").ifBlank { null }), ImportMode.fromWire(args.optString("mode").ifBlank { null }), args.optString("passphrase").ifBlank { null })
                } ?: JSONObject().put("ok", false).put("error", "import_timeout")
            }
            "config.backup_now" -> runBlocking {
                withTimeoutOrNull(30_000L) { AutoBackupWorker.runBackupNow(context, auto = false, force = true) }
                    ?: JSONObject().put("ok", false).put("error", "backup_timeout")
            }
            "config.backup_status" -> JSONObject().put("ok", true)
                .put("autoBackupEnabled", host.configStore.current.autoBackupEnabled)
                .put("lastUploadedAt", AutoBackupScheduler.lastUploadedAt(context))
                .put("lastUploadedSha256", AutoBackupScheduler.lastUploadedSha256(context))
            else -> null
        }
    }

    fun pluginsListJson(app: FlickApplication): JSONObject {
        val ctrl = app.ecosystem.pluginStoreController
        val arr = JSONArray()
        ctrl.registry.list().sortedBy { it.manifest.slug }.forEach { p ->
            val st = ctrl.configStore.load(p.manifest)
            arr.put(JSONObject().put("slug", p.manifest.slug).put("name", p.manifest.name).put("enabled", st.enabled).put("installed", st.installed))
        }
        return JSONObject().put("ok", true).put("count", arr.length()).put("plugins", arr)
    }
}

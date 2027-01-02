// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.vapp

import app.flick.tv.R
import app.flick.tv.VirtualAppHostActivity
import de.faserf.virtualapps.VirtualAppRegistry

/**
 * Single source of truth mapping canonical and legacy virtual/plugin surface IDs to their
 * dedicated standalone Android host Activity stub, label, icon, banner, accent color, and affinity.
 */
object VirtualAppIdentityCatalog {
    data class Entry(
        val canonicalId: String,
        val activityClass: Class<out VirtualAppHostActivity>,
        val label: String,
        val iconRes: Int,
        val bannerRes: Int,
        val accentColorArgb: Int,
        val taskAffinity: String = "app.flick.tv.vapp.$canonicalId",
        val aliases: List<String> = emptyList(),
    )

    val allEntries: List<Entry> = listOf(
        // Core (15)
        Entry(VirtualAppRegistry.CORE_SETTINGS, SettingsVirtualAppActivity::class.java, "Settings", R.drawable.ic_virtual_settings, R.drawable.banner_virtual_settings, 0xFF334155.toInt(), aliases = listOf("central_settings", "launcher_settings")),
        Entry(VirtualAppRegistry.CORE_TV_REMOTE, TvRemoteVirtualAppActivity::class.java, "Remote", R.drawable.ic_virtual_remote, R.drawable.banner_virtual_remote, 0xFF0891B2.toInt(), aliases = listOf("remote", "remote_devices")),
        Entry(VirtualAppRegistry.CORE_MEDIA, MediaVirtualAppActivity::class.java, "Media", R.drawable.ic_virtual_mediahub, R.drawable.banner_virtual_cinema, 0xFF4F46E5.toInt(), aliases = listOf("media_hub", "mediahub", "cinema", "video", "streaming_hub", "streaming-hub", "streaming")),
        Entry(VirtualAppRegistry.CORE_MUSIC, MusicVirtualAppActivity::class.java, "Music", R.drawable.ic_virtual_music, R.drawable.banner_virtual_music, 0xFF059669.toInt()),
        Entry(VirtualAppRegistry.CORE_SHORTS, ShortsVirtualAppActivity::class.java, "Shorts", R.drawable.ic_virtual_shorts, R.drawable.banner_virtual_video, 0xFFE11D48.toInt(), aliases = listOf("shorts_hub", "reels", "short_video")),
        Entry(VirtualAppRegistry.CORE_HERMES, HermesVirtualAppActivity::class.java, "Hermes", R.drawable.ic_virtual_hermes, R.drawable.banner_virtual_hermes, 0xFF2563EB.toInt()),
        Entry(VirtualAppRegistry.CORE_AGENTS, AgentsVirtualAppActivity::class.java, "Antigravity", R.drawable.ic_virtual_agents, R.drawable.banner_virtual_hermes, 0xFF7C3AED.toInt(), aliases = listOf("agy", "agy_headless", "antigravity")),
        Entry(VirtualAppRegistry.CORE_INTEGRATIONS, IntegrationsVirtualAppActivity::class.java, "Plugins", R.drawable.ic_virtual_integrations, R.drawable.banner_virtual_settings, 0xFF0D9488.toInt(), aliases = listOf("plugins", "integrations_hub")),
        Entry(VirtualAppRegistry.CORE_UPDATES, UpdatesVirtualAppActivity::class.java, "Updates", R.drawable.ic_virtual_updates, R.drawable.banner_virtual_settings, 0xFF16A34A.toInt(), aliases = listOf("fleet_updates")),
        Entry(VirtualAppRegistry.CORE_STORE, StoreVirtualAppActivity::class.java, "Store", R.drawable.ic_virtual_store, R.drawable.banner_virtual_settings, 0xFF1D4ED8.toInt(), aliases = listOf("plugin_store", "app_store")),
        Entry(VirtualAppRegistry.CORE_MESSAGING_HUB, MessagingHubVirtualAppActivity::class.java, "Messages", R.drawable.ic_virtual_messaging, R.drawable.banner_virtual_hermes, 0xFF0284C7.toInt(), aliases = listOf("messaging", "messaging-hub", "messages")),
        Entry(VirtualAppRegistry.CORE_GOOGLE_HOME, GoogleHomeVirtualAppActivity::class.java, "Google Home", R.drawable.ic_virtual_google_home, R.drawable.banner_virtual_remote, 0xFF0EA5E9.toInt(), aliases = listOf("google-home", "googlehome")),
        Entry(VirtualAppRegistry.CORE_VIRTUAL_ANDROID, VirtualAndroidVirtualAppActivity::class.java, "Cloud Phone", R.drawable.ic_virtual_android, R.drawable.banner_virtual_remote, 0xFF3B82F6.toInt(), aliases = listOf("virtual-android", "cloud_android", "cloud-android")),
        Entry(VirtualAppRegistry.CORE_NEXSCORE, NexScoreVirtualAppActivity::class.java, "NexScore", R.drawable.ic_virtual_nexscore, R.drawable.banner_virtual_nexscore, 0xFF03A14A.toInt(), aliases = listOf("games", "games_hub")),
        Entry(VirtualAppRegistry.CORE_TRANSIT, TransitVirtualAppActivity::class.java, "Transit", R.drawable.ic_virtual_transit, R.drawable.banner_virtual_hermes, 0xFFDC2626.toInt(), aliases = listOf("dbf", "dbf_transit", "dbf-transit", "dbf_departures", "bahnvorhersage", "rail", "bahn")),
        // Hermes Domain (10)
        Entry(VirtualAppRegistry.HERMES_CHATS, ChatsVirtualAppActivity::class.java, "Chats", R.drawable.ic_virtual_chats, R.drawable.banner_virtual_hermes, 0xFF2563EB.toInt()),
        Entry(VirtualAppRegistry.HERMES_MONITOR, MonitorVirtualAppActivity::class.java, "Monitor", R.drawable.ic_virtual_monitor, R.drawable.banner_virtual_hermes, 0xFF0891B2.toInt(), aliases = listOf("control_center")),
        Entry(VirtualAppRegistry.HERMES_AUTOMATIONS, AutomationsVirtualAppActivity::class.java, "Routines", R.drawable.ic_virtual_automations, R.drawable.banner_virtual_hermes, 0xFFD97706.toInt(), aliases = listOf("routines", "routine_studio", "routine-studio", "automation")),
        Entry(VirtualAppRegistry.HERMES_NEWS, NewsVirtualAppActivity::class.java, "News", R.drawable.ic_virtual_news, R.drawable.banner_virtual_hermes, 0xFF6366F1.toInt(), aliases = listOf("briefings_news")),
        Entry(VirtualAppRegistry.HERMES_CODING_FLEET, CodingFleetVirtualAppActivity::class.java, "Coding", R.drawable.ic_virtual_coding, R.drawable.banner_virtual_hermes, 0xFF9333EA.toInt(), aliases = listOf("coding")),
        Entry(VirtualAppRegistry.HERMES_TEAM_AGORA, TeamAgoraVirtualAppActivity::class.java, "Agora", R.drawable.ic_virtual_agora, R.drawable.banner_virtual_hermes, 0xFF4338CA.toInt(), aliases = listOf("agora")),
        Entry(VirtualAppRegistry.HERMES_KNOWLEDGE_MEMORY, KnowledgeMemoryVirtualAppActivity::class.java, "Memory", R.drawable.ic_virtual_memory, R.drawable.banner_virtual_hermes, 0xFF0F766E.toInt(), aliases = listOf("memory")),
        Entry(VirtualAppRegistry.HERMES_FINANCE, FinanceVirtualAppActivity::class.java, "Finance", R.drawable.ic_virtual_finance, R.drawable.banner_virtual_hermes, 0xFF15803D.toInt()),
        Entry(VirtualAppRegistry.HERMES_OMNIDESK, OmniDeskVirtualAppActivity::class.java, "OmniDesk", R.drawable.ic_virtual_omnidesk, R.drawable.banner_virtual_remote, 0xFF06B6D4.toInt()),
        Entry(VirtualAppRegistry.HERMES_PWA_HOST, PwaHostVirtualAppActivity::class.java, "Web Apps", R.drawable.ic_virtual_pwa, R.drawable.banner_virtual_settings, 0xFF475569.toInt(), aliases = listOf("pwa_manager", "webapps")),
        // Plugin & Utility (8)
        Entry(VirtualAppRegistry.PLUGIN_SWITCHCRAFT, SwitchCraftVirtualAppActivity::class.java, "SwitchCraft", R.drawable.ic_virtual_switchcraft, R.drawable.banner_virtual_hermes, 0xFFD64938.toInt()),
        Entry(VirtualAppRegistry.PLUGIN_MORPHE, MorpheVirtualAppActivity::class.java, "Morphe", R.drawable.ic_virtual_morphe, R.drawable.banner_virtual_settings, 0xFFA855F7.toInt()),
        Entry("private_dns", PrivateDnsVirtualAppActivity::class.java, "Private DNS", R.drawable.ic_virtual_private_dns, R.drawable.banner_virtual_settings, 0xFF10B981.toInt(), aliases = listOf("privatedns", "dns")),
        Entry("pc_remote", PcRemoteVirtualAppActivity::class.java, "PC Remote", R.drawable.ic_virtual_pc_remote, R.drawable.banner_virtual_remote, 0xFF38BDF8.toInt(), aliases = listOf("pc-remote", "pcremote", "windows-remote", "windows_remote")),
        Entry("notification_blocker", NotificationBlockerVirtualAppActivity::class.java, "Notification Blocker", R.drawable.ic_virtual_notif_blocker, R.drawable.banner_virtual_settings, 0xFFF43F5E.toInt(), aliases = listOf("notif_blocker", "notification_channels")),
        Entry("issue_reporter", IssueReporterVirtualAppActivity::class.java, "Issue Reporter", R.drawable.ic_virtual_issue_reporter, R.drawable.banner_virtual_settings, 0xFFFB923C.toInt(), aliases = listOf("diagnostics")),
        Entry("tailscale", TailscaleVirtualAppActivity::class.java, "Tailscale", R.drawable.ic_virtual_tailscale, R.drawable.banner_virtual_settings, 0xFF64748B.toInt()),
        Entry("ai_notifications", AiNotificationsVirtualAppActivity::class.java, "AI Notifications", R.drawable.ic_virtual_ai_notifications, R.drawable.banner_virtual_hermes, 0xFFA78BFA.toInt()),
    )

    private val lookupMap: Map<String, Entry> = buildMap {
        allEntries.forEach { entry ->
            put(entry.canonicalId.lowercase(), entry)
            entry.aliases.forEach { alias -> put(alias.lowercase(), entry) }
        }
    }

    fun resolve(rawId: String?): Entry? {
        val key = rawId?.trim()?.lowercase().orEmpty()
        if (key.isEmpty()) return null
        return lookupMap[key] ?: VirtualAppRegistry.findById(key)?.id?.let { lookupMap[it.lowercase()] }
    }

    fun activityClassFor(rawId: String?): Class<out VirtualAppHostActivity>? = resolve(rawId)?.activityClass
}

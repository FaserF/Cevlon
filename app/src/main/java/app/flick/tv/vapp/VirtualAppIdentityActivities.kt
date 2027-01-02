// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.vapp

import app.flick.tv.VirtualAppHostActivity
import de.faserf.virtualapps.VirtualAppRegistry

// Core (15)
class SettingsVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.CORE_SETTINGS }
class TvRemoteVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.CORE_TV_REMOTE }
class MediaVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.CORE_MEDIA }
class MusicVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.CORE_MUSIC }
class ShortsVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.CORE_SHORTS }
class HermesVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.CORE_HERMES }
class AgentsVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.CORE_AGENTS }
class IntegrationsVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.CORE_INTEGRATIONS }
class UpdatesVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.CORE_UPDATES }
class StoreVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.CORE_STORE }
class MessagingHubVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.CORE_MESSAGING_HUB }
class GoogleHomeVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.CORE_GOOGLE_HOME }
class VirtualAndroidVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.CORE_VIRTUAL_ANDROID }
class NexScoreVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.CORE_NEXSCORE }
class TransitVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.CORE_TRANSIT }

// Hermes Domain (10)
class ChatsVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.HERMES_CHATS }
class MonitorVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.HERMES_MONITOR }
class AutomationsVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.HERMES_AUTOMATIONS }
class NewsVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.HERMES_NEWS }
class CodingFleetVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.HERMES_CODING_FLEET }
class TeamAgoraVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.HERMES_TEAM_AGORA }
class KnowledgeMemoryVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.HERMES_KNOWLEDGE_MEMORY }
class FinanceVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.HERMES_FINANCE }
class OmniDeskVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.HERMES_OMNIDESK }
class PwaHostVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.HERMES_PWA_HOST }

// Plugin & Utility (8)
class SwitchCraftVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.PLUGIN_SWITCHCRAFT }
class MorpheVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = VirtualAppRegistry.PLUGIN_MORPHE }
class PrivateDnsVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = "private_dns" }
class PcRemoteVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = "pc_remote" }
class NotificationBlockerVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = "notification_blocker" }
class IssueReporterVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = "issue_reporter" }
class TailscaleVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = "tailscale" }
class AiNotificationsVirtualAppActivity : VirtualAppHostActivity() { override val defaultSurfaceId = "ai_notifications" }

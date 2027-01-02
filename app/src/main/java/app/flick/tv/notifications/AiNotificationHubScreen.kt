// SPDX-License-Identifier: MIT
package app.flick.tv.notifications

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import app.flick.tv.phone.LauncherShapeTokens
import app.flick.tv.phone.ai.OnDeviceAiSummaryCoordinator
import de.faserf.common.notify.LauncherNotificationHub
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.MessagingNotificationBridge
import de.faserf.hamqtt.digest.AppShadeMode
import de.faserf.hamqtt.digest.DigestClusterSummary
import de.faserf.hamqtt.digest.NotificationCategoryClassifier
import de.faserf.hamqtt.digest.NotificationDigestCategory
import de.faserf.hamqtt.digest.NotificationDigestCoordinator
import de.faserf.hamqtt.digest.SnapchatNotificationClassifier
import de.faserf.notify.SyncState
import de.faserf.pixelai.AiExecutionTier
import de.faserf.pixelai.AiSummaryRequest

private enum class HubFilter {
    ALL,
    VIP,
    MESSAGING,
    SNAPCHAT,
    SOCIAL,
    PROMO,
}

@Composable
fun AiNotificationHubScreen(
    onBack: () -> Unit,
    onOpenBlocker: (() -> Unit)? = null,
    onMessage: (String) -> Unit = {},
    initialClusterKey: String? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val coordinator = remember { NotificationDigestCoordinator.get(context) }
    val clusters by coordinator.clusters.collectAsState()
    val allDigestItems by coordinator.items.collectAsState()
    val config by coordinator.config.collectAsState()
    val hubInboxItems by LauncherNotificationHub.inbox.items.collectAsState()
    val messagingThreads by MessagingNotificationBridge.threads.collectAsState()
    val listenerConnected = LauncherNotificationListenerService.instance != null
    LaunchedEffect(context) {
        LauncherNotificationHub.ensureInitialized(context)
        LauncherNotificationListenerService.instance?.let { coordinator.sweepActiveNotifications(it) }
    }
    val itemsByCluster = remember(allDigestItems) {
        allDigestItems.groupBy { NotificationCategoryClassifier.clusterKeyFor(it) }
    }
    val replyableKeys = remember(messagingThreads) {
        messagingThreads.filter { it.hasInlineReply }.map { it.key }.toSet()
    }

    var activeTab by remember { mutableStateOf(UnifiedNotifTab.ACTIVE) }
    var sourceFilter by remember { mutableStateOf(NotifSourceFilter.ALL) }
    var activeFilter by remember { mutableStateOf(HubFilter.ALL) }
    val v2Envelopes by NotificationHubV2Store.envelopes.collectAsState()
    val eyeCare = remember(context) { (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.eyeCare }
    LaunchedEffect(Unit) { NotificationHubV2Store.pruneExpired() }
    val sourceFilteredEnvelopes = remember(v2Envelopes, sourceFilter) {
        v2Envelopes.filter { env -> sourceFilter.source == null || env.source == sourceFilter.source }
    }
    val activeEnvelopes = remember(sourceFilteredEnvelopes) {
        sourceFilteredEnvelopes.filter { it.syncState == SyncState.ACTIVE }
    }
    val draftEnvelopes = remember(sourceFilteredEnvelopes) {
        sourceFilteredEnvelopes.filter {
            it.syncState == SyncState.AI_DIGEST || it.aiDraftReply != null || it.aiReflexPrompt != null
        }
    }
    val dismissedEnvelopes = remember(sourceFilteredEnvelopes) {
        sourceFilteredEnvelopes.filter { it.syncState.isDismissed }
    }
    val snoozedTopics = remember(activeTab, v2Envelopes) { eyeCare?.formattedSnoozes().orEmpty() }
    var expandedKeys by remember(initialClusterKey) {
        mutableStateOf(if (!initialClusterKey.isNullOrBlank()) setOf(initialClusterKey) else emptySet())
    }
    var showSettings by remember { mutableStateOf(false) }

    val totalCount = remember(clusters, hubInboxItems) { hubInboxItems.size + clusters.sumOf { it.itemCount } }
    val filteredHubInbox = remember(hubInboxItems, activeFilter) {
        hubInboxItems.filter { env ->
            when (activeFilter) {
                HubFilter.ALL -> true
                HubFilter.VIP -> env.isUrgentOrCritical || env.topic.equals("smarthome", true)
                HubFilter.MESSAGING -> env.isMessagingTopic
                HubFilter.SNAPCHAT -> false
                HubFilter.SOCIAL -> env.topic.equals("social", true)
                HubFilter.PROMO -> env.topic.equals("updates", true) || env.topic.equals("news", true)
            }
        }
    }
    val aiCoordinator = remember(context) { OnDeviceAiSummaryCoordinator.get(context) }
    val ecoConfigStore = remember(context) { (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.configStore }
    val ecoConfig = ecoConfigStore?.state?.collectAsState()?.value
    val localAiEngine = remember(aiCoordinator, ecoConfig?.pixelAiPreferLocal, ecoConfig?.omniRouteFallbackEnabled, ecoConfig?.omniRouteUrl, ecoConfig?.omniRouteApiKey) {
        aiCoordinator.createLocalEngine(ecoConfig)
    }
    var digestSummaryText by remember { mutableStateOf("") }
    var digestAiTier by remember {
        mutableStateOf(
            runCatching { aiCoordinator.probeCapabilities().activeTier }.getOrDefault(AiExecutionTier.ON_DEVICE_HEURISTIC),
        )
    }
    LaunchedEffect(clusters, localAiEngine) {
        aiCoordinator.maybePrepareOnWifi()
        if (clusters.isEmpty()) {
            digestSummaryText = ""
        } else {
            val lines = clusters.take(6).map { "${it.headline}: ${it.summaryText}" }
            val res = localAiEngine.summarize(AiSummaryRequest("Summarize pending notifications", lines))
            digestSummaryText = res.text
            digestAiTier = res.tier
        }
    }
    val usedGeminiNano = remember(clusters, digestAiTier) {
        clusters.any { it.usedAiEngine == DigestClusterSummary.ENGINE_GEMINI_NANO } ||
            digestAiTier == AiExecutionTier.ON_DEVICE_NPU_MANAGER ||
            digestAiTier == AiExecutionTier.ON_DEVICE_AICORE_NANO
    }
    val snapDirect = remember(clusters) { clusters.firstOrNull { it.clusterKey == "snapchat:direct" } }
    val snapNoise = remember(clusters) { clusters.firstOrNull { it.clusterKey == "snapchat:noise" } }

    val filteredClusters = remember(clusters, activeFilter) {
        clusters.filter { c ->
            when (activeFilter) {
                HubFilter.ALL -> true
                HubFilter.VIP -> c.category == NotificationDigestCategory.PRIORITY_VIP
                HubFilter.MESSAGING -> c.category == NotificationDigestCategory.MESSAGING
                HubFilter.SNAPCHAT -> SnapchatNotificationClassifier.isSnapchat(c.packageName)
                HubFilter.SOCIAL -> c.category == NotificationDigestCategory.SOCIAL_NOISE
                HubFilter.PROMO -> c.category == NotificationDigestCategory.PROMO_SHOPPING_NEWS
            }
        }
    }

    if (showSettings) {
        AiDigestSettingsDialog(
            config = config,
            onUpdate = { coordinator.updateConfig(it) },
            onDismiss = { showSettings = false },
        )
    }

    val scheme = MaterialTheme.colorScheme
    LazyColumn(
        modifier = modifier.fillMaxSize().background(scheme.background).statusBarsPadding().navigationBarsPadding(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp + de.faserf.designsystem.components.LocalBottomBarInsetDp.current),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.ai_notif_back), tint = scheme.onBackground)
                }
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = scheme.primary)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.ai_notif_hub_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onBackground,
                    )
                    Text(
                        text = stringResource(
                            R.string.ai_notif_hub_subtitle,
                            totalCount,
                            stringResource(
                                if (usedGeminiNano) R.string.ai_notif_engine_gemini_nano else R.string.ai_notif_engine_local,
                            ),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { showSettings = true }) {
                    Icon(Icons.Rounded.Settings, contentDescription = stringResource(R.string.ai_notif_settings), tint = scheme.onSurfaceVariant)
                }
            }
        }

        if (!listenerConnected) {
            item {
                Card(
                    shape = LauncherShapeTokens.CardLarge,
                    colors = CardDefaults.cardColors(containerColor = scheme.errorContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Warning, contentDescription = null, tint = scheme.onErrorContainer)
                        Text(
                            text = stringResource(R.string.notif_blocker_access_missing),
                            color = scheme.onErrorContainer,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            shape = LauncherShapeTokens.Pill,
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            },
                        ) { Text(stringResource(R.string.notif_blocker_grant)) }
                    }
                }
            }
        }

        if (digestSummaryText.isNotBlank() || totalCount > 0 || onOpenBlocker != null) {
            item {
                DigestSummaryHeroCard(
                    summaryText = digestSummaryText,
                    aiTier = digestAiTier,
                    totalCount = totalCount,
                    onMarkRead = {
                        coordinator.markSummaryRead(context)
                        onMessage(resources.getString(R.string.ai_notif_cleared_all))
                    },
                    onClearAll = {
                        coordinator.clearAll(context)
                        onMessage(resources.getString(R.string.ai_notif_cleared_all))
                    },
                    onOpenBlocker = onOpenBlocker,
                )
            }
        }

        if (snapDirect != null || snapNoise != null) {
            item {
                ConditionalSnapchatCard(
                    directCount = snapDirect?.itemCount ?: 0,
                    noiseCount = snapNoise?.itemCount ?: 0,
                    enabled = config.snapchatSmartModeEnabled,
                    onToggle = { checked ->
                        coordinator.updateConfig { it.copy(snapchatSmartModeEnabled = checked) }
                        if (checked) {
                            LauncherNotificationListenerService.instance?.let { coordinator.sweepActiveNotifications(it) }
                        }
                    },
                )
            }
        }

        item {
            UnifiedNotifTabBar(selectedTab = activeTab, onSelect = { activeTab = it })
        }

        if (activeTab == UnifiedNotifTab.ACTIVE || activeTab == UnifiedNotifTab.AI_DRAFTS_DIGEST) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(selected = activeFilter == HubFilter.ALL, onClick = { activeFilter = HubFilter.ALL; sourceFilter = NotifSourceFilter.ALL }, label = { Text(stringResource(R.string.ai_notif_filter_all)) })
                    FilterChip(selected = activeFilter == HubFilter.VIP, onClick = { activeFilter = HubFilter.VIP }, label = { Text(stringResource(R.string.ai_notif_filter_vip)) })
                    FilterChip(selected = activeFilter == HubFilter.MESSAGING, onClick = { activeFilter = HubFilter.MESSAGING }, label = { Text(stringResource(R.string.ai_notif_filter_messaging)) })
                    if (snapDirect != null || snapNoise != null || activeFilter == HubFilter.SNAPCHAT) {
                        FilterChip(selected = activeFilter == HubFilter.SNAPCHAT, onClick = { activeFilter = HubFilter.SNAPCHAT }, label = { Text("Snapchat") }) // i18n-ignore
                    }
                    FilterChip(selected = activeFilter == HubFilter.SOCIAL, onClick = { activeFilter = HubFilter.SOCIAL }, label = { Text(stringResource(R.string.ai_notif_filter_social)) })
                    FilterChip(selected = activeFilter == HubFilter.PROMO, onClick = { activeFilter = HubFilter.PROMO }, label = { Text(stringResource(R.string.ai_notif_filter_promo)) })
                }
            }
        }

        if (activeTab == UnifiedNotifTab.ACTIVE && filteredHubInbox.isNotEmpty()) {
            items(filteredHubInbox, key = { "hub_${it.effectiveId}" }) { env ->
                val hubKey = "hub_${env.effectiveId}"
                val expanded = hubKey in expandedKeys
                UnifiedHubInboxCard(
                    envelope = env,
                    expanded = expanded,
                    onToggleExpand = {
                        expandedKeys = if (expanded) expandedKeys - hubKey else expandedKeys + hubKey
                    },
                    onOpenUrl = { url ->
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                            )
                        }
                    },
                    onSnooze = {
                        LauncherNotificationHub.snoozeTopic(env.effectiveSnoozeTopic)
                        onMessage(resources.getString(R.string.ai_notif_snoozed_item, env.title.ifBlank { env.topic }))
                    },
                    onDismiss = {
                        LauncherNotificationHub.dismiss(env.effectiveId)
                        NotificationHubV2Store.upsert(env)
                        NotificationHubV2Store.dismiss(env.effectiveId)
                        onMessage(resources.getString(R.string.ai_notif_dismissed_item, env.title.ifBlank { env.topic }))
                    },
                )
            }
        }

        if (activeTab == UnifiedNotifTab.ACTIVE && activeEnvelopes.isNotEmpty()) {
            items(activeEnvelopes, key = { "v2_act_${it.effectiveId}" }) { env ->
                EnvelopeV2Card(
                    envelope = env,
                    onDismiss = {
                        NotificationHubV2Store.dismiss(env.effectiveId)
                        onMessage(resources.getString(R.string.ai_notif_dismissed_item, env.title))
                    },
                    onApproveReflex = {
                        NotificationHubV2Store.resolveReflex(env.effectiveId, approved = true)
                        onMessage(resources.getString(R.string.ai_notif_reflex_saved))
                    },
                    onDenyReflex = {
                        NotificationHubV2Store.resolveReflex(env.effectiveId, approved = false)
                        onMessage(resources.getString(R.string.ai_notif_reflex_dismissed))
                    },
                    onUseDraft = { draft -> onMessage(resources.getString(R.string.ai_notif_draft_ready, draft.take(40))) },
                )
            }
        }

        if (activeTab == UnifiedNotifTab.AI_DRAFTS_DIGEST && draftEnvelopes.isNotEmpty()) {
            items(draftEnvelopes, key = { "v2_dft_${it.effectiveId}" }) { env ->
                EnvelopeV2Card(
                    envelope = env,
                    onDismiss = { NotificationHubV2Store.dismiss(env.effectiveId, byAi = true) },
                    onApproveReflex = {
                        NotificationHubV2Store.resolveReflex(env.effectiveId, approved = true)
                        onMessage(resources.getString(R.string.ai_notif_reflex_saved))
                    },
                    onDenyReflex = {
                        NotificationHubV2Store.resolveReflex(env.effectiveId, approved = false)
                        onMessage(resources.getString(R.string.ai_notif_reflex_dismissed))
                    },
                    onUseDraft = { draft -> onMessage(resources.getString(R.string.ai_notif_draft_sent, draft.take(40))) },
                )
            }
        }

        if (activeTab == UnifiedNotifTab.SNOOZED) {
            if (snoozedTopics.isEmpty()) {
                item { EmptyV2TabCard(stringResource(R.string.ai_notif_snoozed_empty)) }
            } else {
                items(snoozedTopics, key = { "snz_${it.first}" }) { (topic, until) ->
                    SnoozedTopicEntryCard(
                        topic,
                        until,
                        onClear = {
                            eyeCare?.clearSnooze(topic)
                            onMessage(resources.getString(R.string.ai_notif_resumed_topic, topic))
                        },
                    )
                }
            }
        }

        if (activeTab == UnifiedNotifTab.DISMISSED_7D) {
            if (dismissedEnvelopes.isEmpty()) {
                item { EmptyV2TabCard(stringResource(R.string.ai_notif_dismissed_empty)) }
            } else {
                items(dismissedEnvelopes, key = { "v2_dis_${it.effectiveId}" }) { env ->
                    EnvelopeV2Card(
                        envelope = env,
                        showRestore = true,
                        onRestore = {
                            NotificationHubV2Store.restore(env.effectiveId)
                            onMessage(resources.getString(R.string.ai_notif_restored_item, env.title))
                        },
                    )
                }
            }
        }

        if (activeTab == UnifiedNotifTab.ACTIVE || activeTab == UnifiedNotifTab.AI_DRAFTS_DIGEST) {
            if (filteredClusters.isEmpty() && (activeTab != UnifiedNotifTab.ACTIVE || filteredHubInbox.isEmpty())) {
                item {
                    Card(
                        shape = LauncherShapeTokens.CardLarge,
                        colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.NotificationsActive, contentDescription = null, tint = scheme.onSurfaceVariant)
                            Text(
                                text = stringResource(R.string.ai_notif_empty),
                                color = scheme.onSurfaceVariant,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            } else {
                items(filteredClusters, key = { it.clusterKey }) { cluster ->
                    val expanded = cluster.clusterKey in expandedKeys
                    val mode = config.modeFor(cluster.packageName)
                    val isVip = config.vipPackages.any { it.equals(cluster.packageName, ignoreCase = true) }
                    DigestClusterCard(
                        cluster = cluster,
                        clusterItems = itemsByCluster[cluster.clusterKey].orEmpty(),
                        replyableKeys = replyableKeys,
                        mode = mode,
                        isVip = isVip,
                        expanded = expanded,
                        onToggleExpand = {
                            expandedKeys = if (expanded) expandedKeys - cluster.clusterKey else expandedKeys + cluster.clusterKey
                        },
                        onCycleMode = { nextMode ->
                            coordinator.setAppShadeMode(cluster.packageName, nextMode)
                            onMessage(resources.getString(R.string.ai_notif_mode_updated, cluster.appLabel, modeLabel(context, nextMode)))
                        },
                        onToggleVip = {
                            coordinator.toggleVipPackage(cluster.packageName)
                            onMessage(resources.getString(R.string.ai_notif_vip_updated, cluster.appLabel))
                        },
                        onToggleMute = {
                            val nextMode = if (mode == AppShadeMode.SILENT_HUB_ONLY) {
                                AppShadeMode.PASSIVE_MIRROR
                            } else {
                                AppShadeMode.SILENT_HUB_ONLY
                            }
                            coordinator.setAppShadeMode(cluster.packageName, nextMode)
                            onMessage(resources.getString(R.string.ai_notif_mode_updated, cluster.appLabel, modeLabel(context, nextMode)))
                        },
                        onOpenApp = { openPackage(context, cluster.packageName) },
                        onClear = { coordinator.clearCluster(context, cluster.clusterKey) },
                        onDismissItem = { item -> coordinator.removeItem(context, item.id) },
                        onSendInlineReply = { key, text ->
                            val sent = MessagingNotificationBridge.sendInlineReply(context, key, text)
                            if (sent) onMessage(resources.getString(R.string.ai_notif_draft_sent, text.take(40)))
                            sent
                        },
                    )
                }
            }
        }
    }
}

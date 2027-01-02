// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FlickApplication
import app.flick.tv.R
import app.flick.tv.phone.LauncherShapeTokens
import de.faserf.notify.android.FaserfNotificationChannelRegistry
import de.faserf.notify.android.FaserfNotificationChannelRegistry.ChannelSpec
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsFormFactor
import de.faserf.settingsui.SettingsTone
import java.util.Locale

private data class LiveChannelState(
    val spec: ChannelSpec,
    val importance: Int,
    val bypassDnd: Boolean,
    val allowBubbles: Boolean,
    val lockscreenPublic: Boolean,
    val existsInOs: Boolean,
) {
    val isMuted: Boolean get() = importance == NotificationManager.IMPORTANCE_NONE
}

/** Shared settings entry opening the Notification Channels overview screen. */
internal fun buildNotificationChannelsEntry(
    context: Context,
    visibleOn: Set<SettingsFormFactor> = SettingsEntry.ALL_FORM_FACTORS,
): SettingsEntry.Action {
    val isDe = (context.resources.configuration.locales.get(0) ?: Locale.ENGLISH).language.equals("de", ignoreCase = true)
    return SettingsEntry.Action(
        id = "open_notification_channels",
        title = if (isDe) "Benachrichtigungskanäle" else "Notification Channels",
        summary = if (isDe) {
            "6 Gruppen, 22 Kanäle · Status prüfen, testen & in Android konfigurieren"
        } else {
            "6 groups, 22 channels · inspect status, send tests & open Android settings"
        },
        iconKey = "notifications",
        iconTint = SettingsTone.PRIMARY,
        visibleOn = visibleOn,
        keywords = listOf("notification", "channels", "kanäle", "dnd", "sound", "alerts", "live updates"),
        onClick = {
            (context.applicationContext as? FlickApplication)
                ?.ecosystem?.openOverlay(EcosystemOverlay.NotificationChannels)
        },
    )
}

@Composable
fun NotificationChannelsScreen(
    onBack: () -> Unit,
    onMessage: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isDe = remember(configuration) {
        val locale = configuration.locales.get(0) ?: Locale.ENGLISH
        locale.language.equals("de", ignoreCase = true)
    }
    var refreshTick by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner) {
        FaserfNotificationChannelRegistry.registerAll(context, isGerman = isDe)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val osEnabled = remember(refreshTick) {
        NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
    val channelStatesByGroup = remember(refreshTick, isDe) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        FaserfNotificationChannelRegistry.allGroups.associate { group ->
            group.id to FaserfNotificationChannelRegistry.channelsForGroup(group.id).map { spec ->
                val osCh: NotificationChannel? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    nm?.getNotificationChannel(spec.id)
                } else {
                    null
                }
                LiveChannelState(
                    spec = spec,
                    importance = osCh?.importance ?: spec.importance,
                    bypassDnd = osCh?.canBypassDnd() ?: spec.bypassDnd,
                    allowBubbles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        osCh?.canBubble() ?: spec.allowBubbles
                    } else {
                        false
                    },
                    lockscreenPublic = (osCh?.lockscreenVisibility ?: if (spec.publicLockscreen) Notification.VISIBILITY_PUBLIC else Notification.VISIBILITY_PRIVATE) == Notification.VISIBILITY_PUBLIC,
                    existsInOs = osCh != null,
                )
            }
        }
    }

    val scheme = MaterialTheme.colorScheme
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(scheme.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 16.dp,
            bottom = 16.dp + de.faserf.designsystem.components.LocalBottomBarInsetDp.current,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = scheme.onBackground)
                }
                Icon(Icons.Rounded.NotificationsActive, contentDescription = null, tint = scheme.primary)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isDe) "Benachrichtigungskanäle" else "Notification Channels",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onBackground,
                    )
                    Text(
                        text = if (isDe) {
                            "${FaserfNotificationChannelRegistry.allGroups.size} Gruppen · ${FaserfNotificationChannelRegistry.allChannels.size} Kanäle"
                        } else {
                            "${FaserfNotificationChannelRegistry.allGroups.size} groups · ${FaserfNotificationChannelRegistry.allChannels.size} channels"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { refreshTick++ }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = if (isDe) "Aktualisieren" else "Refresh", tint = scheme.onSurfaceVariant)
                }
                IconButton(onClick = { openAppNotificationSettings(context) }) {
                    Icon(Icons.Rounded.OpenInNew, contentDescription = if (isDe) "Systemeinstellungen" else "System settings", tint = scheme.primary)
                }
            }
        }

        if (!osEnabled) {
            item {
                Card(
                    shape = LauncherShapeTokens.CardLarge,
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF3B1D1D)),
                    border = BorderStroke(1.dp, Color(0x88F87171)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Warning, contentDescription = null, tint = Color(0xFFFCA5A5))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isDe) "App-Benachrichtigungen sind deaktiviert" else "App notifications are disabled",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                            )
                            Text(
                                text = if (isDe) "Aktiviere sie in Android, damit Test- und Live-Hinweise erscheinen." else "Enable them in Android Settings to receive alerts and live updates.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFFECACA),
                            )
                        }
                        Button(onClick = { openAppNotificationSettings(context) }) {
                            Text(if (isDe) "Öffnen" else "Open")
                        }
                    }
                }
            }
        }

        FaserfNotificationChannelRegistry.allGroups.forEach { group ->
            val itemsForGroup = channelStatesByGroup[group.id].orEmpty()
            val activeCount = itemsForGroup.count { !it.isMuted }
            item(key = "header_${group.id}") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (isDe) group.nameDe else group.nameEn,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF38BDF8),
                    )
                    Text(
                        text = "$activeCount/${itemsForGroup.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFF94A3B8),
                    )
                }
            }
            items(itemsForGroup, key = { it.spec.id }) { state ->
                ChannelRowCard(
                    state = state,
                    isDe = isDe,
                    onOpenOsSettings = { openChannelSettings(context, state.spec.id) },
                    onSendTest = { sendTestNotification(context, state.spec, isDe, onMessage) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChannelRowCard(
    state: LiveChannelState,
    isDe: Boolean,
    onOpenOsSettings: () -> Unit,
    onSendTest: () -> Unit,
) {
    val (importanceLabel, badgeColor) = when (state.importance) {
        NotificationManager.IMPORTANCE_NONE -> (if (isDe) "Stumm" else "Muted") to Color(0xFFF87171)
        NotificationManager.IMPORTANCE_MIN -> "Min" to Color(0xFF94A3B8)
        NotificationManager.IMPORTANCE_LOW -> (if (isDe) "Niedrig" else "Low") to Color(0xFF38BDF8)
        NotificationManager.IMPORTANCE_DEFAULT -> (if (isDe) "Standard" else "Default") to Color(0xFF34D399)
        NotificationManager.IMPORTANCE_HIGH -> (if (isDe) "Hoch" else "High") to Color(0xFFFBBF24)
        else -> (if (isDe) "Standard" else "Default") to Color(0xFF94A3B8)
    }

    Card(
        shape = LauncherShapeTokens.Group,
        colors = CardDefaults.cardColors(containerColor = if (state.isMuted) Color(0xFF1A1E2E) else Color(0xFF132038)),
        border = BorderStroke(1.dp, if (state.isMuted) Color(0x44F87171) else Color(0x3338BDF8)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenOsSettings),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = if (state.isMuted) Icons.Rounded.NotificationsOff else Icons.Rounded.NotificationsActive,
                contentDescription = null,
                tint = badgeColor,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (isDe) state.spec.nameDe else state.spec.nameEn,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (isDe) state.spec.descDe else state.spec.descEn,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF94A3B8),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    AssistChip(onClick = onOpenOsSettings, label = { Text(importanceLabel, color = badgeColor) })
                    if (state.bypassDnd) {
                        AssistChip(onClick = onOpenOsSettings, label = { Text(if (isDe) "DND umgehen" else "DND Bypass", color = Color(0xFFFCA5A5)) })
                    }
                    if (state.allowBubbles) {
                        AssistChip(onClick = onOpenOsSettings, label = { Text(if (isDe) "Sprechblasen" else "Bubbles", color = Color(0xFF93C5FD)) })
                    }
                    if (state.lockscreenPublic) {
                        AssistChip(onClick = onOpenOsSettings, label = { Text(if (isDe) "Sperrbildschirm" else "Lockscreen Public", color = Color(0xFFCBD5E1)) })
                    }
                }
            }
            IconButton(onClick = onSendTest) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = if (isDe) "Test senden" else "Send test", tint = Color(0xFF34D399))
            }
            IconButton(onClick = onOpenOsSettings) {
                Icon(Icons.Rounded.Settings, contentDescription = if (isDe) "Kanal-Einstellungen" else "Channel settings", tint = Color(0xFF94A3B8))
            }
        }
    }
}

private fun openAppNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

private fun openChannelSettings(context: Context, channelId: String) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(intent) }.isSuccess) return
    }
    openAppNotificationSettings(context)
}

private fun sendTestNotification(
    context: Context,
    spec: ChannelSpec,
    isDe: Boolean,
    onMessage: (String) -> Unit,
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
        onMessage(if (isDe) "Benachrichtigungs-Berechtigung fehlt" else "Notification permission not granted")
        return
    }
    val channelId = FaserfNotificationChannelRegistry.ensureChannel(context, spec.id, isGerman = isDe)
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
    val openIntent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("faserf-app://notification-channels")).apply {
        setPackage(context.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
    val notifId = 59_000 + (spec.id.hashCode() and 0x0FFF)
    val openPi = PendingIntent.getActivity(
        context,
        notifId,
        openIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val title = if (isDe) "Test: ${spec.nameDe}" else "Test: ${spec.nameEn}"
    val body = if (isDe) "Beispiel auf Kanal „${spec.id}“" else "Sample notification on channel \"${spec.id}\""
    val priority = when (spec.importance) {
        NotificationManager.IMPORTANCE_HIGH -> NotificationCompat.PRIORITY_HIGH
        NotificationManager.IMPORTANCE_LOW -> NotificationCompat.PRIORITY_LOW
        NotificationManager.IMPORTANCE_MIN -> NotificationCompat.PRIORITY_MIN
        else -> NotificationCompat.PRIORITY_DEFAULT
    }
    val notif = NotificationCompat.Builder(context, channelId)
        .setSmallIcon(R.drawable.ic_stat_cevlon)
        .setContentTitle(title)
        .setContentText(body)
        .setSubText(spec.id)
        .setContentIntent(openPi)
        .setPriority(priority)
        .setAutoCancel(true)
        .setSilent(spec.silent)
        .build()
    runCatching { nm.notify(notifId, notif) }
        .onSuccess { onMessage(if (isDe) "Test gesendet: ${spec.nameDe}" else "Test sent: ${spec.nameEn}") }
        .onFailure { onMessage(it.message ?: "Failed to post test notification") }
}

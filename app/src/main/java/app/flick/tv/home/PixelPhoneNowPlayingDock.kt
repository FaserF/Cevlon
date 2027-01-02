// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.AgyCompanionHost
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.R
import app.flick.tv.TvRemoteSessionCoordinator
import app.flick.tv.cast.HandoffOverlayCluster
import app.flick.tv.cast.VirtualAppSyncBanner
import app.flick.tv.media.UnifiedMediaMiniPlayerBar
import app.flick.tv.phone.PhoneSmartHomeSheet
import app.flick.tv.weather.WeatherReading
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.designsystem.media.MiniPlayerPresentation
import de.faserf.designsystem.motion.SharedContainerMorphHost
import de.faserf.ecosystem.ha.HaLiveEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Unified omnipresent Now-Playing dock island mounted directly above the Phone Home Dock.
 * Merges Music, Video, Cinema IPC, and System MediaSession with a Quick-Remote trigger.
 */
@Composable
internal fun PixelPhoneUnifiedNowPlayingDock(
    ecosystem: FaserfEcosystemHost,
    modifier: Modifier = Modifier,
) {
    val handoffReady by ecosystem.isUniversalHandoffInitialized.collectAsStateWithLifecycle()
    val emptyBanner = remember { MutableStateFlow<VirtualAppSyncBanner?>(null) }
    val virtualAppBanner by (if (handoffReady) ecosystem.universalHandoff.virtualAppSyncBanner else emptyBanner).collectAsStateWithLifecycle()
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        virtualAppBanner?.let { banner ->
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        ecosystem.openSurfaceById(banner.appId)
                        ecosystem.universalHandoff.dismissVirtualAppBanner()
                    },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CastConnected,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.handoff_continue_app, banner.title),
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (banner.sourceDeviceName.isNotBlank()) {
                        Text(
                            text = stringResource(R.string.handoff_from_device, banner.sourceDeviceName),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        UnifiedMediaMiniPlayerBar(
            ecosystem = ecosystem,
            presentation = MiniPlayerPresentation.PHONE_DOCK_ISLAND,
            onOpenQuickRemote = { TvRemoteSessionCoordinator.toggleFloatingRemote() },
        )
    }
}

@Composable
internal fun PixelPhoneSmartHomeAndCompanionOverlays(
    scope: CoroutineScope,
    ecosystem: FaserfEcosystemHost?,
    cfg: FaserfRuntimeConfig,
    haEntities: List<HaLiveEntity>,
    weather: WeatherReading?,
    dockRootHeightPx: Float,
    showSmartHomeSheet: Boolean,
    predictiveBackProgress: () -> Float,
    onOpenSmartHome: () -> Unit,
    onOpenHermes: () -> Unit,
    onOpenMediaHub: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismissSmartHome: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    SharedContainerMorphHost(
        visible = showSmartHomeSheet,
        predictiveBackProgress = predictiveBackProgress,
        maxScrimAlpha = 0.45f,
    ) {
        PhoneSmartHomeSheet(
            cfg = cfg,
            entities = haEntities,
            onToggleEntity = { e -> scope.launch { ecosystem?.haLiveRepo?.toggle(e.entityId) } },
            onOpenFullHa = { ecosystem?.openOverlay(EcosystemOverlay.LauncherThreeWay) },
            onOpenHermes = onOpenHermes,
            onOpenMedia = onOpenMediaHub,
            onDismiss = onDismissSmartHome,
            weather = weather,
        )
    }
    if (ecosystem != null) {
        val clearance = maxOf(
            180.dp,
            with(density) { (dockRootHeightPx + WindowInsets.navigationBars.getBottom(density)).toDp() } + 16.dp,
        )
        HandoffOverlayCluster(
            coordinator = ecosystem.universalHandoff,
            onOpenVirtualApp = { b -> ecosystem.openSurfaceById(b.appId) },
            bottomClearance = clearance,
            hideDockStrip = true,
        )
        AgyCompanionHost(
            ecosystem,
            cfg,
            false,
            false,
            weather?.condition?.label,
            clearance,
            { DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes) },
            onOpenSmartHome,
            onOpenSettings,
            { ecosystem.configStore.update { it.copy(agyGlobalCompanionEnabled = false) } },
        ) { ecosystem.openOverlay(EcosystemOverlay.Agents()) }
    }
}

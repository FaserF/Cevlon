// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.R
import app.flick.tv.cast.VirtualAppSyncBanner
import app.flick.tv.media.RemoteMediaSessionRepository
import app.flick.tv.media.rememberUnifiedNowPlayingState
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.designsystem.media.NowPlayingSource
import kotlinx.coroutines.flow.MutableStateFlow

/** Inline Continuity / Handoff pill for the Phone App Drawer (zero floating banners). */
@Composable
internal fun PhoneDrawerHandoffPill(
    ecosystem: FaserfEcosystemHost?,
    modifier: Modifier = Modifier,
) {
    if (ecosystem == null) return
    val handoffReady by ecosystem.isUniversalHandoffInitialized.collectAsStateWithLifecycle()
    val playbackReady by ecosystem.isPlaybackInitialized.collectAsStateWithLifecycle()
    val emptyBanner = remember { MutableStateFlow<VirtualAppSyncBanner?>(null) }
    val virtualAppBanner by (if (handoffReady) ecosystem.universalHandoff.virtualAppSyncBanner else emptyBanner).collectAsStateWithLifecycle()
    val activeEnvelope = if (playbackReady) rememberUnifiedNowPlayingState(ecosystem).activeEnvelope else NowPlayingEnvelope.Empty

    when {
        virtualAppBanner != null -> {
            val b = virtualAppBanner ?: return
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                modifier = modifier.fillMaxWidth().clickable {
                    ecosystem.openSurfaceById(b.appId)
                    ecosystem.universalHandoff.dismissVirtualAppBanner()
                },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.CastConnected, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text(
                        text = stringResource(R.string.handoff_continue_app, b.title),
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (b.sourceDeviceName.isNotBlank()) {
                        Text(
                            text = stringResource(R.string.handoff_from_device, b.sourceDeviceName),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        activeEnvelope.source == NowPlayingSource.REMOTE_DEVICE && activeEnvelope.isActive && activeEnvelope.title.isNotBlank() -> {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                modifier = modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.CastConnected, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeEnvelope.title,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val dev = activeEnvelope.targetDeviceName
                        if (dev.isNotBlank()) {
                            Text(
                                text = stringResource(R.string.handoff_from_device, dev),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    IconButton(
                        onClick = { RemoteMediaSessionRepository.dispatchRemoteTogglePlayPause(ecosystem, activeEnvelope) },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = if (activeEnvelope.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    if (activeEnvelope.targetDeviceId.isNotBlank()) {
                        Surface(
                            onClick = { ecosystem.universalHandoff.requestPull(activeEnvelope.targetDeviceId) },
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                        ) {
                            Text(
                                text = stringResource(R.string.handoff_here),
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

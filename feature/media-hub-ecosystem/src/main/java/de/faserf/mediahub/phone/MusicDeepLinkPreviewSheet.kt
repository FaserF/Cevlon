// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import de.faserf.designsystem.media.FaserfDeepLinkPreviewModal
import de.faserf.designsystem.media.FaserfDeepLinkPreviewUiModel
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.dismissDeepLinkPreview
import de.faserf.mediahub.controller.joinSpotifyJamHybrid
import de.faserf.mediahub.controller.previewAsTrack
import de.faserf.mediahub.deeplink.MusicDeepLinkKind

/**
 * Shared Phone & TV wrapper around centralized [FaserfDeepLinkPreviewModal] (`A2`: NEVER auto-plays).
 */
@Composable
fun MusicDeepLinkPreviewDialog(
    controller: FaserfPlaybackController,
    isTv: Boolean = false,
    onOpenPlayer: () -> Unit = {},
    onOpenTogether: () -> Unit = {},
) {
    val ui by controller.uiState.collectAsState()
    val rawUrl = ui.pendingDeepLinkUrl ?: return
    val preview = ui.pendingDeepLinkPreview

    if (ui.isResolvingDeepLink || preview == null) {
        FaserfDeepLinkPreviewModal(
            model = FaserfDeepLinkPreviewUiModel(title = "Resolving link…", rawUrl = rawUrl, isLoading = true),
            isTv = isTv,
            onPlayNow = {},
            onPlayNextOrShuffle = {},
            onAddToQueue = {},
            onJoinSession = {},
            onOpenSecondary = {},
            onDismiss = { controller.dismissDeepLinkPreview() },
        )
        return
    }

    val track = controller.previewAsTrack(preview)
    val list = preview.tracks.ifEmpty { listOf(track) }
    val isCollection = preview.request.kind in setOf(
        MusicDeepLinkKind.ALBUM,
        MusicDeepLinkKind.PLAYLIST,
        MusicDeepLinkKind.ARTIST,
        MusicDeepLinkKind.SHOW,
        MusicDeepLinkKind.CHANNEL,
        MusicDeepLinkKind.BROWSE,
    )
    FaserfDeepLinkPreviewModal(
        model = FaserfDeepLinkPreviewUiModel(
            title = preview.title,
            subtitle = preview.artist,
            badgeLabel = "${preview.request.provider.replace('_', ' ').uppercase()} · ${preview.request.kind.name.replace('_', ' ')}",
            rawUrl = rawUrl,
            isLoading = false,
            isSessionInvite = preview.isSessionInvite,
            isCollection = isCollection,
            trackCount = list.size,
            errorMessage = preview.error,
        ),
        isTv = isTv,
        artworkSlot = preview.artworkUrl.takeIf { it.isNotBlank() }?.let { url ->
            {
                AsyncImage(
                    model = url,
                    contentDescription = preview.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        },
        onPlayNow = {
            controller.playTrack(list.first(), list)
            controller.dismissDeepLinkPreview()
            onOpenPlayer()
        },
        onPlayNextOrShuffle = {
            if (isCollection) {
                val shuffled = list.shuffled()
                controller.playTrack(shuffled.first(), shuffled)
                onOpenPlayer()
            } else {
                controller.playNext(track)
            }
            controller.dismissDeepLinkPreview()
        },
        onAddToQueue = {
            list.forEach { controller.addToQueue(it) }
            controller.dismissDeepLinkPreview()
        },
        onJoinSession = { controller.joinSpotifyJamHybrid(preview, onJoined = onOpenTogether) },
        onOpenSecondary = {
            controller.dismissDeepLinkPreview()
            onOpenTogether()
        },
        onDismiss = { controller.dismissDeepLinkPreview() },
    )
}

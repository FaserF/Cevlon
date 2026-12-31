// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.widgets

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.view.KeyEvent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.NowPlayingDreamBus
import de.faserf.common.widgets.WidgetDomainArchetype
import de.faserf.mediahub.R
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.widgetglance.FaserfGlanceTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Modern M3 Glance Home AppWidget wired to live [NowPlayingDreamBus] state,
 * album artwork, crisp vector transport controls (zero emojis), and [GlanceTheme] colors.
 */
class FaserfMediaGlanceWidget : GlanceAppWidget() {
    override val sizeMode = de.faserf.widgetglance.FaserfGlanceBreakpoints.RESPONSIVE

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snap = NowPlayingDreamBus.state.value
        val isPlaying = snap?.isPlaying == true
        val launchIntent = Intent(Intent.ACTION_VIEW, Uri.parse("faserf-app://music")).apply {
            setPackage(context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }.takeIf { it.resolveActivity(context.packageManager) != null }
            ?: context.packageManager.getLaunchIntentForPackage(context.packageName)
        val badge = if (isPlaying) "NOW PLAYING" else "MEDIA HUB"
        val title = snap?.title?.takeIf { it.isNotBlank() } ?: "Ready to play"
        val subtitle = snap?.artist?.takeIf { it.isNotBlank() } ?: "Tap to open Media Hub"
        val accent = M3ExpressiveTokens.AccentPrimary
        val artBitmap = loadArtworkBitmap(context, snap?.artworkUrl.orEmpty())
            ?.let { de.faserf.widgetglance.Android18GlanceCompat.downsampleForRemoteViews(it) }
        val style = FaserfGlanceTheme.resolveStyle(archetype = WidgetDomainArchetype.MEDIA_ARTWORK)

        provideContent {
            GlanceTheme {
                val rootMod = GlanceModifier
                    .fillMaxSize()
                    .background(style.background)
                    .cornerRadius(style.cornerRadius)
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .let { mod -> if (launchIntent != null) mod.clickable(actionStartActivity(launchIntent)) else mod }
                Row(modifier = rootMod, verticalAlignment = Alignment.CenterVertically) {
                    if (artBitmap != null) {
                        Image(
                            provider = ImageProvider(artBitmap),
                            contentDescription = title,
                            modifier = GlanceModifier.size(50.dp).cornerRadius(14.dp),
                        )
                    } else {
                        Box(
                            modifier = GlanceModifier.size(50.dp).background(accent.copy(alpha = 0.22f)).cornerRadius(14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                provider = ImageProvider(R.drawable.ic_widget_play),
                                contentDescription = null,
                                colorFilter = ColorFilter.tint(ColorProvider(accent)),
                                modifier = GlanceModifier.size(24.dp),
                            )
                        }
                    }
                    Spacer(GlanceModifier.width(12.dp))
                    Column(modifier = GlanceModifier.defaultWeight()) {
                        Text(
                            text = badge,
                            style = TextStyle(color = ColorProvider(accent), fontSize = 10.sp, fontWeight = FontWeight.Bold),
                            maxLines = 1,
                        )
                        Text(
                            text = title,
                            style = TextStyle(color = style.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold),
                            maxLines = 1,
                        )
                        Text(
                            text = subtitle,
                            style = TextStyle(color = style.textSecondary, fontSize = 11.5.sp),
                            maxLines = 1,
                        )
                    }
                    Spacer(GlanceModifier.width(6.dp))
                    VectorTransportButton(
                        iconRes = R.drawable.ic_widget_prev,
                        description = "Previous track",
                        bg = style.surfaceVariant,
                        tint = style.textPrimary,
                        action = actionRunCallback<PrevTrackAction>(),
                    )
                    Spacer(GlanceModifier.width(4.dp))
                    VectorTransportButton(
                        iconRes = if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
                        description = if (isPlaying) "Pause" else "Play",
                        bg = ColorProvider(accent.copy(alpha = 0.24f)),
                        tint = ColorProvider(accent),
                        action = actionRunCallback<TogglePlayPauseAction>(),
                    )
                    Spacer(GlanceModifier.width(4.dp))
                    VectorTransportButton(
                        iconRes = R.drawable.ic_widget_next,
                        description = "Next track",
                        bg = style.surfaceVariant,
                        tint = style.textPrimary,
                        action = actionRunCallback<NextTrackAction>(),
                    )
                }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun VectorTransportButton(
        iconRes: Int,
        description: String,
        bg: ColorProvider,
        tint: ColorProvider,
        action: androidx.glance.action.Action,
    ) {
        Box(
            modifier = GlanceModifier
                .size(42.dp)
                .background(bg)
                .cornerRadius(21.dp)
                .semantics { contentDescription = description }
                .clickable(action),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                provider = ImageProvider(iconRes),
                contentDescription = description,
                colorFilter = ColorFilter.tint(tint),
                modifier = GlanceModifier.size(20.dp),
            )
        }
    }

    private suspend fun loadArtworkBitmap(context: Context, artworkUrl: String): Bitmap? {
        val clean = artworkUrl.trim()
        if (clean.isBlank()) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val req = ImageRequest.Builder(context).data(clean).size(160, 160).allowHardware(false).build()
                ((context.imageLoader.execute(req) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
            }.getOrNull()
        }
    }

    companion object {
        suspend fun refreshAll(context: Context) {
            runCatching { FaserfMediaGlanceWidget().updateAll(context.applicationContext) }
        }
    }
}

private fun dispatchMediaKeyFallback(context: Context, keyCode: Int) {
    runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }
}

class TogglePlayPauseAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val ctrl = FaserfPlaybackController.peekInstance()
        if (ctrl != null) ctrl.togglePlayPause() else dispatchMediaKeyFallback(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        FaserfMediaGlanceWidget.refreshAll(context)
    }
}

class NextTrackAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val ctrl = FaserfPlaybackController.peekInstance()
        if (ctrl != null) ctrl.skipNext() else dispatchMediaKeyFallback(context, KeyEvent.KEYCODE_MEDIA_NEXT)
        FaserfMediaGlanceWidget.refreshAll(context)
    }
}

class PrevTrackAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val ctrl = FaserfPlaybackController.peekInstance()
        if (ctrl != null) ctrl.skipPrevious() else dispatchMediaKeyFallback(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        FaserfMediaGlanceWidget.refreshAll(context)
    }
}

class FaserfMediaGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = FaserfMediaGlanceWidget()
}

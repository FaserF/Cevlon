package app.flick.tv.ambilight

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import androidx.palette.graphics.Palette
import app.flick.tv.home.DeniedArtworkAuthorities
import de.faserf.common.FaserfLogger

/**
 * 4-zone spatial color palette extracted from playing media artwork for DRM/HWC fallback.
 */
internal data class ArtworkPalette(
    val left: RgbColor,
    val top: RgbColor,
    val right: RgbColor,
    val bottom: RgbColor,
) {
    fun colorForZone(zone: de.faserf.ambilight.LampZone): RgbColor = when (zone) {
        de.faserf.ambilight.LampZone.LEFT -> left
        de.faserf.ambilight.LampZone.RIGHT -> right
        de.faserf.ambilight.LampZone.TOP, de.faserf.ambilight.LampZone.BEHIND_TV -> top
        de.faserf.ambilight.LampZone.BOTTOM, de.faserf.ambilight.LampZone.AMBIENT -> bottom
    }

    companion object {
        fun uniform(c: RgbColor): ArtworkPalette = ArtworkPalette(c, c, c, c)
    }
}

/**
 * Extracts a cached multi-zone RGB palette from the currently playing media session's
 * artwork so Ambilight falls back smoothly on DRM/black frames without washing everything amber.
 */
internal class MediaArtworkColorResolver(private val appContext: Context) {
    @Volatile private var lastArtworkKey = ""
    @Volatile private var lastArtworkPalette: ArtworkPalette? = null

    fun resolve(): RgbColor? = resolvePalette()?.top

    fun resolvePalette(): ArtworkPalette? = runCatching {
        val msm = appContext.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return null
        val cn = ComponentName(appContext.packageName, "de.faserf.hamqtt.LauncherNotificationListenerService")
        val controllers = msm.getActiveSessions(cn)
        val playing = controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: return null
        val md = playing.metadata ?: return null
        val key = "${playing.packageName}:${md.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()}"
        if (key == lastArtworkKey && lastArtworkPalette != null) return lastArtworkPalette
        val bmp: Bitmap = md.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            ?: run {
                val uriStr = md.getString(MediaMetadata.METADATA_KEY_ART_URI)
                    ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
                    ?: return null
                if (!DeniedArtworkAuthorities.isAllowed(uriStr)) return null
                val uri = Uri.parse(uriStr)
                if (uri.scheme == "content" || uri.scheme == "file") {
                    try {
                        appContext.contentResolver.openInputStream(uri)?.use(BitmapFactory::decodeStream)
                    } catch (err: Exception) {
                        DeniedArtworkAuthorities.recordDeniedIfPermissionError(uriStr, err) { auth ->
                            FaserfLogger.d("MediaArtworkColor", "Skipped non-exported artwork provider '$auth'")
                        }
                        null
                    }
                } else null
            } ?: return null
        val p = Palette.from(bmp).maximumColorCount(12).generate()
        val distinct = listOfNotNull(
            p.vibrantSwatch,
            p.darkVibrantSwatch,
            p.lightVibrantSwatch,
            p.dominantSwatch,
            p.mutedSwatch,
            p.darkMutedSwatch,
        ).map { s -> RgbColor((s.rgb shr 16) and 0xFF, (s.rgb shr 8) and 0xFF, s.rgb and 0xFF) }
            .fold(mutableListOf<RgbColor>()) { acc, c ->
                if (acc.none { ColorMath.deltaE76(it, c) < 12f }) acc.add(c)
                acc
            }
        if (distinct.isEmpty()) return null
        val palette = if (distinct.size >= 2) {
            ArtworkPalette(
                left = distinct[0],
                top = distinct.getOrElse(1) { distinct[0] },
                right = distinct.getOrElse(2) { distinct[1] },
                bottom = distinct.getOrElse(3) { distinct[0] },
            )
        } else {
            val base = distinct[0]
            val hsv = ColorMath.rgbToHsv(base)
            ArtworkPalette(
                left = ColorMath.hsvToRgb(hsv[0] - 25f, hsv[1], hsv[2]),
                top = base,
                right = ColorMath.hsvToRgb(hsv[0] + 25f, hsv[1], hsv[2]),
                bottom = base,
            )
        }
        lastArtworkKey = key
        lastArtworkPalette = palette
        palette
    }.getOrNull()
}

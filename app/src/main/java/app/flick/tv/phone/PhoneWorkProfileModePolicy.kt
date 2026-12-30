// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.VirtualAppCatalogueBuilder
import de.faserf.common.LauncherPreset

internal data class DrawerProfilePartitions(
    val primaryApps: List<AppEntry>,
    val workApps: List<AppEntry>,
    val privateApps: List<AppEntry>,
    val hasWorkTab: Boolean,
)

/** Returns the preset-implied default [PhoneWorkProfileMode]. */
internal fun defaultWorkProfileModeForPreset(activePresetId: String): PhoneWorkProfileMode =
    if (LauncherPreset.fromId(activePresetId) == LauncherPreset.FASERF_DEFAULT) {
        PhoneWorkProfileMode.DUPLICATE
    } else {
        PhoneWorkProfileMode.BUSINESS
    }

/** Partitions drawer apps for either Business (separate tab) or Duplicate (unified list) mode. */
internal fun partitionDrawerApps(
    apps: List<AppEntry>,
    hasWorkProfile: Boolean,
    mode: PhoneWorkProfileMode,
): DrawerProfilePartitions {
    val privateApps = apps.filter { it.isPrivateSpace }
    return if (mode == PhoneWorkProfileMode.DUPLICATE) {
        val merged = VirtualAppCatalogueBuilder.sortCatalogueAlpha(
            DuplicateMediaAppLabeler.disambiguateOriginalMediaApps(apps.filter { !it.isPrivateSpace }),
        )
        DrawerProfilePartitions(
            primaryApps = merged,
            workApps = emptyList(),
            privateApps = privateApps,
            hasWorkTab = false,
        )
    } else {
        val personal = VirtualAppCatalogueBuilder.sortCatalogueAlpha(
            DuplicateMediaAppLabeler.disambiguateOriginalMediaApps(apps.filter { !it.isWorkProfile && !it.isPrivateSpace }),
        )
        val work = VirtualAppCatalogueBuilder.sortCatalogueAlpha(apps.filter { it.isWorkProfile })
        DrawerProfilePartitions(
            primaryApps = personal,
            workApps = work,
            privateApps = privateApps,
            hasWorkTab = hasWorkProfile || work.isNotEmpty(),
        )
    }
}

/** Returns the localized label for work/cloned apps in search subtitles. */
internal fun workAppSubtitle(mode: PhoneWorkProfileMode, german: Boolean): String =
    when (mode) {
        PhoneWorkProfileMode.DUPLICATE -> if (german) "Duplikat" else "Clone"
        PhoneWorkProfileMode.BUSINESS -> if (german) "Arbeit" else "Work"
    }

/** Monet-tinted overlapping-squares clone badge marking cloned apps in Duplicate mode. */
@Composable
internal fun DuplicateAppBadge(
    ringColor: Color,
    modifier: Modifier = Modifier,
) {
    val containerColor = MaterialTheme.colorScheme.tertiaryContainer
    val iconTint = MaterialTheme.colorScheme.onTertiaryContainer
    val badgeLabel = stringResource(R.string.phone_popup_duplicate_badge)
    Box(
        modifier = modifier
            .size(18.dp)
            .clip(CircleShape)
            .background(containerColor, CircleShape)
            .border(1.5.dp, ringColor, CircleShape)
            .semantics { contentDescription = badgeLabel },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(11.dp)) {
            val w = size.width
            val h = size.height
            val tileCorner = CornerRadius(w * 0.15f, h * 0.15f)
            // Back (primary) app silhouette
            drawRoundRect(
                color = iconTint.copy(alpha = 0.58f),
                topLeft = Offset(w * 0.06f, h * 0.06f),
                size = Size(w * 0.58f, h * 0.58f),
                cornerRadius = tileCorner,
            )
            // Crisp cutout separating the front cloned tile from the back tile
            drawRoundRect(
                color = containerColor,
                topLeft = Offset(w * 0.27f, h * 0.27f),
                size = Size(w * 0.72f, h * 0.72f),
                cornerRadius = CornerRadius(w * 0.20f, h * 0.20f),
            )
            // Front (cloned) app silhouette
            drawRoundRect(
                color = iconTint,
                topLeft = Offset(w * 0.36f, h * 0.36f),
                size = Size(w * 0.58f, h * 0.58f),
                cornerRadius = tileCorner,
            )
        }
    }
}

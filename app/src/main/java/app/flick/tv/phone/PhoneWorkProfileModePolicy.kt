// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/** Monet-tinted "2" badge marking cloned apps in Duplicate mode. */
@Composable
internal fun DuplicateAppBadge(
    ringColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(18.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .border(1.5.dp, ringColor, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "2",
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            fontSize = 10.sp,
            lineHeight = 10.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

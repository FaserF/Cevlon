// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import app.flick.tv.apps.AppEntry
import de.faserf.designsystem.launcher.DynamicCalendarIconRenderer

private val CALENDAR_PACKAGES = setOf(
    "com.google.android.calendar",
    "com.android.calendar",
    "com.samsung.android.calendar",
    "com.simplemobiletools.calendar",
    "com.simplemobiletools.calendar.pro",
    "org.fossify.calendar",
    "ws.xsoh.etar",
)

fun isDynamicCalendarApp(entry: AppEntry): Boolean =
    entry.packageName.lowercase() in CALENDAR_PACKAGES

@Composable
fun DynamicCalendarIcon(
    shape: Shape,
    themed: Boolean,
    size: Dp,
    contentDesc: String,
    modifier: Modifier = Modifier,
) {
    DynamicCalendarIconRenderer(
        shape = shape,
        themed = themed,
        size = size,
        contentDesc = contentDesc,
        modifier = modifier,
    )
}

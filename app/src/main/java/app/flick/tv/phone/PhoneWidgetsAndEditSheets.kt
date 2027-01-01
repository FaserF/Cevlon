// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import app.flick.tv.R
import app.flick.tv.home.SmartWidgetId
import app.flick.tv.home.WidgetDataRepository
import app.flick.tv.home.widgetFallbackSubtitle
import app.flick.tv.home.widgetFallbackTitle
import app.flick.tv.home.widgetHealthAccent
import app.flick.tv.home.widgetIconFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ceil

/**
 * Zoomed-out Home Edit Overview bar (entered via empty long-press or pinch-in).
 */
@Composable
fun PhoneHomeEditBar(
    onWallpapers: () -> Unit,
    onWidgets: () -> Unit,
    onHomeSettings: () -> Unit,
    onAddPage: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(scheme.surfaceContainerHigh.copy(alpha = 0.94f))
            .border(1.dp, scheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(26.dp))
            .padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EditBarButton(Icons.Rounded.Wallpaper, stringResource(R.string.phone_pages_edit_wallpaper), onWallpapers)
        EditBarButton(Icons.Rounded.Widgets, stringResource(R.string.phone_pages_edit_widgets), onWidgets)
        EditBarButton(Icons.Rounded.Tune, stringResource(R.string.phone_pages_edit_settings), onHomeSettings)
        EditBarButton(Icons.Rounded.Add, stringResource(R.string.phone_pages_edit_add), onAddPage)
        EditBarButton(Icons.Rounded.Close, stringResource(R.string.phone_pages_edit_done), onDone)
    }
}

@Composable
private fun EditBarButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Icon(icon, contentDescription = label, tint = scheme.primary, modifier = Modifier.size(22.dp))
        Text(label, color = scheme.onSurface, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Unified bottom-sheet Widget Picker with 2 tabs:
 * 1) Smart Launcher Widgets (all 19 native widgets with live snapshot previews)
 * 2) System App Widgets (searchable OS AppWidgetProviderInfo list)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneWidgetPickerSheet(
    initialFilterPackage: String?,
    gridColumns: Int,
    gridRows: Int,
    onPickWidget: (AppWidgetProviderInfo, spanX: Int, spanY: Int) -> Unit,
    onDismiss: () -> Unit,
    onPickSmartWidget: ((widgetId: String, spanX: Int, spanY: Int) -> Unit)? = null,
    topHeaderActive: Boolean = false,
) {
    val context = LocalContext.current
    val german = LocalConfiguration.current.locales.get(0)?.language == "de"
    val board by WidgetDataRepository.state.collectAsState()
    var activeTab by remember(initialFilterPackage, onPickSmartWidget) {
        mutableIntStateOf(if (onPickSmartWidget != null && initialFilterPackage.isNullOrBlank()) 0 else 1)
    }
    val initialFilterLabel = remember(initialFilterPackage) {
        if (initialFilterPackage.isNullOrBlank()) ""
        else runCatching {
            val ai = context.packageManager.getApplicationInfo(initialFilterPackage, 0)
            context.packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault(initialFilterPackage)
    }
    var query by remember(initialFilterPackage) { mutableStateOf(initialFilterLabel) }
    val providers by produceState(initialValue = emptyList<AppWidgetProviderInfo>(), context) {
        value = withContext(Dispatchers.IO) {
            runCatching { AppWidgetManager.getInstance(context).installedProviders.orEmpty() }
                .getOrDefault(emptyList())
                .sortedBy { it.loadLabel(context.packageManager).lowercase() }
        }
    }
    val filteredOs = remember(providers, query, initialFilterPackage, initialFilterLabel) {
        val q = query.trim()
        when {
            q.isBlank() -> providers
            !initialFilterPackage.isNullOrBlank() && q.equals(initialFilterLabel, ignoreCase = true) -> providers.filter {
                it.provider.packageName == initialFilterPackage ||
                    it.loadLabel(context.packageManager).contains(q, ignoreCase = true)
            }
            else -> providers.filter {
                it.loadLabel(context.packageManager).contains(q, ignoreCase = true) ||
                    it.provider.packageName.contains(q, ignoreCase = true)
            }
        }
    }
    val filteredConsolidated = remember(query, german) {
        val q = query.trim()
        if (q.isBlank()) CONSOLIDATED_WIDGET_CATALOG
        else CONSOLIDATED_WIDGET_CATALOG.filter {
            (if (german) it.titleDe else it.titleEn).contains(q, ignoreCase = true) ||
                it.id.contains(q, ignoreCase = true)
        }
    }
    val filteredSmart = remember(query, german) {
        val q = query.trim()
        if (q.isBlank()) SmartWidgetId.entries
        else SmartWidgetId.entries.filter {
            widgetFallbackTitle(it, german).contains(q, ignoreCase = true) ||
                it.name.contains(q, ignoreCase = true)
        }
    }

    val scheme = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = scheme.surfaceContainerLow,
        contentColor = scheme.onSurface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.phone_widgets_title), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = scheme.onSurface)
            if (onPickSmartWidget != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    PickerTabPill(
                        label = if (german) "Smart Widgets (${SmartWidgetId.entries.size})" else "Smart Widgets (${SmartWidgetId.entries.size})",
                        selected = activeTab == 0,
                        onClick = { activeTab = 0 },
                        modifier = Modifier.weight(1f),
                    )
                    PickerTabPill(
                        label = if (german) "System-Widgets (${providers.size})" else "System Widgets (${providers.size})",
                        selected = activeTab == 1,
                        onClick = { activeTab = 1 },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(scheme.surfaceContainerHigh)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.Search, null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(stringResource(R.string.phone_widgets_filter_hint), color = scheme.onSurfaceVariant, fontSize = 14.sp)
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        cursorBrush = SolidColor(scheme.primary),
                        textStyle = TextStyle(color = scheme.onSurface, fontSize = 14.sp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (activeTab == 0 && onPickSmartWidget != null) {
                    items(filteredConsolidated, key = { "cons_${it.id}" }) { meta ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(scheme.primaryContainer.copy(alpha = 0.28f))
                                .border(1.dp, meta.accent.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
                                .clickable { onPickSmartWidget(meta.id, meta.defaultSpanX.coerceIn(1, gridColumns), meta.defaultSpanY); onDismiss() }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier.size(40.dp).clip(CircleShape).background(meta.accent.copy(alpha = 0.22f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(meta.icon, null, tint = meta.accent, modifier = Modifier.size(20.dp))
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(if (german) meta.titleDe else meta.titleEn, color = scheme.onSurface, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (german) meta.subtitleDe else meta.subtitleEn, color = scheme.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    items(filteredSmart, key = { "smart_${it.name}" }) { id ->
                        val snap = board.snapshots[id]
                        val accent = snap?.let { widgetHealthAccent(it.health) } ?: scheme.primary
                        val defaultSpan = de.faserf.common.widgets.WidgetPresentationPolicy
                            .defaultSpanFor(id.toSnapshotId(), gridColumns)
                        val defaultSpanX = defaultSpan.first.coerceIn(1, gridColumns)
                        val defaultSpanY = defaultSpan.second.coerceAtLeast(1)
                        val isRedundantTop = de.faserf.common.widgets.WidgetPresentationPolicy
                            .isRedundantOnPhoneHeader(id.toSnapshotId(), topHeaderActive = topHeaderActive)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(scheme.surfaceContainerHigh)
                                .clickable { onPickSmartWidget(id.name, defaultSpanX, defaultSpanY); onDismiss() }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier.size(40.dp).clip(CircleShape).background(accent.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center,
                            ) { Icon(widgetIconFor(id), null, tint = accent, modifier = Modifier.size(20.dp)) }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(widgetFallbackTitle(id, german), color = scheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text(
                                    if (isRedundantTop) {
                                        if (german) "Bereits oben in der Kopfzeile aktiv" else "Already shown at top"
                                    } else {
                                        snap?.headline?.takeIf(String::isNotBlank) ?: widgetFallbackSubtitle(id, german)
                                    },
                                    color = scheme.onSurfaceVariant,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                "${defaultSpanX}×$defaultSpanY",
                                color = accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(accent.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                } else {
                    items(filteredOs, key = { it.provider.flattenToShortString() }) { info ->
                        val label = remember(info) { info.loadLabel(context.packageManager) }
                        val appName = remember(info) {
                            runCatching {
                                val ai = context.packageManager.getApplicationInfo(info.provider.packageName, 0)
                                context.packageManager.getApplicationLabel(ai).toString()
                            }.getOrDefault(info.provider.packageName)
                        }
                        val spanX = remember(info, gridColumns) { ceil((info.minWidth / 72f)).toInt().coerceIn(1, gridColumns) }
                        val spanY = remember(info, gridRows) { ceil((info.minHeight / 116f)).toInt().coerceIn(1, gridRows) }
                        val previewBmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(initialValue = null, info) {
                            value = withContext(Dispatchers.IO) {
                                runCatching {
                                    info.loadPreviewImage(context, context.resources.displayMetrics.densityDpi)
                                        ?.toBitmap(120, 72)?.asImageBitmap()
                                }.getOrNull()
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(scheme.surfaceContainerHigh)
                                .clickable { onPickWidget(info, spanX, spanY); onDismiss() }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            val bmp = previewBmp
                            if (bmp != null) {
                                Image(bitmap = bmp, contentDescription = label, modifier = Modifier.size(width = 72.dp, height = 44.dp).clip(RoundedCornerShape(10.dp)))
                            } else {
                                Box(modifier = Modifier.size(width = 48.dp, height = 44.dp).clip(RoundedCornerShape(10.dp)).background(scheme.primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Widgets, null, tint = scheme.primary, modifier = Modifier.size(20.dp))
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(label, color = scheme.onSurface, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(appName, color = scheme.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text("${spanX}×$spanY", color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerTabPill(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) scheme.primaryContainer else scheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
    ) {
        Text(
            text = label,
            color = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

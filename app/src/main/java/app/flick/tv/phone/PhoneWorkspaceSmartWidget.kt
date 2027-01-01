// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.flick.tv.home.WidgetDataRepository
import de.faserf.common.widgets.WidgetHealth
import de.faserf.common.widgets.WidgetTileConfigCodec
import de.faserf.widgetui.FaserfWidgetStackHost
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Renders a declarative native [PhoneGridItem.SmartWidgetTile] directly inside the Phone grid
 * with live data, interactive inline controls, and OS AppWidget bind helpers.
 */
@Composable
fun SmartWidgetGridCard(
    tile: PhoneGridItem.SmartWidgetTile,
    isResizing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    widgetContext: PhoneSmartWidgetContext = PhoneSmartWidgetContext(),
    onLongClick: () -> Unit = onClick,
    onExitResize: () -> Unit = {},
    onOpenStudio: ((Int) -> Unit)? = null,
) {
    val tileConfig = remember(tile.configJson) { WidgetTileConfigCodec.decode(tile.configJson) }
    val board by WidgetDataRepository.state.collectAsState()
    if (tileConfig.stack.isStack) {
        val healthByEntry = remember(tileConfig.stack.entries, board.snapshots) {
            tileConfig.stack.entries.mapIndexedNotNull { idx, entry ->
                val smartId = PhoneSmartWidgetHelpers.parseSmartWidgetId(entry.widgetId) ?: return@mapIndexedNotNull null
                val snap = board.snapshots[smartId]
                val health = snap?.health ?: WidgetHealth.OFFLINE
                idx to health
            }.toMap()
        }
        FaserfWidgetStackHost(
            entries = tileConfig.stack.entries,
            smartRotate = tileConfig.stack.smartRotate && !isResizing,
            initialIndex = tileConfig.stack.activeIndex,
            healthByEntryIndex = healthByEntry,
            modifier = modifier,
        ) { _, entry ->
            val subTile = tile.copy(
                widgetId = entry.widgetId,
                titleOverride = entry.titleOverride.ifBlank { tile.titleOverride },
                configJson = WidgetTileConfigCodec.encode(
                    tileConfig.copy(
                        data = entry.dataBinding,
                        stack = de.faserf.common.widgets.WidgetStackConfig(),
                    ),
                ),
            )
            SmartWidgetM3Card(
                tile = subTile,
                widgetContext = widgetContext,
                isResizing = isResizing,
                onLongClick = onLongClick,
                onExitResize = onExitResize,
                onOpenStudio = onOpenStudio,
                modifier = Modifier.fillMaxSize(),
            )
        }
    } else {
        SmartWidgetM3Card(
            tile = tile,
            widgetContext = widgetContext,
            isResizing = isResizing,
            onLongClick = onLongClick,
            onExitResize = onExitResize,
            onOpenStudio = onOpenStudio,
            modifier = modifier,
        )
    }
}

@Composable
fun UnboundOsWidgetPlaceholder(
    provider: String,
    onTapBind: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = provider.substringAfterLast('/').removePrefix(".").ifBlank { "OS Widget" }
    Column(
        modifier = modifier
            .fillMaxSize()
            .clickable(onClick = onTapBind)
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Rounded.Widgets, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Text(
            text = "Tap to bind $label",
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Attempts silent binding (succeeds automatically if ADB `appwidget grantbind` was granted). */
fun trySilentBindOsWidget(context: Context, host: AppWidgetHost, providerFlat: String): Int? {
    val comp = ComponentName.unflattenFromString(providerFlat.trim()) ?: return null
    val mgr = AppWidgetManager.getInstance(context)
    val id = runCatching { host.allocateAppWidgetId() }.getOrNull() ?: return null
    val bound = runCatching { mgr.bindAppWidgetIdIfAllowed(id, comp) }.getOrDefault(false)
    return if (bound) id else {
        runCatching { host.deleteAppWidgetId(id) }
        null
    }
}

/**
 * Interactive OS AppWidget bind slot using [ActivityResultContracts.StartActivityForResult].
 * Persists the bound `appWidgetId` on `RESULT_OK` and deletes the allocated ID on cancel.
 */
@Composable
fun UnboundOsWidgetBindSlot(
    itemId: String,
    appWidgetId: Int,
    provider: String,
    widgetHost: AppWidgetHost,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var pendingBindId by remember(itemId) { mutableStateOf<Int?>(null) }
    val bindLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val id = pendingBindId
        pendingBindId = null
        if (id != null) {
            if (res.resultCode == Activity.RESULT_OK) {
                PhoneWorkspaceStore.get(context).update { st ->
                    st.copy(items = st.items.map {
                        if (it.id == itemId && it is PhoneGridItem.WidgetTile) it.copy(appWidgetId = id) else it
                    })
                }
            } else {
                runCatching { widgetHost.deleteAppWidgetId(id) }
            }
        }
    }
    LaunchedEffect(itemId, provider, appWidgetId) {
        if (appWidgetId < 0) {
            val autoBound = trySilentBindOsWidget(context, widgetHost, provider)
            if (autoBound != null) {
                PhoneWorkspaceStore.get(context).update { st ->
                    st.copy(items = st.items.map {
                        if (it.id == itemId && it is PhoneGridItem.WidgetTile) it.copy(appWidgetId = autoBound) else it
                    })
                }
            }
        }
    }
    UnboundOsWidgetPlaceholder(
        provider = provider,
        onTapBind = {
            val comp = ComponentName.unflattenFromString(provider.trim()) ?: return@UnboundOsWidgetPlaceholder
            val id = runCatching { widgetHost.allocateAppWidgetId() }.getOrNull() ?: return@UnboundOsWidgetPlaceholder
            pendingBindId = id
            val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, comp)
            runCatching { bindLauncher.launch(intent) }.onFailure {
                pendingBindId = null
                runCatching { widgetHost.deleteAppWidgetId(id) }
            }
        },
        modifier = modifier,
    )
}

/**
 * Clean M3 Expressive resize frame with 4 interactive edge handles (drag or tap to resize)
 * and a compact floating top-end toolbar (`Remove` + `Done`) so widget body text stays legible.
 */
@Composable
internal fun WidgetResizeFrame(
    onGrowX: () -> Unit,
    onShrinkX: () -> Unit,
    onGrowY: () -> Unit,
    onShrinkY: () -> Unit,
    onRemove: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    onCustomize: (() -> Unit)? = null,
    onStack: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val stepPx = with(LocalDensity.current) { 52.dp.toPx() }
    val shape = RoundedCornerShape(24.dp)

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(5.dp)
            .border(2.dp, cs.primary, shape),
    ) {
        EdgeResizeHandle(
            horizontal = false,
            onStepPositive = onGrowX,
            onStepNegative = onShrinkX,
            stepPx = stepPx,
            onTap = onGrowX,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 2.dp),
        )
        EdgeResizeHandle(
            horizontal = false,
            onStepPositive = onShrinkX,
            onStepNegative = onGrowX,
            stepPx = stepPx,
            onTap = onShrinkX,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 2.dp),
        )
        EdgeResizeHandle(
            horizontal = true,
            onStepPositive = onGrowY,
            onStepNegative = onShrinkY,
            stepPx = stepPx,
            onTap = onGrowY,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp),
        )
        EdgeResizeHandle(
            horizontal = true,
            onStepPositive = onShrinkY,
            onStepNegative = onGrowY,
            stepPx = stepPx,
            onTap = onShrinkY,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 2.dp),
        )
        WidgetResizeToolbar(
            onCustomize = onCustomize,
            onStack = onStack,
            onRemove = onRemove,
            onDone = onDone,
            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
        )
    }
}

@Composable
private fun EdgeResizeHandle(
    horizontal: Boolean,
    onStepPositive: () -> Unit,
    onStepNegative: () -> Unit,
    stepPx: Float,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var accum by remember { mutableFloatStateOf(0f) }
    val pillW = if (horizontal) 36.dp else 6.dp
    val pillH = if (horizontal) 6.dp else 36.dp
    Box(
        modifier = modifier
            .size(width = if (horizontal) 52.dp else 20.dp, height = if (horizontal) 20.dp else 52.dp)
            .clickable(onClick = onTap)
            .pointerInput(stepPx) {
                detectDragGestures(
                    onDragStart = { accum = 0f },
                    onDragEnd = { accum = 0f },
                    onDragCancel = { accum = 0f },
                ) { change, dragAmount ->
                    change.consume()
                    accum += if (horizontal) dragAmount.y else dragAmount.x
                    if (accum >= stepPx) {
                        accum -= stepPx
                        onStepPositive()
                    } else if (accum <= -stepPx) {
                        accum += stepPx
                        onStepNegative()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(pillW)
                .height(pillH)
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.primary)
                .border(1.dp, Color.White.copy(alpha = 0.6f), RoundedCornerShape(999.dp)),
        )
    }
}

@Composable
private fun WidgetResizeToolbar(
    onCustomize: (() -> Unit)?,
    onStack: (() -> Unit)?,
    onRemove: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(cs.surfaceContainerHighest.copy(alpha = 0.96f))
            .border(1.dp, cs.outlineVariant.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
            .padding(horizontal = 4.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onCustomize != null) {
            Box(
                modifier = Modifier
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .clickable(onClick = onCustomize),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(30.dp).clip(RoundedCornerShape(999.dp)).background(cs.secondaryContainer), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Tune, contentDescription = "Customize", tint = cs.onSecondaryContainer, modifier = Modifier.size(15.dp))
                }
            }
        }
        if (onStack != null) {
            Box(
                modifier = Modifier
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .clickable(onClick = onStack),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(30.dp).clip(RoundedCornerShape(999.dp)).background(cs.secondaryContainer), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Layers, contentDescription = "Stack", tint = cs.onSecondaryContainer, modifier = Modifier.size(15.dp))
                }
            }
        }
        Box(
            modifier = Modifier
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(30.dp).clip(RoundedCornerShape(999.dp)).background(cs.errorContainer), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove", tint = cs.onErrorContainer, modifier = Modifier.size(16.dp))
            }
        }
        Box(
            modifier = Modifier
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .clickable(onClick = onDone)
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(cs.primary).padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(Icons.Rounded.Check, contentDescription = "Done", tint = cs.onPrimary, modifier = Modifier.size(14.dp))
                Text("Done", color = cs.onPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) // i18n-ignore
            }
        }
    }
}

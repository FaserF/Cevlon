// SPDX-License-Identifier: MIT
package app.flick.tv.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import de.faserf.designsystem.tokens.FaserfDarkColors

@Composable
internal fun TvAllAppsTile(
    app: AppEntry,
    tileWidth: Dp,
    isPinned: Boolean,
    shouldRequestInitialFocus: Boolean,
    interactive: Boolean,
    windowFocused: Boolean,
    canManage: Boolean,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    var placed by remember { mutableStateOf(false) }
    if (shouldRequestInitialFocus) {
        LaunchedEffect(placed, interactive, windowFocused) {
            if (placed && interactive && windowFocused) {
                if (runCatching { focus.requestFocus() }.isSuccess) onFocused()
                else {
                    kotlinx.coroutines.delay(50L)
                    if (runCatching { focus.requestFocus() }.isSuccess) onFocused()
                }
            }
        }
    }
    Column(
        modifier = Modifier.width(tileWidth),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box {
            AppCard(
                app = app,
                compact = false,
                tileWidth = tileWidth,
                modifier = Modifier
                    .focusRequester(focus)
                    .onPlaced { placed = true }
                    .onFocusChanged { if (it.isFocused && interactive && windowFocused) onFocused() },
                onClick = onClick,
                onLongClick = if (canManage) onLongClick else null,
            )
            if (isPinned) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(18.dp)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.87f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.PushPin,
                        stringResource(R.string.all_apps_pinned_cd),
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(11.dp),
                    )
                }
            }
        }
        Text(
            app.name,
            style = MaterialTheme.typography.labelMedium,
            color = FaserfDarkColors.Text,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
        )
    }
}

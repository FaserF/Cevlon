// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.apps

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import androidx.compose.ui.res.stringResource
import app.flick.tv.R

/**
 * Fullscreen Android TV overlay that renders a streamed Linux-exclusive app from the paired
 * Cevlon Linux / HA Companion (`:8765`), forwards D-pad/OK/Back remote keys live, and offers
 * a 1-click jump to native HDMI (4K60 zero-overhead).
 */
@Composable
fun LinuxRemoteAppStreamOverlay(
    shortcut: LinuxExclusiveAppShortcut,
    streamUrl: String,
    onRemoteKey: (String) -> Unit,
    onSwitchToHdmi: (String) -> Unit,
    onClose: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyUp) return@onPreviewKeyEvent false
                when (ev.key) {
                    Key.DirectionUp -> { onRemoteKey("DPAD_UP"); true }
                    Key.DirectionDown -> { onRemoteKey("DPAD_DOWN"); true }
                    Key.DirectionLeft -> { onRemoteKey("DPAD_LEFT"); true }
                    Key.DirectionRight -> { onRemoteKey("DPAD_RIGHT"); true }
                    Key.DirectionCenter, Key.Enter -> { onRemoteKey("SELECT"); true }
                    Key.Back, Key.Escape -> { onClose(); true }
                    else -> false
                }
            },
    ) {
        AsyncImage(
            model = streamUrl,
            contentDescription = shortcut.title,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(24.dp)
                .background(Color(0xCC0B101A), RoundedCornerShape(999.dp))
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("${shortcut.title} · Live from ${shortcut.deviceName}", style = MaterialTheme.typography.labelLarge, color = Color.White)
            Button(
                onClick = { onSwitchToHdmi(shortcut.hdmiInput) },
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0A0E17)),
                shape = RoundedCornerShape(999.dp),
            ) {
                Text("Switch to ${shortcut.hdmiInput.uppercase()} (4K60)")
            }
            OutlinedButton(onClick = onClose, shape = RoundedCornerShape(999.dp)) {
                Text(stringResource(R.string.ui_close), color = Color.White)
            }
        }
    }
}

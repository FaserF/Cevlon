// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import de.faserf.cast.discovery.CastDiscoverySource
import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cast.handoff.HandoffDeviceCategory
import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.cast.protocol.CastProtocol
import de.faserf.common.M3ExpressiveTokens

internal data class ParsedManualHost(val host: String, val port: Int)

internal fun parseManualHandoffHost(
    rawInput: String,
    defaultPort: Int = CastProtocol.DEFAULT_PORT,
): ParsedManualHost? {
    val trimmed = rawInput.trim()
        .removePrefix("http://")
        .removePrefix("https://")
        .removePrefix("ws://")
        .removePrefix("wss://")
        .substringBefore('/')
    if (trimmed.isBlank()) return null
    val host: String
    val port: Int
    if (trimmed.startsWith('[')) {
        val close = trimmed.indexOf(']')
        if (close <= 1) return null
        host = trimmed.substring(1, close).trim()
        val tail = trimmed.substring(close + 1)
        port = if (tail.startsWith(':')) tail.substring(1).toIntOrNull()?.takeIf { it in 1..65535 } ?: defaultPort else defaultPort
    } else if (trimmed.count { it == ':' } == 1) {
        host = trimmed.substringBefore(':').trim()
        port = trimmed.substringAfter(':').toIntOrNull()?.takeIf { it in 1..65535 } ?: defaultPort
    } else {
        host = trimmed
        port = defaultPort
    }
    if (host.isBlank() || host.any { it.isWhitespace() }) return null
    return ParsedManualHost(host = host, port = port)
}

internal fun registerManualHandoffHost(
    discovery: NsdCastDiscovery,
    rawHost: String,
): HandoffTarget? {
    val parsed = parseManualHandoffHost(rawHost) ?: return null
    val id = "manual:${parsed.host}:${parsed.port}"
    val announcement = CastServiceAnnouncement(
        id = id,
        name = parsed.host,
        host = parsed.host,
        port = parsed.port,
        wsPath = CastProtocol.DEFAULT_WS_PATH,
        capabilities = NsdCastDiscovery.DEFAULT_CAPABILITIES,
        deviceType = "receiver",
        source = CastDiscoverySource.MANUAL,
    )
    discovery.registry.upsert(announcement)
    return HandoffTarget(
        id = id,
        name = parsed.host,
        protocol = HandoffProtocol.FASERF_PEER,
        category = HandoffDeviceCategory.TV_DISPLAY,
        host = parsed.host,
        port = parsed.port,
        supportsAudio = true,
        supportsVideo = true,
        isPaired = false,
        isOnline = true,
    )
}

/**
 * Compact manual host/IP connect row shown inside [UniversalHandoffSheetHost]
 * so users can connect to a receiver even when mDNS/SSDP is blocked on a subnet.
 */
@Composable
internal fun UniversalHandoffManualEntry(
    onConnect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var manualHost by remember { mutableStateOf("") }
    val submit: () -> Unit = {
        val value = manualHost.trim()
        if (value.isNotEmpty()) {
            onConnect(value)
        }
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp),
            color = Color(0x14FFFFFF),
            border = BorderStroke(1.dp, Color(0x28FFFFFF)),
        ) {
            Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                if (manualHost.isEmpty()) {
                    Text(
                        text = "Host or IP (e.g. host:8090)",
                        color = Color(0x78CBD5E1),
                        fontSize = 12.sp,
                    )
                }
                BasicTextField(
                    value = manualHost,
                    onValueChange = { manualHost = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                    cursorBrush = SolidColor(M3ExpressiveTokens.AccentPrimary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.fillMaxWidth().background(Color.Transparent),
                )
            }
        }
        Button(
            onClick = submit,
            enabled = manualHost.isNotBlank(),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = M3ExpressiveTokens.AccentPrimary,
                contentColor = M3ExpressiveTokens.SurfaceBase,
                disabledContainerColor = Color(0x28FFFFFF),
                disabledContentColor = Color(0x78CBD5E1),
            ),
        ) {
            Text(stringResource(R.string.handoff_connect_cta), fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

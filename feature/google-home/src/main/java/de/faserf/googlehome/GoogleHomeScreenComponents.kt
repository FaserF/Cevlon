// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.googlehome

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.VoiceChat
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.designsystem.components.FaserfPromptCard

@Composable
internal fun AskHomeBar(
    prompt: String,
    onPromptChange: (String) -> Unit,
    voiceEnabled: Boolean,
    isListening: Boolean,
    responseText: String,
    onSubmit: () -> Unit,
    onVoice: () -> Unit,
    onLive: () -> Unit,
    onLens: () -> Unit,
) {
    FaserfPromptCard(
        title = stringResource(R.string.google_home_gemini_title),
        titleIcon = Icons.Rounded.AutoAwesome,
        prompt = prompt,
        onPromptChange = onPromptChange,
        placeholder = stringResource(R.string.google_home_ask_placeholder),
        onSubmit = onSubmit,
        accentColor = M3ExpressiveTokens.AccentPrimary,
        isListening = voiceEnabled && isListening,
        onVoice = if (voiceEnabled) onVoice else null,
        voiceContentDescription = stringResource(if (isListening) R.string.google_home_listening else R.string.google_home_mic),
        submitContentDescription = stringResource(R.string.google_home_ask),
        responseText = responseText,
        responseColor = M3ExpressiveTokens.AccentSecondary,
        quickActions = if (voiceEnabled) {
            {
                AssistChip(
                    onClick = onLive,
                    label = { Text(stringResource(R.string.google_home_live), maxLines = 1) },
                    leadingIcon = { Icon(Icons.Rounded.VoiceChat, contentDescription = null) },
                )
                AssistChip(
                    onClick = onLens,
                    label = { Text(stringResource(R.string.google_home_camera_lens), maxLines = 1) },
                    leadingIcon = { Icon(Icons.Rounded.PhotoCamera, contentDescription = null) },
                )
            }
        } else {
            null
        },
    )
}

@Composable
internal fun HomeBriefCard(brief: HomeBriefSummary, events: List<CameraEventEntry>, highlightEventId: String? = null) {
    Surface(
        shape = RoundedCornerShape(M3ExpressiveTokens.RadiusLg),
        color = M3ExpressiveTokens.SurfaceContainerLow,
        border = BorderStroke(1.dp, M3ExpressiveTokens.GlassHairline),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(brief.headline, color = M3ExpressiveTokens.OnSurface, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            if (events.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(events.take(8), key = { it.id }) { ev ->
                        val isHl = highlightEventId == ev.id
                        Surface(
                            shape = RoundedCornerShape(M3ExpressiveTokens.RadiusSm),
                            color = M3ExpressiveTokens.SurfaceContainerHigh,
                            border = if (isHl) BorderStroke(2.dp, M3ExpressiveTokens.AccentPrimary) else null,
                        ) {
                            Column(modifier = Modifier.width(200.dp).padding(10.dp)) {
                                Text(ev.deviceName, color = M3ExpressiveTokens.AccentPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text(ev.summary, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DeviceTraitRow(device: GoogleHomeDevice, highlighted: Boolean = false, onCommand: (GoogleHomeCommand) -> Unit) {
    Surface(
        shape = RoundedCornerShape(M3ExpressiveTokens.RadiusMd),
        color = M3ExpressiveTokens.SurfaceContainer,
        border = BorderStroke(if (highlighted) 2.dp else 1.dp, if (highlighted) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.GlassHairline),
    ) {
        Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(modifier = Modifier.weight(1f)) {
                Text(device.name, color = M3ExpressiveTokens.OnSurface, fontWeight = FontWeight.SemiBold)
                Text(device.type.wireName.uppercase(), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                device.trait<GoogleHomeTrait.Camera>()?.let { cam ->
                    OutlinedButton(onClick = {
                        UniversalHandoffBridgeHost.instance?.requestHandoff(
                            UniversalHandoffPayload(
                                kind = HandoffContentKind.CAMERA_STREAM,
                                title = device.name,
                                subtitle = device.type.wireName.uppercase(),
                                streamUrl = cam.streamUrl.orEmpty(),
                                contentType = "application/x-mpegURL",
                                itemId = device.id,
                                isPlaying = true,
                                virtualAppId = "google_home",
                            ),
                            device.name,
                        )
                    }) { Text(stringResource(R.string.gh_cast_cam)) }
                }
                device.trait<GoogleHomeTrait.OnOff>()?.let { onOff ->
                    Button(onClick = { onCommand(GoogleHomeCommand(device.id, "on_off", if (onOff.isOn) "turn_off" else "turn_on")) }) {
                        Text(stringResource(if (onOff.isOn) R.string.google_home_on else R.string.google_home_off))
                    }
                }
                device.trait<GoogleHomeTrait.Lock>()?.let { lock ->
                    OutlinedButton(onClick = { onCommand(GoogleHomeCommand(device.id, "lock", if (lock.isLocked) "unlock" else "lock")) }) {
                        Text(stringResource(if (lock.isLocked) R.string.google_home_locked else R.string.google_home_unlocked))
                    }
                }
                device.trait<GoogleHomeTrait.Thermostat>()?.let { t ->
                    OutlinedButton(onClick = {
                        val next = (t.targetCelsius + 0.5).coerceAtMost(30.0)
                        onCommand(GoogleHomeCommand(device.id, "thermostat", "set_temperature", mapOf("celsius" to next.toString())))
                    }) { Text("${t.targetCelsius}°C +") }
                }
            }
        }
    }
}

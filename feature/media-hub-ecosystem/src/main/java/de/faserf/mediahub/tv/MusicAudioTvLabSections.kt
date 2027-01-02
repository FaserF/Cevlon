package de.faserf.mediahub.tv

import de.faserf.mediahub.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import de.faserf.mediahub.service.MusicOfflineCacheProvider
import de.faserf.mediahub.service.OfflineStorageSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import de.faserf.common.EcosystemConfigStore
import de.faserf.mediacore.engine.KaraokeMode
import de.faserf.mediacore.engine.TransitionStyle
import de.faserf.mediahub.controller.MediaHubDspEngine
import de.faserf.mediahub.controller.OnnxAudioSeparationProvider
import de.faserf.mediahub.controller.applyAutoEqProfile
import de.faserf.mediahub.controller.applyDspScene
import de.faserf.mediahub.controller.updateAudioLab
import de.faserf.mediahub.MediaHubAudioPrefs
import de.faserf.mediahub.MediaHubEcosystemClient
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.NativePlayerUiState
import de.faserf.mediahub.controller.PlaybackOutputMode
import de.faserf.mediahub.controller.castToDevice
import de.faserf.mediahub.controller.createTogetherRoom
import de.faserf.mediahub.controller.joinTogetherRoom
import de.faserf.mediahub.controller.refreshExtensions
import de.faserf.mediahub.controller.refreshTogetherRooms
import de.faserf.mediahub.controller.toggleExtension
import de.faserf.mediahub.controller.updateAllExtensions
import kotlinx.coroutines.launch
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

@Composable
internal fun ExtensionsSection(ui: NativePlayerUiState, controller: FaserfPlaybackController, onOpenAdminWeb: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionChip("Refresh", onClick = controller::refreshExtensions)
            ActionChip("Update All", onClick = controller::updateAllExtensions)
            ActionChip("Admin WebView", onClick = onOpenAdminWeb)
        }
        if (ui.extensions.isEmpty()) {
            Text(ui.catalogError.ifBlank { "No plugins reported by Media Hub." }, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 13.sp)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ui.extensions.forEach { ext ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.40f)).padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text("${ext.name}  v${ext.version}", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(if (ext.updateAvailable) "Update available" else ext.id, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp)
                        }
                        ActionChip(if (ext.enabled) "Enabled" else "Disabled", selected = ext.enabled) { controller.toggleExtension(ext.id, !ext.enabled) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AudioLabSection(
    ui: NativePlayerUiState,
    controller: FaserfPlaybackController,
    configStore: EcosystemConfigStore? = null,
) {
    val scope = rememberCoroutineScope()
    val client = remember(configStore) { configStore?.let(::MediaHubEcosystemClient) }
    var audioPrefs by remember(configStore) {
        mutableStateOf(
            MediaHubAudioPrefs(
                crossfadeSeconds = configStore?.current?.crossfadeSeconds ?: 4,
                djMixEnabled = configStore?.current?.djMixEnabled ?: false,
                gaplessPreload = configStore?.current?.gaplessPreload ?: true,
                normalizeVolume = configStore?.current?.normalizeVolume ?: true,
            ),
        )
    }
    var syncNote by remember { mutableStateOf("") }

    LaunchedEffect(client) {
        client?.fetchAudioPrefs()?.let { audioPrefs = it }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.media_audio_dj_automix), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    if (syncNote.isNotBlank()) Text(syncNote, color = FaserfDarkColors.Info, fontSize = 11.sp)
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        ActionChip("Crossfade ${audioPrefs.crossfadeSeconds}s", selected = audioPrefs.crossfadeSeconds > 0) {
                            val steps = listOf(0, 2, 4, 6, 8, 12)
                            val next = audioPrefs.copy(crossfadeSeconds = steps[(steps.indexOf(audioPrefs.crossfadeSeconds) + 1) % steps.size])
                            audioPrefs = next
                            client?.let { c -> scope.launch { syncNote = if (c.pushAudioPrefs(next)) "Synced to Media Hub" else "Saved locally" } }
                        }
                    }
                    item {
                        ActionChip(if (audioPrefs.djMixEnabled) "DJ AutoMix: ON" else "DJ AutoMix: OFF", selected = audioPrefs.djMixEnabled) {
                            val next = audioPrefs.copy(djMixEnabled = !audioPrefs.djMixEnabled)
                            audioPrefs = next
                            controller.setTransitionStyle(if (next.djMixEnabled) TransitionStyle.SMART else TransitionStyle.FADE)
                            client?.let { c -> scope.launch { syncNote = if (c.pushAudioPrefs(next)) "DJ AutoMix synced" else "Saved locally" } }
                        }
                    }
                    item {
                        ActionChip(if (audioPrefs.gaplessPreload) "Gapless: ON" else "Gapless: OFF", selected = audioPrefs.gaplessPreload) {
                            val next = audioPrefs.copy(gaplessPreload = !audioPrefs.gaplessPreload)
                            audioPrefs = next
                            client?.let { c -> scope.launch { c.pushAudioPrefs(next) } }
                        }
                    }
                    item {
                        ActionChip(if (audioPrefs.normalizeVolume) "Normalize: ON" else "Normalize: OFF", selected = audioPrefs.normalizeVolume) {
                            val next = audioPrefs.copy(normalizeVolume = !audioPrefs.normalizeVolume)
                            audioPrefs = next
                            client?.let { c -> scope.launch { c.pushAudioPrefs(next) } }
                        }
                    }
                }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.media_output_target), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(PlaybackOutputMode.entries, key = { it.name }) { m -> ActionChip(m.label, selected = ui.outputMode == m) { controller.setOutputMode(m) } }
                    items(ui.castDevices, key = { it.id }) { d -> ActionChip("Cast: ${d.name}") { controller.castToDevice(d.id) } }
                }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.media_dj_transition), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(TransitionStyle.entries, key = { it.name }) { st -> ActionChip(st.name, selected = ui.transitionStyle == st) { controller.setTransitionStyle(st) } }
                }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.media_eq_preset), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(FaserfPlaybackController.EQ_PRESETS, key = { it.name }) { p -> ActionChip(p.name, selected = ui.eqPreset.name == p.name) { controller.setEqPreset(p) } }
                }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.mediahub_dsp_scenes_24), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(MediaHubDspEngine.DSP_SCENES, key = { it.id }) { scene ->
                        ActionChip(scene.name, selected = ui.audioLab.dspSceneId == scene.id) {
                            controller.applyDspScene(scene.id)
                        }
                    }
                }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.mediahub_autoeq_headphones), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(MediaHubDspEngine.AUTO_EQ_PROFILES, key = { it.id }) { prof ->
                        ActionChip("${prof.brand} ${prof.modelName}", selected = ui.audioLab.autoEqProfileId == prof.id) {
                            controller.applyAutoEqProfile(prof.id)
                        }
                    }
                }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            item(key = "karaoke_lbl") {
                Text(stringResource(R.string.mediahub_karaoke_label), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            items(KaraokeMode.entries, key = { "karaoke_${it.name}" }) { mode ->
                val eff = OnnxAudioSeparationProvider.resolveMode(mode)
                ActionChip(MediaHubDspEngine.formatKaraokeLabel(eff), selected = ui.audioLab.karaokeMode == mode) {
                    controller.updateAudioLab { it.copy(karaokeMode = mode, vocalSuppress = mode != KaraokeMode.OFF) }
                }
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            items(listOf(0.75f, 1.0f, 1.25f, 1.5f), key = { "spd_$it" }) { spd ->
                ActionChip("${spd}x", selected = ui.playbackSpeed == spd) { controller.setSpeedAndPitch(spd, ui.playbackPitch) }
            }
            item(key = "skip_silence") {
                ActionChip(if (ui.skipSilence) "Skip Silence: ON" else "Skip Silence: OFF", selected = ui.skipSilence) { controller.setSkipSilence(!ui.skipSilence) }
            }
        }
        val tvCtx = LocalContext.current
        var cacheSnap by remember { mutableStateOf<OfflineStorageSnapshot?>(null) }
        var cacheSeq by remember { mutableStateOf(0) }
        LaunchedEffect(cacheSeq) {
            cacheSnap = withContext(Dispatchers.IO) { MusicOfflineCacheProvider.inspectStorageSnapshot(tvCtx) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                cacheSnap?.let { "Offline Cache: ${OfflineStorageSnapshot.formatMb(it.usedBytes)} / ${OfflineStorageSnapshot.formatBudgetMb(it.budgetBytes)}" } ?: "Offline Cache: …",
                color = M3ExpressiveTokens.OnSurfaceSubtle,
                fontSize = 12.sp,
            )
            ActionChip("Clear Unpinned") {
                scope.launch {
                    val removed = withContext(Dispatchers.IO) { MusicOfflineCacheProvider.clearUnpinnedCache(tvCtx) }
                    syncNote = "Cleared $removed unpinned item(s)"
                    cacheSeq++
                }
            }
        }
        TvAudioLabParityRow(controller = controller)
    }
}

@Composable
internal fun TogetherSection(ui: NativePlayerUiState, controller: FaserfPlaybackController) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionChip("Create Room") { controller.createTogetherRoom("Living Room") }
            ActionChip("Refresh Rooms", onClick = controller::refreshTogetherRooms)
            if (ui.togetherRoomCode.isNotBlank()) Text("Active: ${ui.togetherRoomCode}", color = M3ExpressiveTokens.AccentPrimary, fontSize = 13.sp)
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(ui.togetherRooms, key = { it.id }) { room -> ActionChip("${room.name} (${room.members})") { controller.joinTogetherRoom(room.id) } }
        }
    }
}

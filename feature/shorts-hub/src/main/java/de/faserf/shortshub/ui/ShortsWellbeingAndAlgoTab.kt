// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.notify.HumanDurationFormatter
import de.faserf.pwaengine.EmergencyMediaService
import de.faserf.shorts.ShortProvider
import de.faserf.shorts.ShortsProviderMode
import de.faserf.shortshub.R
import de.faserf.shortshub.ShortsHubController
import de.faserf.shortshub.ShortsHubUiState
import de.faserf.wellbeing.WellbeingPreset

/** Wellbeing controls (all opt-in), "My Algorithm" vector inspector, and Provider login toggles. */
@Composable
fun ShortsWellbeingAndAlgoTab(
    controller: ShortsHubController,
    state: ShortsHubUiState,
    onOpenCentralWellbeing: (() -> Unit)? = null,
    onRequestProviderLogin: (ShortProvider) -> Unit,
) {
    val p = state.policy
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val isDe = LocalConfiguration.current.locales.get(0)?.language.equals("de", ignoreCase = true)
        val todayDur = HumanDurationFormatter.formatSeconds(state.usage.watchedSecToday.toLong(), isGerman = isDe)
        Text(stringResource(R.string.shorts_wellbeing_title), style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.Bold)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (isDe) "Heute: $todayDur · ${state.usage.itemsWatchedToday} Shorts" else "Today: $todayDur · ${state.usage.itemsWatchedToday} shorts",
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
            if (onOpenCentralWellbeing != null) {
                TextButton(onClick = onOpenCentralWellbeing) { Text(stringResource(R.string.shorts_all_wellbeing_settings), maxLines = 1, softWrap = false) }
            }
        }

        // 1-Tap Presets
        SectionCard("Presets (100% Opt-in)") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !p.dailyLimitEnabled && !p.sessionLimitEnabled && !p.quietWindowsEnabled, onClick = { controller.applyPreset(WellbeingPreset.OFF) }, label = { Text(stringResource(R.string.shorts_preset_off)) })
                FilterChip(selected = p.dailyLimitEnabled && p.dailyMaxMinutes == 20, onClick = { controller.applyPreset(WellbeingPreset.MINDFUL) }, label = { Text(stringResource(R.string.shorts_preset_mindful)) })
                FilterChip(selected = p.dailyLimitEnabled && p.dailyMaxMinutes == 10, onClick = { controller.applyPreset(WellbeingPreset.STRICT) }, label = { Text(stringResource(R.string.shorts_preset_strict)) })
            }
            state.usage.pendingPolicyChange?.let { pending ->
                val minsLeft = (((pending.effectiveAtMs - System.currentTimeMillis()).coerceAtLeast(0L)) / 60_000L).toInt()
                val leftText = HumanDurationFormatter.formatMinutes(minsLeft, isGerman = isDe)
                Text(
                    if (isDe) "Lockerung aktiv in $leftText" else "Commitment Lock: loosening scheduled in $leftText",
                    color = MaterialTheme.colorScheme.tertiary,
                    fontSize = 12.sp,
                )
                TextButton(onClick = { controller.cancelPendingPolicyChange() }) { Text(stringResource(R.string.shorts_cancel_pending_change)) }
            }
        }

        // Regulation Toggles
        SectionCard(if (isDe) "Limits & Reibung" else "Limits & Friction") {
            val dailyDur = HumanDurationFormatter.formatMinutes(p.dailyMaxMinutes, isDe)
            val sessionDur = HumanDurationFormatter.formatMinutes(p.sessionMaxMinutes, isDe)
            val cooldownDur = HumanDurationFormatter.formatSeconds(p.sessionCooldownSec.toLong(), isDe)
            val delayDur = HumanDurationFormatter.formatSeconds(p.startDelaySec.toLong(), isDe)
            val patienceDur = HumanDurationFormatter.formatSeconds(p.friction.patienceDurationSec.toLong(), isDe)
            val commitDur = HumanDurationFormatter.formatMinutes(p.friction.commitmentCooldownMinutes, isDe)
            ToggleRow(
                if (isDe) "Tageslimit ($dailyDur / ${p.dailyMaxItems} Shorts)" else "Daily limit ($dailyDur / ${p.dailyMaxItems} shorts)",
                p.dailyLimitEnabled,
            ) { controller.requestPolicyChange(p.copy(dailyLimitEnabled = it)) }
            ToggleRow(
                if (isDe) "Sitzungslimit ($sessionDur, $cooldownDur Pause)" else "Session limit ($sessionDur, $cooldownDur pause)",
                p.sessionLimitEnabled,
            ) { controller.requestPolicyChange(p.copy(sessionLimitEnabled = it)) }
            ToggleRow(
                if (isDe) "Startverzögerung ($delayDur Atempause)" else "Start delay ($delayDur breath)",
                p.startDelayEnabled,
            ) { controller.requestPolicyChange(p.copy(startDelayEnabled = it)) }
            ToggleRow(
                if (isDe) "Mikropausen (alle ${p.microBreakEveryItems} Shorts)" else "Micro-breaks (every ${p.microBreakEveryItems} shorts)",
                p.microBreakEnabled,
            ) { controller.requestPolicyChange(p.copy(microBreakEnabled = it)) }
            ToggleRow(
                if (isDe) "Ruhezeit / Schlafenszeit" else "Quiet window / Bedtime",
                p.quietWindowsEnabled,
            ) { controller.requestPolicyChange(p.copy(quietWindowsEnabled = it)) }
            ToggleRow(
                if (isDe) "Stapel-Stopp (alle ${p.batchSize} Shorts)" else "Batch stop (every ${p.batchSize} shorts)",
                p.batchBreakerEnabled,
            ) { controller.requestPolicyChange(p.copy(batchBreakerEnabled = it)) }
            ToggleRow(if (isDe) "Auto-Loop deaktivieren" else "Disable auto-loop", p.disableAutoLoop) { controller.requestPolicyChange(p.copy(disableAutoLoop = it)) }
            ToggleRow(if (isDe) "Dopamin-Graustufen-Fade" else "Dopamine grayscale fading", p.dopamineDimmingEnabled) { controller.requestPolicyChange(p.copy(dopamineDimmingEnabled = it)) }
            ToggleRow(if (isDe) "Likes & Aufrufe ausblenden" else "Hide like & view counts", p.hideLikeAndViewCounts) { controller.requestPolicyChange(p.copy(hideLikeAndViewCounts = it)) }
            ToggleRow(if (isDe) "Kommentare ausblenden" else "Hide comments", p.hideComments) { controller.requestPolicyChange(p.copy(hideComments = it)) }
            ToggleRow(
                if (isDe) "Rechenaufgaben-Sperre (${p.friction.mathSteps} Schritte)" else "Math chain reset (${p.friction.mathSteps} steps)",
                p.friction.mathChainEnabled,
            ) { controller.requestPolicyChange(p.copy(friction = p.friction.copy(mathChainEnabled = it))) }
            ToggleRow(
                if (isDe) "Gedulds-Sperre ($patienceDur)" else "Patience lock ($patienceDur)",
                p.friction.patienceHoldEnabled,
            ) { controller.requestPolicyChange(p.copy(friction = p.friction.copy(patienceHoldEnabled = it))) }
            ToggleRow(
                if (isDe) "Wartezeit für Lockerung ($commitDur)" else "Commitment Lock ($commitDur)",
                p.friction.commitmentLockEnabled,
            ) { controller.requestPolicyChange(p.copy(friction = p.friction.copy(commitmentLockEnabled = it))) }
        }

        // My Algorithm Inspector
        SectionCard(stringResource(R.string.shorts_algo_title)) {
            Text("Signals learned locally: ${state.inspection.totalSignals}", color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)
            if (state.inspection.topTopics.isNotEmpty()) {
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    state.inspection.topTopics.take(8).forEach { tw ->
                        FilterChip(selected = true, onClick = { controller.muteTopic(tw.topic) }, label = { Text("#${tw.topic}") })
                    }
                }
            }
            ToggleRow("Local Video Hub cold-start seed", state.settings.localVideoSeedEnabled) { controller.updateSettings { s -> s.copy(localVideoSeedEnabled = it) } }
            ToggleRow("PG18 pgvector Hub Sync (opt-in)", state.settings.pgVectorSyncEnabled) { controller.updateSettings { s -> s.copy(pgVectorSyncEnabled = it) } }
            ToggleRow("Semantic Embeddings (Ollama/OmniRoute)", state.settings.semanticEmbeddingsEnabled) { controller.updateSettings { s -> s.copy(semanticEmbeddingsEnabled = it) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { controller.seedFromLocalVideoLibrary() }) { Text(stringResource(R.string.shorts_import_yt_seed)) }
                TextButton(onClick = { controller.resetVectorProfile() }) { Text(stringResource(R.string.shorts_reset_algo)) }
            }
        }

        // Provider Accounts & Mix Modes
        SectionCard(stringResource(R.string.shorts_providers_title)) {
            ToggleRow(stringResource(R.string.shorts_anon_youtube), state.settings.anonymousYouTubeMode) {
                controller.updateSettings { s -> s.copy(anonymousYouTubeMode = it) }
            }
            Text(stringResource(R.string.shorts_mix_ratio_presets), color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = state.feedConfig.weightFor(ShortProvider.YOUTUBE) == 60,
                    onClick = { controller.updateFeedConfig { it.copy(mixWeights = mapOf(ShortProvider.YOUTUBE to 60, ShortProvider.INSTAGRAM to 20, ShortProvider.TIKTOK to 20)) } },
                    label = { Text("60 / 20 / 20") },
                )
                FilterChip(
                    selected = state.feedConfig.weightFor(ShortProvider.YOUTUBE) == 100,
                    onClick = { controller.updateFeedConfig { it.copy(mixWeights = mapOf(ShortProvider.YOUTUBE to 100, ShortProvider.INSTAGRAM to 0, ShortProvider.TIKTOK to 0)) } },
                    label = { Text(stringResource(R.string.shorts_mix_yt_100)) },
                )
                FilterChip(
                    selected = state.feedConfig.weightFor(ShortProvider.YOUTUBE) == 34,
                    onClick = { controller.updateFeedConfig { it.copy(mixWeights = mapOf(ShortProvider.YOUTUBE to 34, ShortProvider.INSTAGRAM to 33, ShortProvider.TIKTOK to 33)) } },
                    label = { Text(stringResource(R.string.shorts_mix_equal)) },
                )
            }
            ShortProvider.entries.forEach { prov ->
                val st = state.providerStatuses[prov]
                val mode = state.feedConfig.modeFor(prov)
                val pwaService = when (prov) {
                    ShortProvider.YOUTUBE -> EmergencyMediaService.YOUTUBE_SHORTS
                    ShortProvider.INSTAGRAM -> EmergencyMediaService.INSTAGRAM_REELS
                    ShortProvider.TIKTOK -> EmergencyMediaService.TIKTOK_FEED
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(prov.displayName, color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text(st?.statusMessage.orEmpty(), color = Color.White.copy(alpha = 0.65f), fontSize = 11.sp)
                        }
                        TextButton(onClick = { controller.openEmergencyPwa(pwaService) }) { Text(stringResource(R.string.shorts_web_pwa)) }
                        if (prov != ShortProvider.YOUTUBE) {
                            if (st?.authenticated == true) {
                                TextButton(onClick = { controller.logoutProvider(prov) }) { Text(stringResource(R.string.shorts_logout)) }
                            } else {
                                Button(onClick = { onRequestProviderLogin(prov) }) { Text(stringResource(R.string.shorts_login)) }
                            }
                        }
                    }
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            ShortsProviderMode.PUBLIC_NO_LOGIN to "No-Login",
                            ShortsProviderMode.SIGNED_IN to "Signed-In",
                            ShortsProviderMode.PWA_FALLBACK to "Web Only",
                            ShortsProviderMode.OFF to "Off",
                        ).forEach { (candidate, label) ->
                            FilterChip(
                                selected = mode == candidate,
                                onClick = { controller.updateFeedConfig { cfg -> cfg.copy(providerModes = cfg.providerModes + (prov to candidate)) } },
                                label = { Text(label, fontSize = 11.sp) },
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(18.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        content()
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White.copy(alpha = 0.9f), fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

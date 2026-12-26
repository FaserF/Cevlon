// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity

import de.faserf.agy.client.AgyHubBridgeClient
import de.faserf.agy.mascot.AgyOnboardingState
import de.faserf.agy.mascot.TamagotchiSoulState
import de.faserf.agy.model.AgyExecutionMode
import de.faserf.agy.model.AgyRelayFallback
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

internal suspend fun syncAgyModesFromHub(
    hubClient: AgyHubBridgeClient,
    hubUrl: String,
    token: String,
    state: MutableStateFlow<AgyUiState>,
    onPersistModes: ((String, String) -> Unit)?,
) {
    if (hubUrl.isBlank()) return
    hubClient.fetchModes(hubUrl, token)
        .onSuccess { modes ->
            state.update { it.copy(executionMode = modes.defaultMode, relayFallback = modes.relayFallback) }
            onPersistModes?.invoke(modes.defaultMode.id, modes.relayFallback.id)
        }
        .onFailure { FaserfLogger.d("AgyModesSync", "Hub /api/agy/modes fetch skipped: ${it.message}") }
}

internal suspend fun pushAgyModesToHub(
    hubClient: AgyHubBridgeClient,
    cfg: FaserfRuntimeConfig,
    mode: AgyExecutionMode,
    relay: AgyRelayFallback,
    state: MutableStateFlow<AgyUiState>,
    onPersistModes: ((String, String) -> Unit)?,
) {
    val hubUrl = cfg.hermesHubUrl.ifBlank { cfg.hermesUrl }.trim()
    if (hubUrl.isBlank()) return
    hubClient.saveModes(hubUrl, cfg.hermesToken, mode.id, relay.id)
        .onSuccess { saved ->
            state.update { it.copy(executionMode = saved.defaultMode, relayFallback = saved.relayFallback) }
            onPersistModes?.invoke(saved.defaultMode.id, saved.relayFallback.id)
        }
        .onFailure { err ->
            FaserfLogger.w("AgyModesSync", "Hub POST /api/agy/modes failed", err)
            state.update { it.copy(toastMessage = "Saved locally; Hub sync failed") }
        }
}

internal fun loadAgySoul(soulFile: File): TamagotchiSoulState =
    runCatching { if (soulFile.isFile) TamagotchiSoulState.fromJson(soulFile.readText(Charsets.UTF_8)) else TamagotchiSoulState() }.getOrDefault(TamagotchiSoulState())

internal fun persistAgySoul(soulFile: File, soul: TamagotchiSoulState) {
    runCatching { soulFile.writeText(soul.toJson(), Charsets.UTF_8) }.onFailure { FaserfLogger.w("AgyModesSync", "Failed saving companion soul", it) }
}

internal fun loadAgyOnboarding(tipsFile: File): AgyOnboardingState =
    runCatching { if (tipsFile.isFile) AgyOnboardingState.fromJson(tipsFile.readText(Charsets.UTF_8)) else AgyOnboardingState() }.getOrDefault(AgyOnboardingState())

internal fun persistAgyOnboarding(tipsFile: File, state: AgyOnboardingState) {
    runCatching { tipsFile.writeText(state.toJson(), Charsets.UTF_8) }.onFailure { FaserfLogger.w("AgyModesSync", "Failed saving onboarding tips", it) }
}

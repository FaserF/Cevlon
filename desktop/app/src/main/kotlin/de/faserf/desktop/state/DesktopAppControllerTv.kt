// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.linux.TvOsBootstrapConfig
import de.faserf.tvshell.AdaptiveUiMode
import de.faserf.tvshell.TvRemoteAction

/** Applies one-time `/etc/cevlon/bootstrap.json` or `--bootstrap=` config outside git. */
fun DesktopAppController.applyBootstrapConfig(cfg: TvOsBootstrapConfig) {
    updatePreferences { p ->
        p.copy(
            launcherAccountBaseUrl = cfg.hubUrl.ifBlank { p.launcherAccountBaseUrl },
            mediaHubBaseUrl = cfg.hubUrl.ifBlank { p.mediaHubBaseUrl },
            haUrl = cfg.haUrl.ifBlank { p.haUrl },
            mqttHost = cfg.mqttHost.ifBlank { p.mqttHost },
            mqttPort = if (cfg.mqttHost.isNotBlank()) cfg.mqttPort else p.mqttPort,
            mqttUsername = cfg.mqttUsername.ifBlank { p.mqttUsername },
            mqttUseTls = if (cfg.mqttHost.isNotBlank()) cfg.mqttUseTls else p.mqttUseTls,
            activePreset = cfg.preset.ifBlank { p.activePreset },
            receiverName = cfg.receiverName.ifBlank { p.receiverName },
            language = cfg.language.ifBlank { p.language },
            setupCompleted = if (cfg.skipOobe) true else p.setupCompleted,
        )
    }
    if (cfg.hubToken.isNotBlank()) saveSecret("launcher_bearer_token", cfg.hubToken)
    if (cfg.haToken.isNotBlank()) saveHaToken(cfg.haToken)
    if (cfg.mqttPassword.isNotBlank()) saveSecret("mqtt_password", cfg.mqttPassword)
}

/** Handles unified remote actions from Companion `:8765`, evdev, HDMI-CEC, or Home Assistant. */
fun DesktopAppController.dispatchTvRemoteAction(rawKey: String): Boolean {
    val action = TvRemoteAction.parse(rawKey) ?: return false
    return dispatchTvRemoteAction(action)
}

fun DesktopAppController.dispatchTvRemoteAction(action: TvRemoteAction): Boolean = when (action) {
    TvRemoteAction.SWITCH_TO_TV_MODE -> {
        setUiMode(AdaptiveUiMode.TV)
        true
    }
    TvRemoteAction.SWITCH_TO_DESKTOP_MODE -> {
        setUiMode(AdaptiveUiMode.DESKTOP)
        true
    }
    TvRemoteAction.PLAY_PAUSE -> {
        togglePause()
        true
    }
    TvRemoteAction.VOL_UP -> {
        linuxTvRuntime?.systemControl?.adjustVolumePercent(5) ?: adjustVolume(5.0)
        true
    }
    TvRemoteAction.VOL_DOWN -> {
        linuxTvRuntime?.systemControl?.adjustVolumePercent(-5) ?: adjustVolume(-5.0)
        true
    }
    TvRemoteAction.MUTE -> {
        linuxTvRuntime?.systemControl?.toggleMute() ?: toggleMute()
        true
    }
    TvRemoteAction.HOME -> {
        if (linuxTvRuntime?.closeWebAppIfRunning() == true) true
        else onTvRemoteAction?.invoke(action) ?: true
    }
    else -> onTvRemoteAction?.invoke(action) ?: false
}

fun DesktopAppController.recordTvUserActivity(source: String = "ui") {
    linuxTvRuntime?.powerManager?.recordActivity(source)
}

fun DesktopAppController.openMediaById(itemId: String) {
    val item = _state.value.cinemaItems.firstOrNull { it.id == itemId } ?: return
    val server = _state.value.vault.activeServer ?: return
    playVideo(item.name, buildAuthenticatedStreamUrl(server, item.id))
}

fun DesktopAppController.clearNotifications() {
    _state.value = _state.value.copy(toast = null)
}

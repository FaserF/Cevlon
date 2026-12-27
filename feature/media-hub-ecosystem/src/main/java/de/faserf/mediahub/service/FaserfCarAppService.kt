// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import de.faserf.common.EcosystemConfigStore
import de.faserf.mediahub.controller.FaserfPlaybackController

/**
 * Android Auto [CarAppService] bridged to [FaserfMediaLibraryService] and
 * [FaserfPlaybackController] for quick browse/play actions on head units.
 */
class FaserfCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator {
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        return if (isDebuggable) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
                .build()
        }
    }

    override fun onCreateSession(): Session = FaserfCarSession()
}

private class FaserfCarSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen = FaserfCarBrowseScreen(carContext)
}

internal class FaserfCarBrowseScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val configStore = EcosystemConfigStore.get(carContext)
        val controller = FaserfPlaybackController.getOrCreate(carContext, configStore)
        val ui = controller.uiState.value
        val entries = FaserfCarBrowseModel.buildRows(
            currentTrack = ui.track,
            isPlaying = ui.isPlaying,
            queue = ui.queue,
            libraryTracks = ui.libraryTracks,
        )

        val listBuilder = ItemList.Builder()
        if (entries.isEmpty()) {
            listBuilder.setNoItemsMessage("Play a track on your phone to sync your queue here.")
        } else {
            entries.forEach { entry ->
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(entry.title)
                        .addText(entry.subtitle)
                        .setOnClickListener {
                            if (entry.isNowPlaying) {
                                controller.togglePlayPause()
                            } else {
                                val match = (ui.queue + ui.libraryTracks).firstOrNull { it.id == entry.id }
                                if (match != null) {
                                    controller.playTrack(match)
                                }
                            }
                            invalidate()
                        }
                        .build(),
                )
            }
        }

        val toggleLabel = if (ui.isPlaying) "Pause" else "Play"
        return ListTemplate.Builder()
            .setTitle("Cevlon Media")
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(listBuilder.build())
            .setActionStrip(
                androidx.car.app.model.ActionStrip.Builder()
                    .addAction(
                        Action.Builder()
                            .setTitle(toggleLabel)
                            .setOnClickListener {
                                controller.togglePlayPause()
                                invalidate()
                            }
                            .build(),
                    )
                    .build(),
            )
            .build()
    }
}

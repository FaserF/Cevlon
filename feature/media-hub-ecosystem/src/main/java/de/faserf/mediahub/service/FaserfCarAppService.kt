// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import de.faserf.common.EcosystemConfigStore
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.R
import de.faserf.mediahub.controller.FaserfPlaybackController

/**
 * Multi-screen Android Auto [CarAppService] using a production host allowlist
 * and exposing Home, Track Lists (For You / Liked / Radio), and Up Next Queue.
 */
class FaserfCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator {
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        return if (isDebuggable) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(R.array.car_hosts_allowlist)
                .build()
        }
    }

    override fun onCreateSession(): Session = FaserfCarSession()
}

private class FaserfCarSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen = CarHomeScreen(carContext)
}

internal class CarHomeScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val controller = FaserfPlaybackController.getOrCreate(carContext, EcosystemConfigStore.get(carContext))
        val ui = controller.uiState.value
        val listBuilder = ItemList.Builder()

        ui.track?.let { current ->
            val state = if (ui.isPlaying) "Playing" else "Paused"
            listBuilder.addItem(
                Row.Builder()
                    .setTitle(current.title.ifBlank { "Now Playing" })
                    .addText("$state · ${current.artist.ifBlank { "Cevlon Music" }}")
                    .setOnClickListener {
                        controller.togglePlayPause()
                        invalidate()
                    }
                    .build(),
            )
        }

        val forYou = ui.homeShelves.flatMap { it.items }.distinctBy { it.id }
        listBuilder.addItem(
            Row.Builder()
                .setTitle("For You")
                .addText("${forYou.size} tracks")
                .setBrowsable(true)
                .setOnClickListener {
                    screenManager.push(CarTrackListScreen(carContext, "For You", forYou))
                }
                .build(),
        )

        val liked = (ui.libraryTracks + forYou + ui.serverMusic.tracks)
            .filter { it.id in ui.likedTrackIds }
            .distinctBy { it.id }
        listBuilder.addItem(
            Row.Builder()
                .setTitle("Liked Songs")
                .addText("${liked.size} saved")
                .setBrowsable(true)
                .setOnClickListener {
                    screenManager.push(CarTrackListScreen(carContext, "Liked Songs", liked))
                }
                .build(),
        )

        listBuilder.addItem(
            Row.Builder()
                .setTitle("Up Next Queue")
                .addText("${ui.queue.size} queued")
                .setBrowsable(true)
                .setOnClickListener { screenManager.push(CarQueueScreen(carContext)) }
                .build(),
        )

        val radioTracks = ui.radioStations.map { st ->
            PlaybackTrack("radio:${st.stationUuid}", st.streamUrl, st.name, st.country.ifBlank { "Live Radio" }, "Radio", st.favicon, 0L, "radio")
        }
        listBuilder.addItem(
            Row.Builder()
                .setTitle("Live Radio")
                .addText("${radioTracks.size} stations")
                .setBrowsable(true)
                .setOnClickListener {
                    screenManager.push(CarTrackListScreen(carContext, "Live Radio", radioTracks))
                }
                .build(),
        )

        return ListTemplate.Builder()
            .setTitle("Cevlon Music")
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(listBuilder.build())
            .setActionStrip(playPauseStrip(controller, ui.isPlaying))
            .build()
    }

    private fun playPauseStrip(controller: FaserfPlaybackController, isPlaying: Boolean): ActionStrip =
        ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle(if (isPlaying) "Pause" else "Play")
                    .setOnClickListener {
                        controller.togglePlayPause()
                        invalidate()
                    }
                    .build(),
            )
            .build()
}

internal class CarTrackListScreen(
    carContext: CarContext,
    private val screenTitle: String,
    private val tracks: List<PlaybackTrack>,
) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val controller = FaserfPlaybackController.getOrCreate(carContext, EcosystemConfigStore.get(carContext))
        val listBuilder = ItemList.Builder()
        if (tracks.isEmpty()) {
            listBuilder.setNoItemsMessage("No tracks available yet.")
        } else {
            tracks.take(25).forEach { track ->
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(track.title.ifBlank { "Untitled" })
                        .addText(track.artist.ifBlank { "Unknown Artist" })
                        .setOnClickListener {
                            controller.playTrack(track, tracks)
                            screenManager.popToRoot()
                        }
                        .build(),
                )
            }
        }
        return ListTemplate.Builder()
            .setTitle(screenTitle)
            .setHeaderAction(Action.BACK)
            .setSingleList(listBuilder.build())
            .build()
    }
}

internal class CarQueueScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val controller = FaserfPlaybackController.getOrCreate(carContext, EcosystemConfigStore.get(carContext))
        val queue = controller.uiState.value.queue
        val listBuilder = ItemList.Builder()
        if (queue.isEmpty()) {
            listBuilder.setNoItemsMessage("Your queue is empty.")
        } else {
            queue.take(25).forEachIndexed { index, track ->
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(track.title.ifBlank { "Untitled" })
                        .addText(track.artist.ifBlank { "Queued" })
                        .setOnClickListener {
                            controller.jumpToQueueIndex(index)
                            screenManager.popToRoot()
                        }
                        .build(),
                )
            }
        }
        return ListTemplate.Builder()
            .setTitle("Up Next Queue")
            .setHeaderAction(Action.BACK)
            .setSingleList(listBuilder.build())
            .build()
    }
}

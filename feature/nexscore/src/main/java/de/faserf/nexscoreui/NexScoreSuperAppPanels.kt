// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.game.FaserfCouchJoinQrStage
import de.faserf.nexscore.scoreboards.DoppelkopfGameType
import de.faserf.nexscore.scoreboards.DoppelkopfRound
import de.faserf.nexscore.scoreboards.DoppelkopfScoreEngine
import de.faserf.nexscore.scoreboards.DoppelkopfState
import de.faserf.nexscore.scoreboards.SkyjoScoreEngine
import de.faserf.nexscore.scoreboards.SkyjoState

private data class OpenSourceGameItem(val title: String, val genre: String, val pkg: String)

private val CURATED_OPEN_SOURCE_GAMES = listOf(
    OpenSourceGameItem("Lichess", "Chess & Puzzles", "org.lichess.mobileapp"),
    OpenSourceGameItem("Shattered Pixel Dungeon", "Roguelike RPG", "com.shatteredpixel.shatteredpixeldungeon"),
    OpenSourceGameItem("SuperTuxKart", "Kart Racing", "org.supertuxkart.stk"),
    OpenSourceGameItem("Unciv", "4X Strategy", "com.unciv.app"),
    OpenSourceGameItem("Mindustry", "Tower Defense", "io.anuke.mindustry"),
    OpenSourceGameItem("Simon Tatham's Puzzles", "Logic Pack", "name.boyle.chris.sgtpuzzles"),
)

/** Discover tab replacing GameSeerr with curated open-source games & local wishlist. */
@Composable
internal fun DiscoverGamesPanel(isTv: Boolean) {
    val context = LocalContext.current
    var wishInput by remember { mutableStateOf("") }
    var wishlist by remember { mutableStateOf(listOf<String>()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(if (isTv) 28.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text(stringResource(R.string.nexscore_discover_wishlist), color = NexScorePalette.TextPrimary, fontSize = if (isTv) 20.sp else 16.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.nexscore_oss_games_subtitle), color = NexScorePalette.TextSecondary, fontSize = 12.sp)
        }
        items(CURATED_OPEN_SOURCE_GAMES, key = { it.pkg }) { item ->
            val installed = remember(item.pkg) {
                context.packageManager.getLaunchIntentForPackage(item.pkg) != null ||
                    context.packageManager.getLeanbackLaunchIntentForPackage(item.pkg) != null
            }
            NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Emerald) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.title, color = NexScorePalette.TextPrimary, fontWeight = FontWeight.Bold)
                        Text(item.genre, color = NexScorePalette.TextSecondary, fontSize = 12.sp)
                    }
                    if (installed) {
                        NexScoreFocusButton("Play", { ExternalGameSessionTracker.launchAndTrack(context, item.pkg) }, isTv = isTv, containerColor = NexScorePalette.Emerald)
                    } else {
                        NexScoreBadge("Store / F-Droid", NexScorePalette.Cyan)
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = wishInput,
                    onValueChange = { wishInput = it },
                    label = { Text(stringResource(R.string.nexscore_add_to_wishlist)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = nexScoreTextFieldColors(),
                )
                NexScoreFocusButton("Add", {
                    val trimmed = wishInput.trim()
                    if (trimmed.isNotEmpty()) {
                        wishlist = (wishlist + trimmed).distinct()
                        wishInput = ""
                    }
                }, isTv = isTv)
            }
        }
        items(wishlist.mapIndexed { i, t -> i to t }, key = { (i, t) -> "wish_${i}_$t" }) { (_, title) ->
            NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Amber) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = NexScorePalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                    NexScoreFocusButton("Remove", { wishlist = wishlist - title }, isTv = isTv, outlined = true)
                }
            }
        }
    }
}

/** Installed Android games launcher wired to [ExternalGameSessionTracker] anti-AFK XP. */
@Composable
internal fun InstalledGamesLibraryPanel(isTv: Boolean) {
    val context = LocalContext.current
    val games = remember(context) {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(intent, 0)
            .mapNotNull { ri ->
                val ai = ri.activityInfo?.applicationInfo ?: return@mapNotNull null
                val isGame = ai.category == android.content.pm.ApplicationInfo.CATEGORY_GAME
                if (!isGame) null else ai.packageName to ri.loadLabel(pm).toString()
            }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(if (isTv) 28.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text("Installed Games (${games.size})", color = NexScorePalette.TextPrimary, fontSize = if (isTv) 20.sp else 16.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.nexscore_foreground_xp_note), color = NexScorePalette.TextSecondary, fontSize = 12.sp)
        }
        if (games.isEmpty()) {
            item { Text(stringResource(R.string.nexscore_no_category_game_apps), color = NexScorePalette.TextSecondary) }
        }
        items(games, key = { it.first }) { (pkg, label) ->
            NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Accent) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(label, color = NexScorePalette.TextPrimary, fontWeight = FontWeight.Bold)
                        Text(pkg, color = NexScorePalette.TextSecondary, fontSize = 11.sp)
                    }
                    NexScoreFocusButton("Launch", { ExternalGameSessionTracker.launchAndTrack(context, pkg) }, isTv = isTv, containerColor = NexScorePalette.Emerald)
                }
            }
        }
    }
}

/** Native Skyjo & Doppelkopf scoreboard screens powered by repo-template engines. */
@Composable
internal fun SkyjoScoreboardBody(playerIds: List<String>, playerName: (String) -> String, isTv: Boolean, onFinish: (Map<String, Int>) -> Unit) {
    val safeIds = remember(playerIds) { if (playerIds.size >= 2) playerIds else listOf("p1", "p2") }
    val engine = remember(safeIds) { SkyjoScoreEngine(SkyjoState(safeIds)) }
    val inputs = remember(safeIds) { mutableStateMapOf<String, String>().apply { safeIds.forEach { put(it, "0") } } }
    var enderId by remember { mutableStateOf<String?>(null) }
    var rev by remember { mutableIntStateOf(0) }
    val totals = remember(rev) { engine.state.totalScores() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Cyan) {
            Text("Skyjo · Lowest wins (Target ${engine.state.targetLimit})", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.Bold)
            safeIds.forEach { pid ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${playerName(pid)}: ${totals[pid] ?: 0}", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = inputs[pid] ?: "0",
                            onValueChange = { inputs[pid] = it.filter { c -> c.isDigit() || c == '-' }.take(4) },
                            singleLine = true,
                            label = { Text(stringResource(R.string.nexscore_pts_short)) },
                            colors = nexScoreTextFieldColors(),
                        )
                        NexScoreFocusButton(if (enderId == pid) "Ender ✓" else "Ender", { enderId = if (enderId == pid) null else pid }, outlined = enderId != pid)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NexScoreFocusButton("Add Round", {
                    val map = safeIds.associateWith { inputs[it]?.toIntOrNull() ?: 0 }
                    engine.addRound(map, enderId)
                    enderId = null
                    safeIds.forEach { inputs[it] = "0" }
                    rev++
                }, isTv = isTv, containerColor = NexScorePalette.Emerald)
                NexScoreFocusButton("Undo", { if (engine.undo()) rev++ }, outlined = true)
                NexScoreFocusButton("Save Match", { onFinish(engine.state.totalScores()) }, isTv = isTv)
            }
        }
    }
}

@Composable
internal fun DoppelkopfScoreboardBody(playerIds: List<String>, playerName: (String) -> String, isTv: Boolean, onFinish: (Map<String, Int>) -> Unit) {
    val safeIds = remember(playerIds) { (playerIds + listOf("p1", "p2", "p3", "p4")).distinct().take(4) }
    val engine = remember(safeIds) { DoppelkopfScoreEngine(DoppelkopfState(safeIds)) }
    var reIds by remember { mutableStateOf(safeIds.take(2).toSet()) }
    var reWon by remember { mutableStateOf(true) }
    var baseValue by remember { mutableIntStateOf(1) }
    var bock by remember { mutableStateOf(false) }
    var rev by remember { mutableIntStateOf(0) }
    val totals = remember(rev) { engine.state.totalScores() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Amber) {
            Text(stringResource(R.string.nexscore_doppelkopf_header), color = NexScorePalette.TextPrimary, fontWeight = FontWeight.Bold)
            safeIds.forEach { pid ->
                val isRe = pid in reIds
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${playerName(pid)}: ${totals[pid] ?: 0}", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                    NexScoreFocusButton(if (isRe) "Re" else "Kontra", {
                        reIds = if (isRe) reIds - pid else (reIds + pid).take(2).toSet()
                    }, outlined = !isRe)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NexScoreFocusButton(if (reWon) "Re Won" else "Kontra Won", { reWon = !reWon }, outlined = true)
                NexScoreFocusButton("Val: $baseValue", { baseValue = (baseValue % 5) + 1 }, outlined = true)
                NexScoreFocusButton(if (bock) "Bock ×2 ✓" else "Bock", { bock = !bock }, outlined = !bock)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NexScoreFocusButton("Record Round", {
                    val gt = if (reIds.size == 1) DoppelkopfGameType.FARBSOLO else DoppelkopfGameType.NORMAL
                    engine.addRound(
                        DoppelkopfRound(
                            roundIndex = engine.state.rounds.size + 1,
                            gameType = gt,
                            rePlayerIds = reIds.ifEmpty { safeIds.take(1).toSet() },
                            reWon = reWon,
                            baseGameValue = baseValue,
                            isBockRound = bock,
                        ),
                    )
                    rev++
                }, isTv = isTv, containerColor = NexScorePalette.Emerald)
                NexScoreFocusButton("Undo", { if (engine.undo()) rev++ }, outlined = true)
                NexScoreFocusButton("Save Match", { onFinish(engine.state.totalScores()) }, isTv = isTv)
            }
        }
    }
}

@Composable
internal fun MultiplayerRoomPanel(controller: NexScoreController, state: NexScoreUiState, isTv: Boolean) {
    var codeInput by remember { mutableStateOf("") }
    var wsInput by remember { mutableStateOf(state.room.hubWsUrl) }
    Column(
        modifier = Modifier.fillMaxSize().padding(if (isTv) 28.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (state.room.roomCode.isNotBlank()) {
            val base = state.room.hubWsUrl.ifBlank { "http://localhost:8090" }
                .replaceFirst("wss://", "https://").replaceFirst("ws://", "http://").trimEnd('/')
            FaserfCouchJoinQrStage(
                roomCode = state.room.roomCode,
                joinUrl = "$base/?nexscore_room=${state.room.roomCode}",
                title = "Jackbox Couch Party — Scan to Join",
                compact = !isTv,
            )
        }
        NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Cyan) {
            Text(stringResource(R.string.nexscore_room_sync_title), color = NexScorePalette.TextPrimary, fontSize = if (isTv) 20.sp else 16.sp, fontWeight = FontWeight.Bold)
            Text("Status: ${state.room.status.name}  |  Code: ${state.room.roomCode.ifBlank { "—" }}", color = NexScorePalette.Emerald, fontWeight = FontWeight.SemiBold)
            if (state.room.peers.isNotEmpty()) {
                Text("Peers: ${state.room.peers.joinToString(", ")}", color = NexScorePalette.TextPrimary, fontSize = 12.sp)
            }
            if (state.room.lastEvent.isNotBlank()) {
                Text(state.room.lastEvent, color = NexScorePalette.TextSecondary, fontSize = 12.sp)
            }
        }
        OutlinedTextField(
            value = wsInput,
            onValueChange = { wsInput = it },
            label = { Text(stringResource(R.string.nexscore_hub_url_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = nexScoreTextFieldColors(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            NexScoreFocusButton(stringResource(R.string.nexscore_room_host), { controller.hostRoom(wsInput) }, isTv = isTv, containerColor = NexScorePalette.Emerald)
            OutlinedTextField(
                value = codeInput,
                onValueChange = { if (it.length <= 5 && it.all(Char::isDigit)) codeInput = it },
                label = { Text(stringResource(R.string.nexscore_room_code_hint)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
                colors = nexScoreTextFieldColors(),
            )
            NexScoreFocusButton(stringResource(R.string.nexscore_room_join), { controller.joinRoom(codeInput, wsInput) }, isTv = isTv)
            NexScoreFocusButton("Hub Sync", controller::syncWithHub, isTv = isTv, outlined = true)
            if (state.room.roomCode.isNotBlank()) {
                NexScoreFocusButton("Push State", {
                    controller.broadcastStateSummary("volleyball", mapOf("teamA" to state.volleyball.currentSet.scoreA, "teamB" to state.volleyball.currentSet.scoreB))
                }, isTv = isTv, outlined = true)
                NexScoreFocusButton(stringResource(R.string.nexscore_room_leave), controller::leaveRoom, isTv = isTv, outlined = true)
            }
        }
        if (state.hubSyncStatus.isNotBlank()) {
            NexScoreBadge("Sync: ${state.hubSyncStatus}", NexScorePalette.Cyan)
        }
    }
}

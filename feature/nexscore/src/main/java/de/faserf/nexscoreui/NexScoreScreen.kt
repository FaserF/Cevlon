// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import de.faserf.designsystem.dpad.rememberIsReducedMotion
import de.faserf.designsystem.motion.PredictiveLayerPeekContainer
import de.faserf.designsystem.motion.rememberPredictiveBackScrubState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.faserf.designsystem.game.FaserfAchievementPillToast
import de.faserf.designsystem.game.FaserfCareerToast
import de.faserf.designsystem.game.FaserfCouchJoinQrStage
import de.faserf.designsystem.game.FaserfToastKind
import de.faserf.nexscore.core.GameCatalogEntry
import de.faserf.nexscore.core.GameCategory
import de.faserf.nexscore.core.Player

/**
 * Adaptive Phone + 10-ft Android TV D-Pad Hub for the NexScore virtual app plugin.
 * Hosts categorized game launching, Players/Groups CRUD, History, Leaderboards, and 5-digit Hub rooms.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NexScoreScreen(
    controller: NexScoreController,
    isTv: Boolean = false,
    onBack: () -> Unit,
    onOpenPluginSettings: (() -> Unit)? = null,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    var showRules by remember { mutableStateOf(false) }
    var showBackup by remember { mutableStateOf(false) }
    val entryFocusRequester = remember { FocusRequester() }
    LaunchedEffect(isTv, state.pluginEnabled, state.activeGameId) {
        if (isTv) runCatching { entryFocusRequester.requestFocus() }
    }
    val hasOverlay = showRules || showBackup || state.pendingXpAward != null
    val backState = rememberPredictiveBackScrubState(enabled = hasOverlay || state.activeGameId != null) {
        when {
            showRules -> showRules = false
            showBackup -> showBackup = false
            state.pendingXpAward != null -> controller.dismissXpAward()
            state.activeGameId != null -> controller.openGame(null)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(NexScorePalette.Background)) {
    Column(
        modifier = Modifier.fillMaxSize(),
    ) {
        if (!state.pluginEnabled) {
            NexScoreTopBar(title = stringResource(R.string.nexscore_title), isTv = isTv, onBack = onBack)
            Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Amber) {
                    Text(stringResource(R.string.nexscore_disabled_title), color = NexScorePalette.TextPrimary, fontSize = if (isTv) 22.sp else 18.sp, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.nexscore_disabled_body), color = NexScorePalette.TextSecondary, fontSize = if (isTv) 16.sp else 14.sp)
                    if (onOpenPluginSettings != null) {
                        Spacer(Modifier.height(8.dp))
                        NexScoreFocusButton(text = "Open Store & Plugins", onClick = onOpenPluginSettings, isTv = isTv)
                    }
                }
            }
            return@Column
        }

        val lobbyContent: @Composable () -> Unit = {
            Column(modifier = Modifier.fillMaxSize()) {
                NexScoreTopBar(
                    title = stringResource(R.string.nexscore_title),
                    subtitle = if (state.room.roomCode.isNotBlank()) "Room ${state.room.roomCode} · ${state.room.status.name}" else stringResource(R.string.nexscore_subtitle),
                    isTv = isTv,
                    onBack = onBack,
                    trailing = {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (state.statusMessage.isNotBlank()) NexScoreBadge(state.statusMessage, NexScorePalette.Emerald)
                            NexScoreFocusButton(if (state.sfxEnabled) "SFX ON" else "SFX", { controller.setSfxEnabled(!state.sfxEnabled) }, isTv = isTv, outlined = !state.sfxEnabled)
                            NexScoreFocusButton(if (state.hapticsEnabled) "Hapt" else "Hapt Off", { controller.setHapticsEnabled(!state.hapticsEnabled) }, isTv = isTv, outlined = !state.hapticsEnabled)
                            NexScoreFocusButton("Rules", { showRules = true }, isTv = isTv, outlined = true)
                            NexScoreFocusButton("Backup", { showBackup = true }, isTv = isTv, outlined = true)
                        }
                    },
                )
                state.activeSave?.let { save ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = if (isTv) 28.dp else 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        NexScoreBadge("Resume: ${save.title} · ${save.summary}", NexScorePalette.Amber)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            NexScoreFocusButton("Resume", controller::resumeActiveGame, isTv = isTv, containerColor = NexScorePalette.Emerald)
                            NexScoreFocusButton("Dismiss", controller::clearActiveSave, isTv = isTv, outlined = true)
                        }
                    }
                }
                HubTabBar(active = state.activeTab, isTv = isTv, onSelect = controller::selectTab, entryFocusRequester = entryFocusRequester)
                when (state.activeTab) {
                    NexScoreHubTab.HUB -> HubCatalogGrid(controller, state, isTv)
                    NexScoreHubTab.PLAYERS -> PlayersPanel(controller, state, isTv)
                    NexScoreHubTab.DISCOVER -> DiscoverGamesPanel(isTv)
                    NexScoreHubTab.LIBRARY -> InstalledGamesLibraryPanel(isTv)
                    NexScoreHubTab.HISTORY -> HistoryPanel(controller, state, isTv)
                    NexScoreHubTab.LEADERBOARD -> LeaderboardPanel(state, isTv)
                    NexScoreHubTab.CAREER -> CareerPanel(controller, state, isTv)
                    NexScoreHubTab.ROOM -> MultiplayerRoomPanel(controller, state, isTv)
                }
            }
        }
        val activeGame = state.activeGameId
        if (activeGame == null) {
            lobbyContent()
        } else {
            PredictiveLayerPeekContainer(
                progress = if (hasOverlay) 0f else backState.progress,
                swipeEdge = backState.swipeEdge,
                reducedMotion = rememberIsReducedMotion(),
                underneathContent = lobbyContent,
            ) {
                when (activeGame) {
                    "sudoku" -> NexScoreSudokuScreen(controller = controller, state = state, isTv = isTv, onBack = { controller.openGame(null) })
                    "sipdeck", "buzztap", "wayquest", "factquest" -> NexScoreDeckScreen(gameId = activeGame, controller = controller, state = state, isTv = isTv, onBack = { controller.openGame(null) })
                    "wizard_digital", "qwixx_digital", "kniffel_digital", "arschloch_digital",
                    "phase10_digital", "romme_digital", "schafkopf_digital",
                    -> NexScoreDigitalScreen(gameId = activeGame, controller = controller, state = state, isTv = isTv, onBack = { controller.openGame(null) })
                    "volleyball", "volleyball_beach" -> VolleyballScoreboardView(controller, state, isTv, onBack = { controller.openGame(null) })
                    "skyjo" -> Column(modifier = Modifier.fillMaxSize()) {
                        NexScoreTopBar(title = "Skyjo", isTv = isTv, onBack = { controller.openGame(null) })
                        SkyjoScoreboardBody(state.players.map { it.id }, controller::playerName, isTv) { scores -> controller.recordSession("skyjo", scores) }
                    }
                    "doppelkopf" -> Column(modifier = Modifier.fillMaxSize()) {
                        NexScoreTopBar(title = "Doppelkopf", isTv = isTv, onBack = { controller.openGame(null) })
                        DoppelkopfScoreboardBody(state.players.map { it.id }, controller::playerName, isTv) { scores -> controller.recordSession("doppelkopf", scores) }
                    }
                    "connect4", "checkers", "reversi", "ultimate_ttt" -> Column(modifier = Modifier.fillMaxSize()) {
                        NexScoreTopBar(title = activeGame.replace("_", " ").replaceFirstChar { it.uppercase() }, isTv = isTv, onBack = { controller.openGame(null) })
                        NexScoreBoardGameScreen(gameId = activeGame, isTv = isTv, onMatchFinish = { scores -> controller.recordSession(activeGame, scores) })
                    }
                    else -> NexScoreScoreboardScreen(gameId = activeGame, controller = controller, state = state, isTv = isTv, onBack = { controller.openGame(null) })
                }
            }
        }
    }
    if (state.activeGameId != null && state.room.roomCode.isNotBlank()) {
        Box(modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)) {
            MultiplayerClientOverlay(
                room = state.room,
                isTv = isTv,
                onPush = { controller.broadcastStateSummary(state.activeGameId ?: "generic", controller.digitalScores(state.activeGameId ?: "")) },
                onLeave = controller::leaveRoom,
            )
        }
    }
    WinnerConfettiOverlay(trigger = state.confettiTrigger)
    state.pendingXpAward?.let { award ->
        val toastId = "${award.gameId}_${award.newLevel}_${award.breakdown.totalXp}"
        var dismissedToastId by remember(toastId) { mutableStateOf<String?>(null) }
        if (dismissedToastId != toastId) {
            Box(modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp, start = 16.dp, end = 16.dp)) {
                FaserfAchievementPillToast(
                    toast = FaserfCareerToast(
                        id = toastId,
                        kind = if (award.leveledUp) FaserfToastKind.LEVEL_UP else FaserfToastKind.ACHIEVEMENT,
                        title = if (award.leveledUp) "Level ${award.newLevel}!" else "Match Complete",
                        subtitle = award.unlockedAchievements.firstOrNull()?.title ?: "Career XP Updated",
                        xpReward = award.breakdown.totalXp,
                    ),
                    onDismiss = { dismissedToastId = toastId },
                )
            }
        }
        GameEndXpOverlay(award = award, isTv = isTv, onDismiss = controller::dismissXpAward)
    }
    if (showRules) InAppRulesDialog(gameId = state.activeGameId, onDismiss = { showRules = false })
    if (showBackup) BackupExportImportDialog(controller = controller, onDismiss = { showBackup = false })
    }
}

@Composable
private fun HubTabBar(
    active: NexScoreHubTab,
    isTv: Boolean,
    onSelect: (NexScoreHubTab) -> Unit,
    entryFocusRequester: FocusRequester? = null,
) {
    val tabs = listOf(
        NexScoreHubTab.HUB to stringResource(R.string.nexscore_tab_hub),
        NexScoreHubTab.DISCOVER to "Discover",
        NexScoreHubTab.LIBRARY to "Installed",
        NexScoreHubTab.PLAYERS to stringResource(R.string.nexscore_tab_players),
        NexScoreHubTab.HISTORY to stringResource(R.string.nexscore_tab_history),
        NexScoreHubTab.LEADERBOARD to stringResource(R.string.nexscore_tab_leaderboard),
        NexScoreHubTab.CAREER to "Career",
        NexScoreHubTab.ROOM to stringResource(R.string.nexscore_tab_room),
    )
    LazyRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = if (isTv) 28.dp else 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(tabs, key = { it.first.name }) { (tab, label) ->
            NexScoreFocusButton(
                text = label,
                onClick = { onSelect(tab) },
                isTv = isTv,
                outlined = tab != active,
                containerColor = if (tab == active) NexScorePalette.AccentStrong else NexScorePalette.SurfaceCard,
                modifier = if (tab == NexScoreHubTab.HUB && entryFocusRequester != null) Modifier.focusRequester(entryFocusRequester) else Modifier,
            )
        }
    }
}

@Composable
private fun HubCatalogGrid(controller: NexScoreController, state: NexScoreUiState, isTv: Boolean) {
    val entries = controller.catalogEntries
    var selectedCategory by remember { mutableStateOf<GameCategory?>(null) }
    var favoritesOnly by remember { mutableStateOf(false) }
    val filtered = remember(entries, selectedCategory, favoritesOnly, state.favorites, state.searchQuery) {
        val q = state.searchQuery.trim().lowercase()
        entries.filter { e ->
            (selectedCategory == null || e.category == selectedCategory) &&
                (!favoritesOnly || e.id in state.favorites) &&
                (q.isEmpty() || e.displayName.lowercase().contains(q) || e.description.lowercase().contains(q))
        }.sortedByDescending { it.id in state.favorites }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = if (isTv) 28.dp else 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = controller::setSearchQuery,
                label = { Text(stringResource(R.string.nexscore_search_games_hint)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
                colors = nexScoreTextFieldColors(),
            )
            NexScoreFocusButton(if (favoritesOnly) "★ Favs" else "☆ Favs", { favoritesOnly = !favoritesOnly }, isTv = isTv, outlined = !favoritesOnly)
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = if (isTv) 28.dp else 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { NexScoreFocusButton("All (${entries.size})", { selectedCategory = null }, isTv = isTv, outlined = selectedCategory != null) }
            item { NexScoreFocusButton(stringResource(R.string.nexscore_cat_scoreboards), { selectedCategory = GameCategory.SCOREBOARD }, isTv = isTv, outlined = selectedCategory != GameCategory.SCOREBOARD) }
            item { NexScoreFocusButton(stringResource(R.string.nexscore_cat_digital), { selectedCategory = GameCategory.DIGITAL }, isTv = isTv, outlined = selectedCategory != GameCategory.DIGITAL) }
            item { NexScoreFocusButton(stringResource(R.string.nexscore_cat_decks), { selectedCategory = GameCategory.PARTY_DECK }, isTv = isTv, outlined = selectedCategory != GameCategory.PARTY_DECK) }
            item { NexScoreFocusButton("Boards", { selectedCategory = GameCategory.BOARD_GAME }, isTv = isTv, outlined = selectedCategory != GameCategory.BOARD_GAME) }
            item { NexScoreFocusButton(stringResource(R.string.nexscore_cat_sudoku), { selectedCategory = GameCategory.SUDOKU }, isTv = isTv, outlined = selectedCategory != GameCategory.SUDOKU) }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = if (isTv) 240.dp else 160.dp),
            contentPadding = PaddingValues(if (isTv) 28.dp else 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(filtered, key = { it.id }) { entry ->
                val accent = when (entry.category) {
                    GameCategory.SCOREBOARD -> NexScorePalette.Accent
                    GameCategory.DIGITAL -> NexScorePalette.Cyan
                    GameCategory.BOARD_GAME -> NexScorePalette.Amber
                    GameCategory.PARTY_DECK -> NexScorePalette.Rose
                    GameCategory.BOARD_GAME -> NexScorePalette.Amber
                    GameCategory.SUDOKU -> NexScorePalette.Emerald
                }
                val isFav = entry.id in state.favorites
                NexScoreFocusCard(onClick = { controller.openGame(entry.id) }, isTv = isTv, accentColor = accent) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(entry.emoji, fontSize = if (isTv) 26.sp else 20.sp)
                            NexScoreBadge(entry.category.name.replace('_', ' '), accent)
                            if (entry.isAdult) NexScoreBadge("18+", NexScorePalette.Amber)
                        }
                        NexScoreFocusButton(if (isFav) "★" else "☆", { controller.toggleFavorite(entry.id) }, isTv = isTv, outlined = !isFav)
                    }
                    Text(entry.displayName, color = NexScorePalette.TextPrimary, fontSize = if (isTv) 18.sp else 15.sp, fontWeight = FontWeight.Bold)
                    Text(entry.description, color = NexScorePalette.TextSecondary, fontSize = if (isTv) 13.sp else 11.sp, maxLines = 2)
                    Text("${entry.minPlayers}–${entry.maxPlayers} players", color = accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun PlayersPanel(controller: NexScoreController, state: NexScoreUiState, isTv: Boolean) {
    var nameInput by remember { mutableStateOf("") }
    var groupInput by remember { mutableStateOf("") }
    var selectedGroupMembers by remember(state.players) { mutableStateOf(state.players.map { it.id }.toSet()) }
    var editingPlayer by remember { mutableStateOf<Player?>(null) }

    LazyColumn(
        contentPadding = PaddingValues(if (isTv) 28.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    label = { Text(stringResource(R.string.nexscore_new_player_name)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = nexScoreTextFieldColors(),
                )
                NexScoreFocusButton("Add Player", {
                    controller.addPlayer(nameInput)
                    nameInput = ""
                }, isTv = isTv)
            }
        }
        items(state.players, key = { it.id }) { player ->
            NexScorePanel(isTv = isTv) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${player.emoji ?: "🎮"}  ${player.name}", color = NexScorePalette.TextPrimary, fontSize = if (isTv) 18.sp else 15.sp, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NexScoreFocusButton("Edit", { editingPlayer = player }, isTv = isTv, outlined = true)
                        NexScoreFocusButton("Remove", { controller.removePlayer(player.id) }, isTv = isTv, outlined = true)
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(10.dp))
            Text("Player Groups (${state.groups.size})", color = NexScorePalette.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.players, key = { "grp_${it.id}" }) { p ->
                    val included = p.id in selectedGroupMembers
                    NexScoreFocusButton(
                        "${if (included) "✓ " else ""}${p.name}",
                        { selectedGroupMembers = if (included) selectedGroupMembers - p.id else selectedGroupMembers + p.id },
                        isTv = isTv,
                        outlined = !included,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = groupInput,
                    onValueChange = { groupInput = it },
                    label = { Text("Group name (${selectedGroupMembers.size} selected)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = nexScoreTextFieldColors(),
                )
                NexScoreFocusButton("Save Group", {
                    controller.addGroup(groupInput, selectedGroupMembers.toList())
                    groupInput = ""
                }, isTv = isTv, enabled = groupInput.isNotBlank() && selectedGroupMembers.isNotEmpty())
            }
        }
        items(state.groups, key = { it.id }) { grp ->
            val names = grp.playerIds.joinToString(", ") { controller.playerName(it) }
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
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${grp.name} · ${grp.playerIds.size} members", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text(names, color = NexScorePalette.TextSecondary, fontSize = 12.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NexScoreFocusButton("Load Roster", { controller.loadGroupIntoRoster(grp.id) }, isTv = isTv, containerColor = NexScorePalette.Cyan)
                        NexScoreFocusButton("Delete", { controller.deleteGroup(grp.id) }, isTv = isTv, outlined = true)
                    }
                }
            }
        }
    }

    editingPlayer?.let { p ->
        var editName by remember(p.id) { mutableStateOf(p.name) }
        var editEmoji by remember(p.id) { mutableStateOf(p.emoji ?: "🎮") }
        AlertDialog(
            onDismissRequest = { editingPlayer = null },
            containerColor = NexScorePalette.SurfaceCard,
            title = { Text(stringResource(R.string.nexscore_edit_player), color = NexScorePalette.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = editName, onValueChange = { editName = it }, label = { Text(stringResource(R.string.nexscore_name)) }, singleLine = true, colors = nexScoreTextFieldColors())
                    OutlinedTextField(value = editEmoji, onValueChange = { editEmoji = it.take(2) }, label = { Text(stringResource(R.string.nexscore_emoji)) }, singleLine = true, colors = nexScoreTextFieldColors())
                }
            },
            confirmButton = {
                NexScoreFocusButton("Save", {
                    controller.updatePlayer(p.id, editName, emoji = editEmoji.ifBlank { "🎮" })
                    editingPlayer = null
                }, isTv = isTv)
            },
            dismissButton = { NexScoreFocusButton("Cancel", { editingPlayer = null }, isTv = isTv, outlined = true) },
        )
    }
}

@Composable
private fun HistoryPanel(controller: NexScoreController, state: NexScoreUiState, isTv: Boolean) {
    LazyColumn(
        contentPadding = PaddingValues(if (isTv) 28.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (state.sessions.isEmpty()) {
            item { Text(stringResource(R.string.nexscore_no_sessions_yet), color = NexScorePalette.TextSecondary) }
        }
        items(state.sessions, key = { it.id }) { session ->
            NexScorePanel(isTv = isTv) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(session.gameType.uppercase(), color = NexScorePalette.Accent, fontWeight = FontWeight.Bold)
                    Text(session.startTimeIso.take(16), color = NexScorePalette.TextSecondary, fontSize = 12.sp)
                }
                val line = session.scores.entries.joinToString(" · ") { (pid, sc) -> "${controller.playerName(pid)}: $sc" }
                Text(line, color = NexScorePalette.TextPrimary, fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun LeaderboardPanel(state: NexScoreUiState, isTv: Boolean) {
    LazyColumn(
        contentPadding = PaddingValues(if (isTv) 28.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.leaderboards.isEmpty()) {
            item { Text(stringResource(R.string.nexscore_no_leaderboard_yet), color = NexScorePalette.TextSecondary) }
        }
        state.leaderboards.forEach { (gameType, rows) ->
            item(key = gameType) {
                NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Emerald) {
                    Text(gameType.uppercase(), color = NexScorePalette.Emerald, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    rows.forEachIndexed { idx, entry ->
                        Text("#${idx + 1}  ${entry.playerName}  ·  ${entry.wins}W/${entry.gamesPlayed}G  ·  Best ${entry.bestScore}  ·  Total ${entry.totalScore}", color = NexScorePalette.TextPrimary, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

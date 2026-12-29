// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.game.FaserfBoardGridSurface
import de.faserf.nexscore.boards.BoardCoord
import de.faserf.nexscore.boards.BoardDifficulty
import de.faserf.nexscore.boards.BoardResult
import de.faserf.nexscore.boards.CheckersEngine
import de.faserf.nexscore.boards.ConnectFourEngine
import de.faserf.nexscore.boards.ReversiEngine
import de.faserf.nexscore.boards.UltimateTicTacToeEngine
import kotlinx.coroutines.delay
import androidx.compose.ui.res.stringResource

/** Native touch & 10-ft TV D-Pad interactive UI for the 4 Couch Board Games. */
@Composable
fun NexScoreBoardGameScreen(
    gameId: String,
    isTv: Boolean,
    onMatchFinish: (Map<String, Int>) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var vsBot by remember(gameId) { mutableStateOf(true) }
    var difficulty by remember(gameId) { mutableStateOf(BoardDifficulty.MEDIUM) }
    var tick by remember(gameId) { mutableStateOf(0) }

    val c4 = remember(gameId) { ConnectFourEngine() }
    val checkers = remember(gameId) { CheckersEngine() }
    val reversi = remember(gameId) { ReversiEngine() }
    val uttt = remember(gameId) { UltimateTicTacToeEngine() }
    var selectedFrom by remember(gameId) { mutableStateOf<BoardCoord?>(null) }

    val currentTurn = when (gameId) {
        "connect4" -> c4.state.currentPlayer
        "checkers" -> checkers.state.currentPlayer
        "reversi" -> reversi.state.currentPlayer
        else -> uttt.state.currentPlayer
    }
    val result = when (gameId) {
        "connect4" -> c4.state.result
        "checkers" -> checkers.state.result
        "reversi" -> reversi.state.result
        else -> uttt.state.result
    }

    // Autonomous paced bot turn loop
    LaunchedEffect(vsBot, currentTurn, result, tick) {
        if (!vsBot || result != BoardResult.IN_PROGRESS || currentTurn != 2) return@LaunchedEffect
        delay(550L)
        when (gameId) {
            "connect4" -> {
                val col = c4.chooseBotColumn(difficulty)
                if (col >= 0) c4.drop(col)
            }
            "checkers" -> checkers.chooseBotMove(difficulty)?.let { checkers.move(it.from, it.to) }
            "reversi" -> reversi.chooseBotMove(difficulty)?.let { reversi.place(it.row, it.col) }
            "ultimate_ttt" -> uttt.chooseBotMove(difficulty)?.let { uttt.place(it.row, it.col) }
        }
        tick++
    }

    LaunchedEffect(result) {
        if (result != BoardResult.IN_PROGRESS) {
            val scores = when (result) {
                BoardResult.P1_WIN -> mapOf("p1" to 1, "p2" to 0)
                BoardResult.P2_WIN -> mapOf("p1" to 0, "p2" to 1)
                else -> mapOf("p1" to 1, "p2" to 1)
            }
            onMatchFinish(scores)
        }
    }

    Column(
        modifier = modifier.fillMaxSize().padding(if (isTv) 20.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = when (result) {
                    BoardResult.P1_WIN -> "🏆 Player 1 wins!"
                    BoardResult.P2_WIN -> if (vsBot) "🤖 AI Bot wins!" else "🏆 Player 2 wins!"
                    BoardResult.DRAW -> "🤝 Draw!"
                    BoardResult.IN_PROGRESS -> if (currentTurn == 1) "Player 1's Turn" else if (vsBot) "Bot thinking…" else "Player 2's Turn"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = vsBot, onClick = { vsBot = !vsBot }, label = { Text(if (vsBot) "vs Bot" else "2P Local") })
                OutlinedButton(onClick = {
                    when (gameId) {
                        "connect4" -> c4.undo()
                        "checkers" -> checkers.undo()
                        "reversi" -> reversi.undo()
                        else -> uttt.undo()
                    }
                    selectedFrom = null; tick++
                }) { Text(stringResource(R.string.nexscore_undo)) }
                Button(onClick = {
                    when (gameId) {
                        "connect4" -> c4.reset()
                        "checkers" -> checkers.reset()
                        "reversi" -> reversi.reset()
                        else -> uttt.reset()
                    }
                    selectedFrom = null; tick++
                }) { Text(stringResource(R.string.nexscore_reset)) }
            }
        }
        if (vsBot) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BoardDifficulty.entries.forEach { d ->
                    FilterChip(
                        selected = difficulty == d,
                        onClick = { difficulty = d },
                        label = { Text("${d.name.lowercase().replaceFirstChar { it.uppercase() }} (${d.aiElo})") },
                    )
                }
            }
        }

        // Force recomposition on tick
        val unusedTick = tick
        when (gameId) {
            "connect4" -> {
                val st = c4.state
                FaserfBoardGridSurface(
                    rows = st.rows,
                    cols = st.cols,
                    frameColor = Color(0xFF1E1B4B),
                    cellContent = { r, c ->
                        val v = st.at(r, c)
                        val isWin = st.winningLine.any { it.row == r && it.col == c }
                        Box(
                            modifier = Modifier
                                .size(if (isTv) 42.dp else 34.dp)
                                .clip(CircleShape)
                                .background(
                                    when (v) {
                                        1 -> Color(0xFFF43F5E)
                                        2 -> Color(0xFFFBBF24)
                                        else -> Color(0xFF090A14)
                                    },
                                )
                                .then(if (isWin) Modifier.border(3.dp, Color.White, CircleShape) else Modifier),
                        )
                    },
                    onCellClick = { _, col ->
                        if (unusedTick >= 0 && (!vsBot || st.currentPlayer == 1) && c4.drop(col)) tick++
                    },
                )
            }
            "checkers" -> {
                val st = checkers.state
                val legal = checkers.legalMoves()
                FaserfBoardGridSurface(
                    rows = 8,
                    cols = 8,
                    frameColor = Color(0xFF1C1917),
                    cellContent = { r, c ->
                        val v = st.at(r, c)
                        val isSel = selectedFrom == BoardCoord(r, c)
                        val isDark = (r + c) % 2 == 1
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(if (isDark) Color(0xFF44403C) else Color(0xFFD6D3D1).copy(alpha = 0.25f))
                                .then(if (isSel) Modifier.border(2.dp, Color(0xFFFBBF24)) else Modifier),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (v != 0) {
                                Text(
                                    text = when (v) { 1 -> "●"; 2 -> "●"; 3 -> "♛"; else -> "♕" },
                                    color = if (v == 1 || v == 3) Color(0xFFF43F5E) else Color(0xFFFEF3C7),
                                    fontSize = if (isTv) 26.sp else 20.sp,
                                )
                            }
                        }
                    },
                    onCellClick = { r, c ->
                        val coord = BoardCoord(r, c)
                        if (vsBot && st.currentPlayer != 1) return@FaserfBoardGridSurface
                        val from = selectedFrom
                        if (from != null && legal.any { it.from == from && it.to == coord }) {
                            checkers.move(from, coord); selectedFrom = null; tick++
                        } else if (legal.any { it.from == coord }) {
                            selectedFrom = coord
                        }
                    },
                )
            }
            "reversi" -> {
                val st = reversi.state
                val legal = reversi.legalMoves().toSet()
                Text("● Black ${st.p1Score}  :  ○ White ${st.p2Score}", color = Color(0xFFCBD5E1), fontSize = 13.sp)
                FaserfBoardGridSurface(
                    rows = 8,
                    cols = 8,
                    frameColor = Color(0xFF064E3B),
                    cellContent = { r, c ->
                        val v = st.at(r, c)
                        when {
                            v == 1 -> Box(Modifier.size(28.dp).clip(CircleShape).background(Color(0xFF0F172A)))
                            v == 2 -> Box(Modifier.size(28.dp).clip(CircleShape).background(Color(0xFFF8FAFC)))
                            BoardCoord(r, c) in legal -> Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0x66FBBF24)))
                        }
                    },
                    onCellClick = { r, c ->
                        if ((!vsBot || st.currentPlayer == 1) && reversi.place(r, c)) tick++
                    },
                )
            }
            else -> {
                val st = uttt.state
                val legal = uttt.legalMoves().toSet()
                FaserfBoardGridSurface(
                    rows = 9,
                    cols = 9,
                    cellSpacing = 2.dp,
                    cellContent = { r, c ->
                        val sb = st.subBoardOf(r, c)
                        val v = st.at(r, c)
                        val isTarget = st.activeSubBoard == null || st.activeSubBoard == sb
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(if (isTarget && BoardCoord(r, c) in legal) Color(0x227C3AED) else Color.Transparent),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = when (v) { 1 -> "X"; 2 -> "O"; else -> "" },
                                color = if (v == 1) Color(0xFF38BDF8) else Color(0xFFF43F5E),
                                fontWeight = FontWeight.Black,
                                fontSize = if (isTv) 18.sp else 14.sp,
                            )
                        }
                    },
                    onCellClick = { r, c ->
                        if ((!vsBot || st.currentPlayer == 1) && uttt.place(r, c)) tick++
                    },
                )
            }
        }
    }
}

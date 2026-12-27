// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.agy.model.AgyChatSession
import de.faserf.agy.model.AgyTriageState
import de.faserf.designsystem.dpad.faserfFocus

private val AMBER_ACCENT = Color(0xFFF59E0B)
private val RED_ACCENT = Color(0xFFEF4444)
private val GREEN_ACCENT = Color(0xFF10B981)

/**
 * TV Home Shelf (`TV_TONAL_GLASS`): solid elevated D-pad focusable cards for
 * "Needs Attention" and "Running Agents" (zero blur on data cards).
 */
@Composable
fun AgyTvHomeShelf(
    sessions: List<AgyChatSession>,
    de: Boolean = false,
    onOpenQuickAnswer: (AgyChatSession) -> Unit,
    onSelectSession: (AgyChatSession) -> Unit,
    modifier: Modifier = Modifier,
) {
    val attention = sessions.filter { !it.archived && it.triageState.needsAttention }
    val running = sessions.filter { !it.archived && it.triageState == AgyTriageState.RUNNING }
    if (attention.isEmpty() && running.isEmpty()) return

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (attention.isNotEmpty()) {
            Text(
                text = if (de) "Aufmerksamkeit erforderlich (${attention.size})" else "Needs Attention (${attention.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(attention, key = { "att_${it.id}" }) { s ->
                    TvSessionCard(s, onClick = { onOpenQuickAnswer(s) })
                }
            }
        }
        if (running.isNotEmpty()) {
            Text(
                text = if (de) "Laufende Agenten (${running.size})" else "Running Agents (${running.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(running, key = { "run_${it.id}" }) { s ->
                    TvSessionCard(s, onClick = { onSelectSession(s) })
                }
            }
        }
    }
}

@Composable
private fun TvSessionCard(
    session: AgyChatSession,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val accent = when (session.triageState) {
        AgyTriageState.NEEDS_INPUT, AgyTriageState.WAITING_APPROVAL -> AMBER_ACCENT
        AgyTriageState.ERROR, AgyTriageState.BLOCKED_QUOTA -> RED_ACCENT
        AgyTriageState.DONE -> GREEN_ACCENT
        else -> cs.primary
    }
    val shape = RoundedCornerShape(16.dp)
    val doneSteps = session.steps.count { it.status == "done" || it.status == "skipped" }
    val progress = if (session.steps.isNotEmpty()) doneSteps.toFloat() / session.steps.size else 0f

    Surface(
        shape = shape,
        color = cs.surfaceContainerHigh,
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier
            .width(280.dp)
            .faserfFocus(shape)
            .clickable(onClick = onClick),
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Box(modifier = Modifier.width(5.dp).height(112.dp).background(accent))
            Column(
                modifier = Modifier.weight(1f).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = session.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${session.source.wireValue.uppercase()} · ${session.nodeName.ifBlank { "node" }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                )
                Text(
                    text = session.pendingQuestion?.prompt?.ifBlank { session.summary1l } ?: session.summary1l,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (session.steps.isNotEmpty()) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().height(4.dp),
                    )
                }
            }
        }
    }
}

/**
 * Chrome-only floating TV corner HUD pill for urgent agent input requests.
 */
@Composable
fun AgyTvCornerHudPill(
    session: AgyChatSession,
    de: Boolean = false,
    onAnswer: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    val accent = if (session.triageState == AgyTriageState.ERROR || session.triageState == AgyTriageState.BLOCKED_QUOTA) RED_ACCENT else AMBER_ACCENT

    Surface(
        shape = shape,
        color = cs.surfaceContainerHighest.copy(alpha = 0.95f),
        border = BorderStroke(1.5.dp, accent),
        tonalElevation = 8.dp,
        shadowElevation = 8.dp,
        modifier = modifier.width(360.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "${session.nodeName.ifBlank { "Agent" }} · ${session.title}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = session.pendingQuestion?.prompt?.ifBlank { session.summary1l } ?: session.summary1l,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onAnswer, modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp))) {
                    Text(if (de) "Antworten" else "Answer", maxLines = 1)
                }
                OutlinedButton(onClick = onDismiss, modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp))) {
                    Text(if (de) "Später" else "Dismiss", maxLines = 1)
                }
            }
        }
    }
}

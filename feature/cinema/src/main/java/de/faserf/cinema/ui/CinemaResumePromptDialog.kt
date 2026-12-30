// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import de.faserf.cinema.R
import java.util.Locale

/** Pure-JVM policy for showing the D-Pad-friendly Resume / Start Over prompt. */
object CinemaResumePolicy {
    private const val MIN_RESUME_POSITION_MS = 10_000L
    private const val NEAR_END_RATIO = 0.95

    /** Returns `true` when [positionMs] is meaningful (`>= 10s` and `< 95%` of [durationMs] if known). */
    fun shouldPrompt(positionMs: Long, durationMs: Long = 0L): Boolean {
        if (positionMs < MIN_RESUME_POSITION_MS) return false
        if (durationMs > 0L && positionMs >= (durationMs * NEAR_END_RATIO).toLong()) return false
        return true
    }

    /** Formats [positionMs] as `MM:SS` or `H:MM:SS`. */
    fun formatResumeLabel(positionMs: Long): String {
        val totalSec = (positionMs / 1_000L).coerceAtLeast(0L)
        val hours = totalSec / 3_600L
        val mins = (totalSec % 3_600L) / 60L
        val secs = totalSec % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }
}

/** Two-action D-Pad-friendly prompt allowing users to resume from a saved offset or restart from 0. */
@Composable
fun CinemaResumePromptDialog(
    title: String,
    positionMs: Long,
    onResume: () -> Unit,
    onStartOver: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.cinema_resume_playback_title)) },
        text = { Text("Continue \"$title\" from ${CinemaResumePolicy.formatResumeLabel(positionMs)} or start from the beginning.") },
        confirmButton = {
            Button(onClick = onResume) {
                Text("Resume at ${CinemaResumePolicy.formatResumeLabel(positionMs)}")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onStartOver) {
                Text(stringResource(R.string.cinema_start_over))
            }
        },
    )
}

// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.dnd

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import de.faserf.hamqtt.dnd.CevlonDndCoordinator
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Calm, non-nagging 3–5s Mindful Pause sheet displayed when opening a distracting app
 * during active Focus / DND (max once per 15-minute pass).
 */
@Composable
fun FocusMindfulPauseDialog(
    targetId: String,
    targetLabel: String,
    pauseSeconds: Int = 4,
    cooldownMin: Int = 15,
    onDismiss: () -> Unit,
    onProceed: () -> Unit,
) {
    var remaining by remember(targetId, pauseSeconds) { mutableIntStateOf(pauseSeconds.coerceIn(1, 15)) }
    val cfg = LocalConfiguration.current
    val de = remember(cfg) { (cfg.locales.get(0) ?: Locale.ENGLISH).language.equals("de", ignoreCase = true) }

    LaunchedEffect(targetId) {
        while (remaining > 0) {
            delay(1_000L)
            remaining -= 1
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = if (de) "Kurz durchatmen" else "Take a breath",
                    style = MaterialTheme.typography.headlineSmall,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (de) {
                        "Fokus ist aktiv. Möchtest du $targetLabel wirklich öffnen?"
                    } else {
                        "Focus is active. Do you still want to open $targetLabel?"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(20.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (de) "Zurück" else "Go back")
                    }
                    Button(
                        enabled = remaining == 0,
                        onClick = {
                            CevlonDndCoordinator.grantMindfulPass(targetId, cooldownMin)
                            onProceed()
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            if (remaining > 0) "${remaining}s"
                            else if (de) "+${cooldownMin}m Pass" else "+${cooldownMin}m pass",
                        )
                    }
                }
            }
        }
    }
}

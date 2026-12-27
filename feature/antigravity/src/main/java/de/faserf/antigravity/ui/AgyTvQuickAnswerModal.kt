// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import de.faserf.agy.model.AgyChatSession
import de.faserf.designsystem.dpad.faserfFocus

/**
 * D-pad-friendly Quick-Answer & Plan-Approval modal for Android TV and Phone.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AgyTvQuickAnswerModal(
    session: AgyChatSession,
    de: Boolean = false,
    onAnswerOption: (optionIndex: Int, label: String) -> Unit,
    onApprove: (approve: Boolean) -> Unit,
    onSendReply: (text: String) -> Unit,
    onContinueOnPhone: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var customReply by remember { mutableStateOf("") }
    val q = session.pendingQuestion
    val isApproval = q?.kind == "plan_approval" || q?.kind == "permission"
    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (spoken.isNotBlank()) customReply = spoken
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = cs.surfaceContainerHigh,
            tonalElevation = 10.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(session.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "${session.source.wireValue.uppercase()} · ${session.nodeName.ifBlank { "node" }}",
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                if (session.summary1l.isNotBlank()) {
                    Text(session.summary1l, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
                if (q != null && q.prompt.isNotBlank()) {
                    Text(q.prompt, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                }

                if (q != null && q.options.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        q.options.forEach { opt ->
                            val label = if (opt.recommended) "${opt.label} ★" else opt.label
                            if (opt.recommended) {
                                Button(
                                    onClick = { onAnswerOption(opt.index, opt.label) },
                                    modifier = Modifier.faserfFocus(RoundedCornerShape(14.dp)),
                                ) { Text(label) }
                            } else {
                                OutlinedButton(
                                    onClick = { onAnswerOption(opt.index, opt.label) },
                                    modifier = Modifier.faserfFocus(RoundedCornerShape(14.dp)),
                                ) { Text(label) }
                            }
                        }
                    }
                }

                if (isApproval) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onApprove(true) },
                            modifier = Modifier.faserfFocus(RoundedCornerShape(14.dp)),
                        ) { Text(if (de) "Genehmigen" else "Approve") }
                        OutlinedButton(
                            onClick = { onApprove(false) },
                            modifier = Modifier.faserfFocus(RoundedCornerShape(14.dp)),
                        ) { Text(if (de) "Ablehnen" else "Reject") }
                    }
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (canned in listOf("Proceed", "Stop", "Explain")) {
                        OutlinedButton(
                            onClick = { onSendReply(canned) },
                            modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
                        ) { Text(canned) }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = customReply,
                        onValueChange = { customReply = it },
                        placeholder = { Text(if (de) "Eigene Antwort…" else "Custom reply…") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = {
                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            }
                            runCatching { voiceLauncher.launch(intent) }
                        },
                        modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
                    ) {
                        Icon(Icons.Rounded.Mic, contentDescription = "Voice reply")
                    }
                    Button(
                        enabled = customReply.isNotBlank(),
                        onClick = { onSendReply(customReply.trim()) },
                        modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
                    ) { Text(if (de) "Senden" else "Send") }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    OutlinedButton(
                        onClick = onContinueOnPhone,
                        modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
                    ) {
                        Icon(Icons.Rounded.PhoneAndroid, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                        Text(if (de) "Am Handy fortsetzen" else "Continue on Phone")
                    }
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
                    ) { Text(if (de) "Schließen" else "Close") }
                }
            }
        }
    }
}

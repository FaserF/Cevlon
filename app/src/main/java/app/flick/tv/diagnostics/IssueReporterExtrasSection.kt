// SPDX-License-Identifier: MIT
package app.flick.tv.diagnostics

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.flick.tv.phone.LauncherShapeTokens
import de.faserf.issuereporter.DeviceFlowStart
import de.faserf.issuereporter.IssueAuthMethod
import de.faserf.issuereporter.IssueReporterConfig
import de.faserf.issuereporter.OpenGitHubIssue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import app.flick.tv.R

/**
 * GitHub OAuth Device Flow login and live open-issues viewer for [IssueReporterSettingsScreen].
 */
@Composable
internal fun IssueReporterExtrasSection(
    cfg: IssueReporterConfig,
    onConfigUpdated: (IssueReporterConfig) -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var deviceSession by remember { mutableStateOf<DeviceFlowStart?>(null) }
    var deviceStatus by remember { mutableStateOf("") }
    var openIssues by remember { mutableStateOf<List<OpenGitHubIssue>>(emptyList()) }
    var loadingIssues by remember { mutableStateOf(false) }
    var issuesError by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        Card(
            shape = LauncherShapeTokens.Group,
            colors = CardDefaults.cardColors(containerColor = Color(0xFF151F33)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.issue_github_device_login), color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                deviceSession?.let { ds ->
                    Text("Code: ${ds.userCode}", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text(ds.verificationUri, color = Color(0xFF94A3B8), style = MaterialTheme.typography.bodySmall)
                }
                if (deviceStatus.isNotBlank()) {
                    Text(deviceStatus, color = Color(0xFFCBD5E1), style = MaterialTheme.typography.labelSmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        shape = LauncherShapeTokens.Pill,
                        onClick = {
                            scope.launch {
                                deviceStatus = "Starting GitHub Device Login…"
                                val res = LauncherIssueReporterBridge.startDeviceLogin(context)
                                res.onSuccess { ds ->
                                    deviceSession = ds
                                    deviceStatus = "Open ${ds.verificationUri} and enter ${ds.userCode}"
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ds.verificationUri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    }
                                    val deadline = System.currentTimeMillis() + (ds.expiresInSeconds * 1000L)
                                    var intervalMs = (ds.intervalSeconds.coerceAtLeast(5)) * 1000L
                                    while (System.currentTimeMillis() < deadline) {
                                        delay(intervalMs)
                                        val poll = LauncherIssueReporterBridge.pollDeviceLogin(context, ds.deviceCode)
                                        val tok = poll.accessToken
                                        if (!tok.isNullOrBlank()) {
                                            onConfigUpdated(cfg.copy(authMethod = IssueAuthMethod.GITHUB_TOKEN, githubToken = tok))
                                            deviceSession = null
                                            deviceStatus = "GitHub account linked."
                                            onMessage("GitHub linked via Device Login")
                                            break
                                        }
                                        when (poll.error) {
                                            "authorization_pending", null -> Unit
                                            "slow_down" -> intervalMs = ((poll.intervalSeconds ?: 10).coerceAtLeast(5)) * 1000L
                                            else -> {
                                                deviceStatus = "Device Login stopped: ${poll.error}"
                                                break
                                            }
                                        }
                                    }
                                }.onFailure { err ->
                                    deviceStatus = "Failed: ${err.message}"
                                }
                            }
                        },
                    ) { Text(stringResource(R.string.issue_sign_in_github_device)) }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Open GitHub Issues (${openIssues.size})",
                style = MaterialTheme.typography.titleSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                shape = LauncherShapeTokens.Pill,
                enabled = !loadingIssues,
                onClick = {
                    scope.launch {
                        loadingIssues = true
                        issuesError = ""
                        val res = LauncherIssueReporterBridge.fetchOpenIssues(context, limit = 20)
                        loadingIssues = false
                        if (res.ok) openIssues = res.issues else issuesError = res.error.orEmpty()
                    }
                },
            ) { Text(if (loadingIssues) "Loading…" else "Refresh", maxLines = 1, softWrap = false) }
        }
        if (issuesError.isNotBlank()) {
            Text(issuesError, color = Color(0xFFF87171), style = MaterialTheme.typography.bodySmall)
        }
        openIssues.forEach { issue ->
            val keyBadge = issue.issueKey?.takeIf { it.isNotBlank() } ?: "#${issue.number}"
            val targetUrl = issue.htmlUrl.ifBlank {
                if (!issue.issueKey.isNullOrBlank() && cfg.scrumUrl.isNotBlank()) "${cfg.scrumUrl.trimEnd('/')}/#/scrum/${issue.issueKey}" else ""
            }
            val fixedTag = issue.fixedChannel.takeIf { it.isNotBlank() }?.let { " · fixed:$it" }.orEmpty()
            Card(
                shape = LauncherShapeTokens.Group,
                colors = CardDefaults.cardColors(containerColor = Color(0xFF151F33)),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    if (targetUrl.isNotBlank()) {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }
                },
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("$keyBadge ${issue.title}", color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${issue.labels.joinToString(", ").ifBlank { issue.status.ifBlank { "open" } }}$fixedTag · ${issue.comments} comments", color = Color(0xFF94A3B8), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

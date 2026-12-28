// SPDX-License-Identifier: MIT
package app.flick.tv.diagnostics

import android.content.Context
import app.flick.tv.BuildConfig
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.LauncherPreset
import de.faserf.issuereporter.AndroidIssueReporter
import de.faserf.issuereporter.DeviceFlowPollResult
import de.faserf.issuereporter.DeviceFlowStart
import de.faserf.issuereporter.EncryptedIssueReporterPrefs
import de.faserf.issuereporter.IssueReportMode
import de.faserf.issuereporter.IssueReportTarget
import de.faserf.issuereporter.IssueReporterStore
import de.faserf.issuereporter.OpenIssuesResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * App-level bridge connecting [AndroidIssueReporter] to `FlickApplication`.
 * Strict opt-in by default (`default`/`minimal_standalone`), auto-enabled under `faserf_default`.
 */
object LauncherIssueReporterBridge {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var instance: AndroidIssueReporter? = null

    fun get(context: Context): AndroidIssueReporter {
        return instance ?: synchronized(this) {
            instance ?: AndroidIssueReporter(
                store = IssueReporterStore(EncryptedIssueReporterPrefs(context.applicationContext)),
            ).also { rep ->
                val cur = rep.getConfig()
                val next = cur.copy(
                    appName = "Cevlon",
                    appVersion = BuildConfig.VERSION_NAME,
                    repo = cur.repo.ifBlank { "FaserF/Cevlon" },
                )
                if (next != cur) rep.updateConfig(next)
                instance = rep
            }
        }
    }

    private fun seedFromEcosystem(context: Context, reporter: AndroidIssueReporter) {
        val eco = runCatching { EcosystemConfigStore.get(context).current }.getOrNull() ?: return
        val hubBase = eco.hermesHubUrl.ifBlank { eco.mediaHubUrl }.trim().trimEnd('/')
        val tok = eco.hermesToken.ifBlank { eco.mediaHubToken }
        val shouldEnableFaserf = eco.activePreset.equals(LauncherPreset.FASERF_DEFAULT.id, ignoreCase = true)
        val cur = reporter.getConfig()
        val next = cur.copy(
            appName = "Cevlon",
            appVersion = BuildConfig.VERSION_NAME,
            repo = cur.repo.ifBlank { "FaserF/Cevlon" },
            relayUrl = cur.relayUrl.ifBlank { if (hubBase.isNotBlank()) "$hubBase/api/issue-reporter/relay" else "" },
            relayToken = cur.relayToken.ifBlank { tok },
            enabled = if (shouldEnableFaserf) true else cur.enabled,
            target = if (shouldEnableFaserf && hubBase.isNotBlank()) IssueReportTarget.SCRUM else cur.target,
            scrumUrl = cur.scrumUrl.ifBlank { hubBase },
            scrumToken = cur.scrumToken.ifBlank { tok },
            labels = if (cur.labels.contains("auto-reported")) listOf("bug", "area:android") else cur.labels,
            mode = if (shouldEnableFaserf && cur.mode == IssueReportMode.PREVIEW) IssueReportMode.COMMENT_ON_DUPLICATE else cur.mode,
        )
        if (next != cur) reporter.updateConfig(next)
        if (hubBase.isNotBlank()) {
            FaserfLogger.configureCentralSink(hubBase, tok, BuildConfig.VERSION_NAME, FaserfLogger.Level.ERROR)
        }
    }

    fun install(context: Context) {
        val appCtx = context.applicationContext
        val reporter = get(appCtx)
        reporter.installCrashHandler(appCtx)
        scope.launch { seedFromEcosystem(appCtx, reporter) }
        FaserfLogger.setErrorListener { _, source, message, error ->
            if (!source.equals("IssueReporter", ignoreCase = true)) {
                scope.launch {
                    runCatching { reporter.reportLogError(source, message, error) }
                }
            }
        }
    }

    fun processPendingAsync(context: Context) {
        val reporter = get(context)
        scope.launch {
            runCatching { reporter.processPendingCrashes() }
            runCatching { reporter.flushOutbox() }
        }
    }

    fun reportUiBug(context: Context, source: String, message: String, error: Throwable? = null) {
        val reporter = get(context)
        scope.launch {
            runCatching { reporter.reportUiError(source, message, error) }
        }
    }

    fun reportAnomaly(context: Context, anomalyType: String, source: String, message: String, details: Map<String, String> = emptyMap()) {
        val reporter = get(context)
        scope.launch {
            runCatching { reporter.reportAnomaly(anomalyType, source, message, details) }
        }
    }

    suspend fun fetchOpenIssues(context: Context, limit: Int = 25): OpenIssuesResult =
        withContext(Dispatchers.IO) { get(context).fetchOpenIssues(limit) }

    suspend fun startDeviceLogin(context: Context): Result<DeviceFlowStart> =
        withContext(Dispatchers.IO) { runCatching { get(context).startDeviceLogin() } }

    suspend fun pollDeviceLogin(context: Context, deviceCode: String): DeviceFlowPollResult =
        withContext(Dispatchers.IO) { get(context).pollDeviceLogin(deviceCode) }
}

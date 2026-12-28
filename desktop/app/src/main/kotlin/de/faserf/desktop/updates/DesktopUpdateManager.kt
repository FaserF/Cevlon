// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.updates

import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.desktop.ui.DesktopAboutMetadata
import de.faserf.desktop.windows.LauncherWindowsSupport
import de.faserf.updater.AppUpdateCheck
import de.faserf.updater.desktop.DesktopGitHubUpdateSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.Closeable
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * Cross-cutting Windows Desktop updater manager supporting GitHub Releases (default) +
 * SHA-256 verification, optional signed Sparkle Appcast feeds, `stable`/`beta`/`dev`
 * channels (auto-`4h` on `dev`), 3-tier auto-update, silent install with 10s cancellable
 * countdown or install-on-exit, playback deferral, OS toast alerts, and What's New modal.
 */
class DesktopUpdateManager(
    private val scope: CoroutineScope,
    private val http: OkHttpClient,
    private val preferencesProvider: () -> DesktopPreferences,
    private val onUpdatePreferences: ((DesktopPreferences) -> DesktopPreferences) -> Unit,
    private val currentVersionProvider: () -> String = { DesktopAboutMetadata.buildAboutInfo().versionName },
    private val isPlaybackActive: () -> Boolean = { false },
    private val onNotifyToast: (title: String, body: String) -> Unit = { _, _ -> },
    private val directory: Path = DesktopCache.dataDirectory().resolve("updates"),
    private val startInstaller: (installer: Path, args: List<String>) -> Unit = { file, args ->
        ProcessBuilder(listOf(file.toAbsolutePath().toString()) + args).start()
    },
    private val exitApp: () -> Unit = {},
) : Closeable {
    private val _state = MutableStateFlow(
        DesktopUpdateState(
            currentVersion = currentVersionProvider(),
            channel = DesktopUpdateChannel.fromWire(preferencesProvider().updateChannel),
            checkIntervalHours = preferencesProvider().updateCheckIntervalHours,
            autoPolicy = DesktopAutoUpdatePolicy.fromWire(preferencesProvider().updateAutoPolicy),
        ),
    )
    val state: StateFlow<DesktopUpdateState> = _state.asStateFlow()

    private val githubSource = DesktopGitHubUpdateSource(http)
    private var schedulerJob: Job? = null
    private var activeJob: Job? = null
    private var countdownJob: Job? = null
    @Volatile private var stagedInstallerPath: Path? = null

    fun start() {
        checkPostUpdateWhatsNew()
        restartScheduler(initialDelayMs = 30_000L)
    }

    fun setChannel(channel: DesktopUpdateChannel, explicitIntervalHours: Int? = null) {
        val prefs = preferencesProvider()
        val prev = DesktopUpdateChannel.fromWire(prefs.updateChannel)
        val nextInterval = DesktopUpdateLogic.effectiveIntervalForChannelChange(
            previous = prev,
            next = channel,
            currentIntervalHours = prefs.updateCheckIntervalHours,
            explicitIntervalHours = explicitIntervalHours,
        )
        onUpdatePreferences { it.copy(updateChannel = channel.wire, updateCheckIntervalHours = nextInterval) }
        if (_state.value.phase == DesktopUpdatePhase.CHECKING) {
            activeJob?.cancel()
            activeJob = null
        }
        _state.update { it.copy(channel = channel, checkIntervalHours = nextInterval, available = null) }
        restartScheduler(initialDelayMs = nextInterval * 3_600_000L)
        checkNow(userInitiated = true, replaceInFlight = true)
    }

    fun setCheckIntervalHours(hours: Int) {
        val normalized = if (hours in DesktopUpdateLogic.ALLOWED_INTERVAL_HOURS) hours else DesktopUpdateLogic.DEFAULT_INTERVAL_HOURS
        onUpdatePreferences { it.copy(updateCheckIntervalHours = normalized) }
        _state.update { it.copy(checkIntervalHours = normalized) }
        restartScheduler(initialDelayMs = normalized * 3_600_000L)
    }

    fun setAutoPolicy(policy: DesktopAutoUpdatePolicy) {
        onUpdatePreferences { it.copy(updateAutoPolicy = policy.wire) }
        _state.update { it.copy(autoPolicy = policy) }
    }

    fun snoozeFor24Hours() {
        val until = System.currentTimeMillis() + 24 * 3_600_000L
        onUpdatePreferences { it.copy(updateSnoozedUntilMs = until) }
        _state.update { it.copy(bannerDismissedForVersion = it.available?.version) }
    }

    fun skipAvailableVersion() {
        val ver = _state.value.available?.version ?: return
        onUpdatePreferences { it.copy(updateSkippedVersion = ver) }
        _state.update { it.copy(bannerDismissedForVersion = ver, message = "Skipped v$ver") }
    }

    fun dismissWhatsNew() {
        _state.update { it.copy(whatsNewRelease = null) }
    }

    fun dismissBanner() {
        _state.update { it.copy(bannerDismissedForVersion = it.available?.version) }
    }

    fun cancelActiveOperation() {
        countdownJob?.cancel()
        countdownJob = null
        activeJob?.cancel()
        activeJob = null
        _state.update {
            val fallback = if (stagedInstallerPath != null) DesktopUpdatePhase.READY
            else if (it.available != null) DesktopUpdatePhase.AVAILABLE
            else DesktopUpdatePhase.IDLE
            it.copy(phase = fallback, countdownSeconds = 0, progress = 0f, message = "Cancelled")
        }
    }

    fun checkNow(userInitiated: Boolean = true, replaceInFlight: Boolean = false) {
        if (activeJob?.isActive == true) {
            if (replaceInFlight && _state.value.phase == DesktopUpdatePhase.CHECKING) {
                activeJob?.cancel()
                activeJob = null
            } else {
                return
            }
        }
        activeJob = scope.launch {
            runCheck(userInitiated)
        }
    }

    fun downloadAndInstall(installAfterDownload: Boolean = true) {
        val update = _state.value.available ?: return
        if (activeJob?.isActive == true) return
        if (stagedInstallerPath != null && Files.isRegularFile(stagedInstallerPath!!)) {
            if (installAfterDownload) triggerInstall(stagedInstallerPath!!)
            return
        }
        activeJob = scope.launch {
            val staged = downloadAndVerify(update)
            if (staged != null && installAfterDownload) {
                triggerInstall(staged)
            }
        }
    }

    fun applyStagedUpdateOnExitIfPending() {
        val staged = stagedInstallerPath ?: return
        if (!_state.value.pendingInstallOnExit || !Files.isRegularFile(staged)) return
        val (exe, args) = DesktopPlatformUpdateHelper.buildInstallCommand(staged, preferencesProvider().updateSilentInstall)
        runCatching { startInstaller(exe, args) }
            .onFailure { err -> DesktopLog.w(TAG, err) { "Failed launching staged installer on exit" } }
    }

    private fun checkPostUpdateWhatsNew() {
        val current = currentVersionProvider()
        val prev = preferencesProvider().lastLaunchedVersion
        onUpdatePreferences { it.copy(lastLaunchedVersion = current) }
        if (prev.isNotBlank() && prev != current) {
            scope.launch {
                val repo = preferencesProvider().updateCustomRepo.trim().ifBlank { DesktopAboutMetadata.LAUNCHER_REPO }
                val entry = runCatching { fetchReleaseForTag(repo, current) }.getOrNull()
                    ?: DesktopReleaseNotesEntry(
                        tag = "v$current",
                        version = current,
                        publishedAt = "",
                        sections = emptyList(),
                        rawMarkdown = "Updated from v$prev to v$current.",
                    )
                _state.update { it.copy(whatsNewRelease = entry) }
            }
        }
    }

    private fun restartScheduler(initialDelayMs: Long) {
        schedulerJob?.cancel()
        val hours = preferencesProvider().updateCheckIntervalHours
        if (hours <= 0) return
        schedulerJob = scope.launch {
            if (initialDelayMs > 0L) delay(initialDelayMs)
            while (isActive) {
                runCatching { runCheck(userInitiated = false) }
                    .onFailure { if (it is CancellationException) throw it }
                val nextHours = preferencesProvider().updateCheckIntervalHours
                if (nextHours <= 0) break
                delay(nextHours * 3_600_000L)
            }
        }
    }

    internal suspend fun runCheck(userInitiated: Boolean): DesktopAvailableUpdate? {
        val prefs = preferencesProvider()
        val channel = DesktopUpdateChannel.fromWire(prefs.updateChannel)
        val installed = currentVersionProvider()
        _state.update {
            it.copy(
                currentVersion = installed,
                channel = channel,
                phase = DesktopUpdatePhase.CHECKING,
                message = null,
            )
        }
        val available = try {
            if (prefs.updateFeedUrl.isNotBlank()) {
                checkAppcastFeed(prefs.updateFeedUrl.trim(), channel)
            } else {
                val repo = prefs.updateCustomRepo.trim().ifBlank { DesktopAboutMetadata.LAUNCHER_REPO }
                checkGitHubReleases(repo, installed, channel)
            }
        } catch (err: CancellationException) {
            throw err
        } catch (err: Exception) {
            _state.update { it.copy(phase = DesktopUpdatePhase.ERROR, lastCheckedAtMs = System.currentTimeMillis(), message = err.message ?: "Update check failed") }
            return null
        }
        val now = System.currentTimeMillis()
        if (available == null) {
            _state.update { it.copy(phase = DesktopUpdatePhase.UP_TO_DATE, available = null, lastCheckedAtMs = now, message = "Up to date (v$installed)") }
            return null
        }
        val skipped = prefs.updateSkippedVersion.equals(available.version, ignoreCase = true)
        val snoozed = DesktopUpdateLogic.isSnoozed(prefs.updateSnoozedUntilMs, now)
        _state.update {
            it.copy(
                phase = DesktopUpdatePhase.AVAILABLE,
                available = available,
                lastCheckedAtMs = now,
                message = "Update v${available.version} available (${channel.label})",
                bannerDismissedForVersion = if (!userInitiated && (skipped || snoozed)) available.version else null,
            )
        }
        if (!userInitiated && (skipped || snoozed)) return available

        val playing = isPlaybackActive() && prefs.updateDeferDuringPlayback
        val policy = DesktopAutoUpdatePolicy.fromWire(prefs.updateAutoPolicy)
        if (!userInitiated && policy == DesktopAutoUpdatePolicy.CHECK_NOTIFY) {
            if (prefs.updateNotifyMode == "os_and_badge" && !playing) {
                onNotifyToast("${de.faserf.desktop.DesktopProjectIdentity.displayName} v${available.version}", "New ${channel.label} update available.")
            }
            return available
        }
        if (!userInitiated && policy in setOf(DesktopAutoUpdatePolicy.BACKGROUND_DOWNLOAD, DesktopAutoUpdatePolicy.AUTO_INSTALL)) {
            val staged = downloadAndVerify(available)
            if (staged != null) {
                if (policy == DesktopAutoUpdatePolicy.AUTO_INSTALL) {
                    if (playing) {
                        _state.update { it.copy(pendingInstallOnExit = true, message = "Update v${available.version} will install when playback stops or on exit.") }
                    } else {
                        startSilentCountdownInstall(staged, available.version)
                    }
                } else if (prefs.updateNotifyMode == "os_and_badge" && !playing) {
                    onNotifyToast("Update v${available.version} Ready", "Downloaded & verified. Click to install.")
                }
            }
        }
        return available
    }

    private suspend fun checkAppcastFeed(feedUrl: String, channel: DesktopUpdateChannel): DesktopAvailableUpdate? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(feedUrl).build()
        val xml = http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Feed returned HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }
        val item = Appcast.parse(xml, "windows").firstOrNull() ?: return@withContext null
        if (!DesktopUpdateLogic.isNewerVersion(item.version, currentVersionProvider())) return@withContext null
        DesktopAvailableUpdate(
            version = item.version,
            tag = "v${item.version}",
            publishedAt = "",
            downloadUrl = item.installer.url,
            assetName = LauncherWindowsSupport.INSTALLER_NAME,
            sizeBytes = item.installer.length,
            sha256 = null,
            checksumsUrl = null,
            channel = channel,
            changelogMarkdown = item.notesUrl?.let { "See release notes: $it" }.orEmpty(),
            changelogEntries = emptyList(),
            releaseUrl = item.notesUrl.orEmpty(),
            appcastItem = item,
        )
    }

    private suspend fun checkGitHubReleases(
        repo: String,
        installedVersion: String,
        channel: DesktopUpdateChannel,
    ): DesktopAvailableUpdate? = withContext(Dispatchers.IO) {
        val osName = System.getProperty("os.name").lowercase()
        val osToken = when {
            osName.contains("win") -> "windows"
            osName.contains("mac") || osName.contains("darwin") -> "macos"
            else -> "linux"
        }
        val archRaw = System.getProperty("os.arch").lowercase()
        val archToken = if (archRaw.contains("aarch64") || archRaw.contains("arm64")) "arm64" else "x64"
        val patterns = if (osToken == "windows") listOf("*.exe", "*.msi", "*.zip") else listOf("*.deb", "*.AppImage", "*.zip")
        val checked = githubSource.check(
            ownerRepo = repo,
            installedVersion = installedVersion,
            channel = channel.toShared(),
            patterns = patterns,
            os = osToken,
            arch = archToken,
            requireAsset = true,
        )
        when (checked) {
            is AppUpdateCheck.UpToDate -> null
            is AppUpdateCheck.Failed -> {
                if (checked.reason == "fallback_missing_assets") {
                    val tag = checked.lastKnown?.tagName ?: "a newer release"
                    error("GitHub API rate-limited; detected $tag without installer assets yet. Please retry shortly.")
                }
                error("Update check failed (${checked.reason})")
            }
            is AppUpdateCheck.Available -> {
                val asset = checked.asset ?: return@withContext null
                val target = checked.target
                val entries = checked.between.map { rel ->
                    val md = rel.body.trim()
                    DesktopReleaseNotesEntry(
                        tag = rel.tagName,
                        version = rel.tagName.removePrefix("v"),
                        publishedAt = rel.publishedAt.take(10),
                        sections = DesktopUpdateLogic.parseChangelogSections(md),
                        rawMarkdown = md,
                    )
                }
                val combinedMd = entries.joinToString("\n\n---\n\n") { "## ${it.tag}\n\n${it.rawMarkdown}" }
                val checksumUrl = target.assets.firstOrNull { it.name.equals("SHA256SUMS.txt", ignoreCase = true) }?.browserDownloadUrl
                DesktopAvailableUpdate(
                    version = target.tagName.removePrefix("v"),
                    tag = target.tagName,
                    publishedAt = target.publishedAt.take(10),
                    downloadUrl = asset.browserDownloadUrl,
                    assetName = asset.name,
                    sizeBytes = asset.size,
                    sha256 = checked.sha256,
                    checksumsUrl = checksumUrl,
                    channel = channel,
                    changelogMarkdown = combinedMd,
                    changelogEntries = entries,
                    releaseUrl = target.htmlUrl,
                )
            }
        }
    }

    private suspend fun fetchReleaseForTag(repo: String, version: String): DesktopReleaseNotesEntry? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$repo/releases/tags/v${version.removePrefix("v")}")
            .header("Accept", "application/vnd.github+json")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext null
            val obj = org.json.JSONObject(resp.body?.string().orEmpty())
            val md = obj.optString("body").trim()
            DesktopReleaseNotesEntry(
                tag = obj.optString("tag_name"),
                version = version.removePrefix("v"),
                publishedAt = obj.optString("published_at").take(10),
                sections = DesktopUpdateLogic.parseChangelogSections(md),
                rawMarkdown = md,
            )
        }
    }

    private suspend fun downloadAndVerify(update: DesktopAvailableUpdate): Path? = withContext(Dispatchers.IO) {
        Files.createDirectories(directory)
        val target = directory.resolve(update.assetName)
        _state.update { it.copy(phase = DesktopUpdatePhase.DOWNLOADING, progress = 0f, downloadedBytes = 0L, totalBytes = update.sizeBytes, message = "Downloading v${update.version}…") }
        try {
            val req = Request.Builder().url(update.downloadUrl).build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Download answered HTTP ${resp.code}")
                val body = resp.body ?: error("Empty download response")
                val total = if (update.sizeBytes > 0) update.sizeBytes else body.contentLength()
                var written = 0L
                body.byteStream().use { input ->
                    Files.newOutputStream(target).use { output ->
                        val buf = ByteArray(1 shl 15)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            written += n
                            val pct = if (total > 0) (written.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                            _state.update { it.copy(progress = pct, downloadedBytes = written, totalBytes = total) }
                        }
                    }
                }
            }
            _state.update { it.copy(phase = DesktopUpdatePhase.VERIFYING, progress = 1f, message = "Verifying SHA-256…") }
            val expectedSha = update.sha256 ?: update.checksumsUrl?.let { url ->
                val sums = http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (r.isSuccessful) r.body?.string().orEmpty() else ""
                }
                UpdateSignature.parseSha256Sums(sums)[update.assetName]
            }
            if (expectedSha == null || !UpdateSignature.verifySha256(target, expectedSha)) {
                Files.deleteIfExists(target)
                _state.update { it.copy(phase = DesktopUpdatePhase.ERROR, message = "SHA-256 verification failed for ${update.assetName}") }
                return@withContext null
            }
            stagedInstallerPath = target
            _state.update { it.copy(phase = DesktopUpdatePhase.READY, message = "v${update.version} verified & ready to install.") }
            target
        } catch (err: CancellationException) {
            Files.deleteIfExists(target)
            throw err
        } catch (err: Exception) {
            Files.deleteIfExists(target)
            _state.update { it.copy(phase = DesktopUpdatePhase.ERROR, message = err.message ?: "Download failed") }
            null
        }
    }

    private fun startSilentCountdownInstall(staged: Path, version: String) {
        countdownJob?.cancel()
        countdownJob = scope.launch {
            onNotifyToast("Installing v$version in 10s", "Open ${de.faserf.desktop.DesktopProjectIdentity.displayName} to cancel.")
            for (sec in 10 downTo 1) {
                _state.update { it.copy(phase = DesktopUpdatePhase.COUNTDOWN_INSTALL, countdownSeconds = sec, message = "Installing v$version silently in ${sec}s…") }
                delay(1_000L)
            }
            triggerInstall(staged)
        }
    }

    private fun triggerInstall(staged: Path) {
        _state.update { it.copy(phase = DesktopUpdatePhase.INSTALLING, countdownSeconds = 0, message = "Launching installer…") }
        runCatching {
            val (exe, args) = DesktopPlatformUpdateHelper.buildInstallCommand(staged, preferencesProvider().updateSilentInstall)
            startInstaller(exe, args)
            exitApp()
        }.onFailure { err ->
            _state.update { it.copy(phase = DesktopUpdatePhase.ERROR, message = "Failed to launch installer: ${err.message}") }
        }
    }

    override fun close() {
        countdownJob?.cancel()
        activeJob?.cancel()
        schedulerJob?.cancel()
    }

    companion object {
        private const val TAG = "DesktopUpdateManager"
    }
}

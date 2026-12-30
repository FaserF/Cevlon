// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.os.Build
import de.faserf.common.EcosystemConfigStore
import de.faserf.updater.InstallPhase
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.SessionInstaller
import de.faserf.updater.SplitApkInstaller
import de.faserf.updater.UpdateTargetKind
import de.faserf.updater.root.RootInstaller
import de.faserf.updater.shizuku.ShizukuInstaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Downloads single APKs or split bundles (`.apkm`/`.xapk`/`.apks`) with atomic `.part` HTTP Range
 * resume, verifies SHA-256 and signing-certificate compatibility, and installs via tiered
 * escalation: Loopback ADB -> Shizuku -> Root -> External Installer Chooser (fallback SessionInstaller).
 */
internal class FleetApkInstaller(
    private val context: Context,
    private val configStore: EcosystemConfigStore,
    private val adb: LoopbackAdbClient,
    private val http: OkHttpClient,
    private val onProgress: (ManagedUpdateItem) -> Unit,
) {
    suspend fun downloadAndInstall(item: ManagedUpdateItem): Unit {
        downloadAndInstallWithResult(item)
    }

    /** Downloads, SHA-256/signature verifies, and installs [item]. Returns `true` when installation/handoff succeeded. */
    suspend fun downloadAndInstallWithResult(
        item: ManagedUpdateItem,
        silentOnly: Boolean = false,
    ): Boolean = withContext(Dispatchers.IO) {
        val cfg = configStore.current
        if (item.downloadUrl.isBlank()) return@withContext false
        val ext = if (item.isSplitBundle) "apkm" else "apk"
        val outDir = File(context.cacheDir, "fleet_updates").apply { mkdirs() }
        FleetExternalInstaller.pruneStaleFiles(outDir, keepName = "${item.id}.$ext.part")
        val partFile = File(outDir, "${item.id}.$ext.part")
        val file = File(outDir, "${item.id}.$ext")
        onProgress(item.copy(phase = InstallPhase.DOWNLOADING, progressPct = 0, subtitle = "Downloading package...", error = ""))

        val ok = runCatching {
            val token = if (item.kind == UpdateTargetKind.MORPHE_APP) cfg.morphePortalToken else ""
            downloadWithResume(http, item.downloadUrl, partFile, token) { pct, resumed ->
                val prefix = if (resumed) "Resuming" else "Downloading"
                onProgress(item.copy(phase = InstallPhase.DOWNLOADING, progressPct = pct, subtitle = "$prefix ($pct%)..."))
            }
            if (file.exists()) file.delete()
            if (!partFile.renameTo(file)) {
                partFile.copyTo(file, overwrite = true)
                partFile.delete()
            }
            true
        }.getOrElse { err ->
            val errMsg = err.message.orEmpty().ifBlank { "download failed" }
            onProgress(item.copy(phase = InstallPhase.FAILED, progressPct = null, subtitle = "Download failed", error = "[download] $errMsg"))
            false
        }
        if (!ok) return@withContext false

        val expectedSha = item.sha256.trim().removePrefix("sha256:").lowercase()
        if (expectedSha.length == 64) {
            val actualSha = computeSha256(file)
            if (actualSha != expectedSha) {
                file.delete()
                onProgress(
                    item.copy(
                        phase = InstallPhase.FAILED,
                        progressPct = null,
                        subtitle = "SHA-256 mismatch",
                        error = "[integrity] Expected $expectedSha, got $actualSha",
                    ),
                )
                return@withContext false
            }
        }

        val sigCheck = FleetApkSignatureVerifier.verify(context, file, item.packageName)
        if (sigCheck is SignatureCheckResult.Mismatch) {
            file.delete()
            onProgress(
                item.copy(
                    phase = InstallPhase.FAILED,
                    progressPct = null,
                    subtitle = "Signing key mismatch",
                    error = "[signature] Signing key mismatch for ${sigCheck.packageName}. Uninstall existing app or use original source.",
                ),
            )
            return@withContext false
        }

        val shizukuLive = PrivilegeCommandExecutor.isShizukuAvailable(context)
        val rootLive = PrivilegeCommandExecutor.isRootAvailable()
        val useShizuku = cfg.updateShizukuEnabled || shizukuLive
        val useRoot = cfg.updateRootEnabled || (silentOnly && rootLive)
        val method = when {
            cfg.localAdbEnabled -> "adb"
            useShizuku && shizukuLive -> "shizuku"
            useRoot && rootLive -> "root"
            silentOnly -> {
                file.delete()
                return@withContext false
            }
            !item.isSplitBundle -> "chooser"
            else -> "session"
        }
        onProgress(item.copy(phase = InstallPhase.INSTALLING, progressPct = 95, subtitle = "Installing via $method...", error = ""))
        var handedOffExternally = false
        val installRes = when (method) {
            "adb" -> {
                val splitDir = File(outDir, "splits_${item.id}")
                val splits = runCatching {
                    SplitApkInstaller.extractSplits(file, splitDir, Build.SUPPORTED_ABIS.toList())
                }.getOrDefault(listOf(file))
                adb.installMultipleApks(splits, replace = true, cfg.localAdbHost, cfg.localAdbPort)
                    .also { if (SplitApkInstaller.isSplitBundle(file)) splitDir.deleteRecursively() }
                    .map { Unit }
            }
            "chooser" -> {
                val chooserRes = FleetExternalInstaller.launchChooser(context, file, "Install ${item.title}")
                if (chooserRes.isSuccess) {
                    handedOffExternally = true
                    chooserRes
                } else {
                    SessionInstaller().install(context, file, item.packageName.ifBlank { null })
                }
            }
            else -> {
                val noFallback = object : de.faserf.updater.Installer {
                    override suspend fun install(context: Context, apkFile: File): Result<Unit> =
                        Result.failure(IllegalStateException("Silent installer unavailable"))
                }
                val terminal = if (silentOnly) noFallback else SessionInstaller()
                val root = RootInstaller(enabled = useRoot, fallback = terminal)
                val shizuku = ShizukuInstaller(enabled = useShizuku, fallback = root)
                shizuku.install(context, file, item.packageName.ifBlank { null })
            }
        }
        if (!handedOffExternally) {
            file.delete()
        }

        if (installRes.isSuccess) {
            if (!handedOffExternally && item.kind == UpdateTargetKind.MORPHE_APP && item.packageName.isNotBlank()) {
                MorpheBuildPrefs.recordInstalled(context, item.packageName, item.sha256, item.sourceRef)
            }
            onProgress(
                item.copy(
                    installedVersion = if (handedOffExternally) item.installedVersion else item.latestVersion,
                    hasUpdate = if (handedOffExternally) item.hasUpdate else false,
                    phase = InstallPhase.DONE,
                    progressPct = 100,
                    subtitle = if (handedOffExternally) "Opened installer chooser" else "Installed via $method",
                    error = "",
                ),
            )
            true
        } else {
            val errMsg = installRes.exceptionOrNull()?.message?.ifBlank { null } ?: "install failed"
            onProgress(
                item.copy(
                    phase = InstallPhase.FAILED,
                    progressPct = null,
                    subtitle = "Install failed via $method",
                    error = "[$method] $errMsg",
                ),
            )
            false
        }
    }

    companion object {
        internal fun downloadWithResume(
            http: OkHttpClient,
            url: String,
            partFile: File,
            morpheFeedToken: String = "",
            allowRangeRetry: Boolean = true,
            onProgress: (percent: Int, resumed: Boolean) -> Unit,
        ) {
            val existingBytes = if (partFile.exists()) partFile.length().coerceAtLeast(0L) else 0L
            val req = Request.Builder().url(url).apply {
                if (morpheFeedToken.isNotBlank()) header("X-Feed-Token", morpheFeedToken)
                if (existingBytes > 0L) header("Range", "bytes=$existingBytes-")
            }.build()
            http.newCall(req).execute().use { resp ->
                if (resp.code == 416 && existingBytes > 0L && allowRangeRetry) {
                    partFile.delete()
                    downloadWithResume(http, url, partFile, morpheFeedToken, allowRangeRetry = false, onProgress)
                    return
                }
                if (!resp.isSuccessful) error("Download HTTP ${resp.code}")
                val body = resp.body ?: error("Empty body")
                val append = existingBytes > 0L && resp.code == 206
                val total = when {
                    append && body.contentLength() > 0L -> existingBytes + body.contentLength()
                    body.contentLength() > 0L -> body.contentLength()
                    else -> -1L
                }
                var readTotal = if (append) existingBytes else 0L
                var lastPct = -1
                body.byteStream().use { input ->
                    FileOutputStream(partFile, append).use { output ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            readTotal += n
                            if (total > 0L) {
                                val pct = ((readTotal * 100L) / total).toInt().coerceIn(0, 99)
                                if (pct != lastPct && pct % 5 == 0) {
                                    lastPct = pct
                                    onProgress(pct, append)
                                }
                            }
                        }
                    }
                }
            }
        }

        fun computeSha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        fun resolveInstallMethod(cfg: de.faserf.common.FaserfRuntimeConfig): String = when {
            cfg.localAdbEnabled -> "adb"
            cfg.updateShizukuEnabled -> "shizuku"
            cfg.updateRootEnabled -> "root"
            else -> "chooser"
        }
    }
}

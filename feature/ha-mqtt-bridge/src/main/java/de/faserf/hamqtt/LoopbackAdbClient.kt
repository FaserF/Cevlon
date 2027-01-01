package de.faserf.hamqtt

import android.util.Log
import dadb.AdbKeyPair
import dadb.Dadb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

/**
 * On-device local ADB loopback client (`dev.mobile:dadb` connecting to 127.0.0.1:5555).
 * Uses an ephemeral 15-second idle-lease auto-close so `127.0.0.1:5555` is never held open idle.
 */
class LoopbackAdbClient(
    private val keyDir: File,
    private val idleLeaseMs: Long = DEFAULT_IDLE_LEASE_MS,
) : Closeable {
    private val mutex = Mutex()
    private val opMutex = Mutex()
    private val leaseScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var idleCloseJob: Job? = null
    private var inFlight: Int = 0
    private var dadb: Dadb? = null
    @Volatile
    var connected: Boolean = false
        private set
    @Volatile
    var lastError: String = ""
        private set

    private fun scheduleIdleCloseLocked() {
        idleCloseJob?.cancel()
        idleCloseJob = leaseScope.launch {
            delay(idleLeaseMs)
            mutex.withLock {
                if (dadb != null && inFlight == 0) {
                    runCatching { dadb?.close() }
                    dadb = null
                    connected = false
                    Log.d(TAG, "Loopback ADB idle lease expired (${idleLeaseMs}ms); closed")
                }
            }
        }
    }

    private suspend fun <T> withLease(host: String, port: Int, block: (Dadb) -> T): Result<T> =
        withContext(Dispatchers.IO) {
            opMutex.withLock {
                val conn = mutex.withLock {
                    if (!ensureConnectedLocked(host, port)) {
                        return@withContext Result.failure(IllegalStateException("Local ADB unavailable: $lastError"))
                    }
                    idleCloseJob?.cancel()
                    inFlight++
                    dadb
                } ?: return@withContext Result.failure(IllegalStateException("No ADB session"))
                try {
                    Result.success(block(conn))
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    mutex.withLock {
                        runCatching { dadb?.close() }
                        connected = false
                        dadb = null
                        lastError = err.message ?: "ADB error"
                    }
                    Result.failure(err)
                } finally {
                    mutex.withLock {
                        inFlight = (inFlight - 1).coerceAtLeast(0)
                        if (inFlight == 0 && dadb != null) scheduleIdleCloseLocked()
                    }
                }
            }
        }

    private fun ensureKeyPair(): AdbKeyPair {
        val priv = File(keyDir, "adbkey")
        val pub = File(keyDir, "adbkey.pub")
        if (!priv.exists() || !pub.exists()) {
            keyDir.mkdirs()
            AdbKeyPair.generate(priv, pub)
        }
        return AdbKeyPair.read(priv, pub)
    }

    private fun ensureConnectedLocked(host: String, port: Int): Boolean {
        if (dadb != null && connected) {
            scheduleIdleCloseLocked()
            return true
        }
        return runCatching {
            val keys = ensureKeyPair()
            val conn = Dadb.create(host, port, keys)
            val probe = conn.shell("echo ok")
            if (!probe.allOutput.contains("ok")) error("ADB probe failed")
            dadb = conn
            connected = true
            lastError = ""
            scheduleIdleCloseLocked()
            Log.i(TAG, "Loopback ADB connected to $host:$port (idle lease ${idleLeaseMs}ms)")
            true
        }.getOrElse { err ->
            idleCloseJob?.cancel()
            connected = false
            lastError = err.message ?: "ADB connect failed"
            dadb = null
            Log.w(TAG, "Loopback ADB connect failed ($host:$port): $lastError")
            false
        }
    }

    suspend fun ensureConnected(host: String = "127.0.0.1", port: Int = 5555): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock { ensureConnectedLocked(host, port) }
        }

    suspend fun shell(command: String, host: String = "127.0.0.1", port: Int = 5555): Result<String> =
        withLease(host, port) { conn ->
            val res = conn.shell(command)
            if (res.exitCode != 0 && res.allOutput.isBlank()) error("exit=${res.exitCode}")
            res.allOutput
        }

    suspend fun pushFile(localFile: File, remotePath: String, host: String = "127.0.0.1", port: Int = 5555): Result<Unit> {
        if (!localFile.exists()) return Result.failure(IllegalArgumentException("Local file missing"))
        return withLease(host, port) { conn -> conn.push(localFile, remotePath) }
    }

    suspend fun installApk(
        apkFile: File,
        replace: Boolean = true,
        host: String = "127.0.0.1",
        port: Int = 5555,
        detachedSelfUpdate: Boolean = false,
        relaunchComponent: String? = null,
    ): Result<String> {
        if (!apkFile.exists()) return Result.failure(IllegalArgumentException("APK missing"))
        val remoteTmp = "/data/local/tmp/faserf_update_${System.currentTimeMillis()}.apk"
        return withLease(host, port) { conn ->
            conn.push(apkFile, remoteTmp)
            if (detachedSelfUpdate) {
                conn.shell(buildDetachedSelfUpdateCommand(remoteTmp, replace, relaunchComponent))
                return@withLease "detached-self-update-scheduled"
            }
            val flags = if (replace) "-r -d" else ""
            val out = conn.shell("pm install $flags \"$remoteTmp\"; rc=$?; rm -f \"$remoteTmp\"; exit \$rc")
            if (!out.allOutput.contains("Success", ignoreCase = true)) {
                error("pm install failed: ${out.allOutput.take(200)}")
            }
            out.allOutput
        }
    }

    suspend fun installMultipleApks(
        apks: List<File>,
        replace: Boolean = true,
        host: String = "127.0.0.1",
        port: Int = 5555,
    ): Result<String> {
        if (apks.isEmpty()) return Result.failure(IllegalArgumentException("No APK splits provided"))
        if (apks.size == 1) return installApk(apks.first(), replace, host, port)
        val stamp = System.currentTimeMillis()
        return withLease(host, port) { conn ->
            val remoteFiles = mutableListOf<Pair<File, String>>()
            try {
                apks.forEachIndexed { idx, file ->
                    val remote = "/data/local/tmp/faserf_split_${stamp}_$idx.apk"
                    conn.push(file, remote)
                    remoteFiles.add(file to remote)
                }
                val totalSize = apks.sumOf { it.length() }
                val flags = if (replace) "-r -d" else ""
                val createOut = conn.shell("pm install-create $flags -S $totalSize").allOutput
                val sid = Regex("""\[(\d+)]""").find(createOut)?.groupValues?.get(1)
                    ?: error("pm install-create failed: ${createOut.take(200)}")
                remoteFiles.forEachIndexed { idx, (file, remote) ->
                    val wOut = conn.shell("pm install-write -S ${file.length()} $sid split_$idx.apk \"$remote\"").allOutput
                    if (!wOut.contains("Success", ignoreCase = true)) {
                        conn.shell("pm install-abandon $sid")
                        error("pm install-write failed: ${wOut.take(200)}")
                    }
                }
                val commitOut = conn.shell("pm install-commit $sid").allOutput
                if (!commitOut.contains("Success", ignoreCase = true)) {
                    error("pm install-commit failed: ${commitOut.take(200)}")
                }
                commitOut
            } finally {
                remoteFiles.forEach { (_, remote) -> runCatching { conn.shell("rm -f \"$remote\"") } }
            }
        }
    }

    suspend fun sendKeyEvent(keyCode: Int, host: String = "127.0.0.1", port: Int = 5555): Result<String> =
        shell("input keyevent $keyCode", host, port)

    suspend fun inputText(text: String, host: String = "127.0.0.1", port: Int = 5555): Result<String> {
        val safe = text.replace("'", "'\"'\"'").replace(" ", "%s")
        return shell("input text '$safe'", host, port)
    }

    suspend fun discoverMacAddress(host: String = "127.0.0.1", port: Int = 5555): String =
        shell("cat /sys/class/net/eth0/address 2>/dev/null || cat /sys/class/net/wlan0/address 2>/dev/null", host, port)
            .getOrNull()
            ?.lineSequence()
            ?.map { it.trim().lowercase() }
            ?.firstOrNull { it.matches(Regex("^([0-9a-f]{2}:){5}[0-9a-f]{2}$")) }
            .orEmpty()

    fun disconnect() {
        idleCloseJob?.cancel()
        idleCloseJob = null
        runCatching { dadb?.close() }
        dadb = null
        connected = false
    }

    override fun close() {
        disconnect()
    }

    companion object {
        private const val TAG = "LoopbackAdbClient"
        const val DEFAULT_IDLE_LEASE_MS = 15_000L
        private val SAFE_COMPONENT_RE = Regex("^[A-Za-z0-9._/$]+$")

        internal fun buildDetachedSelfUpdateCommand(
            remoteApkPath: String,
            replace: Boolean,
            relaunchComponent: String?,
        ): String {
            require(remoteApkPath.startsWith("/data/local/tmp/") && !remoteApkPath.contains('"') && !remoteApkPath.contains('\'')) {
                "Unsafe remote APK path"
            }
            val flags = if (replace) "-r -d" else ""
            val relaunch = relaunchComponent?.trim()?.takeIf { it.isNotEmpty() }?.also { comp ->
                require(SAFE_COMPONENT_RE.matches(comp)) { "Unsafe relaunch component" }
            }?.let { comp -> "; am start -n '$comp' >> /data/local/tmp/faserf_self_update.log 2>&1" }.orEmpty()
            return "nohup sh -c 'sleep 1; pm install $flags \"$remoteApkPath\" > /data/local/tmp/faserf_self_update.log 2>&1; " +
                "rm -f \"$remoteApkPath\"$relaunch' >/dev/null 2>&1 &"
        }
    }
}

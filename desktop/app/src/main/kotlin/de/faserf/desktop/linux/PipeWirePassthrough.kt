// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.linux

import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * Probes PipeWire (`pw-dump`) audio sinks on Linux to return only the IEC958 passthrough
 * codecs WirePlumber can link (avoiding silent audio fallback loops).
 */
object PipeWirePassthrough {
    private const val MAX_OUTPUT_BYTES = 2 * 1024 * 1024
    private val MPV_CODEC_MAP = mapOf(
        "ac3" to "ac3",
        "eac3" to "eac3",
        "truehd" to "truehd",
        "dts" to "dts",
        "dtshd" to "dts-hd",
        "dts-hd" to "dts-hd",
    )
    private val MEDIA_CLASS_SINK_RE = Regex(""""media\.class"\s*:\s*"Audio/Sink"""")
    private val IEC_ARRAY_RE = Regex(""""iec958Codecs"\s*:\s*\[([^\]]*)]""")
    private val QUOTED_TOKEN_RE = Regex(""""([^"]+)"""")

    private const val NEGATIVE_CACHE_TTL_NS = 60_000_000_000L

    private val stateLock = Any()
    private var cachedCodecs: List<String>? = null
    private var negativeCachedAtNs: Long? = null
    private var probeInFlight: Boolean = false
    private var probeGeneration: Long = 0L
    private val pendingCallbacks = mutableListOf<(List<String>) -> Unit>()

    internal fun resetCacheForTests() {
        synchronized(stateLock) {
            probeGeneration++
            cachedCodecs = null
            negativeCachedAtNs = null
            probeInFlight = false
            pendingCallbacks.clear()
        }
    }

    /** Extracts top-level JSON objects while respecting string quotes and escapes. */
    private fun extractTopLevelObjects(rawJson: String): List<String> {
        val objects = mutableListOf<String>()
        var depth = 0
        var start = -1
        var inString = false
        var escaped = false
        for (i in rawJson.indices) {
            val ch = rawJson[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{' -> {
                    if (depth == 0) start = i
                    depth++
                }
                '}' -> {
                    if (depth > 0) {
                        depth--
                        if (depth == 0 && start >= 0) {
                            objects += rawJson.substring(start, i + 1)
                            start = -1
                        }
                    }
                }
            }
        }
        return objects
    }

    /** Pure parser over raw `pw-dump` JSON output (dependency-free, object-scoped). */
    fun parseCodecsFromPwDump(rawJson: String): List<String> {
        if (rawJson.isBlank()) return emptyList()
        val codecs = linkedSetOf<String>()
        for (obj in extractTopLevelObjects(rawJson)) {
            if (!MEDIA_CLASS_SINK_RE.containsMatchIn(obj)) continue
            for (arrMatch in IEC_ARRAY_RE.findAll(obj)) {
                for (tok in QUOTED_TOKEN_RE.findAll(arrMatch.groupValues[1])) {
                    val raw = tok.groupValues[1].trim().lowercase()
                    MPV_CODEC_MAP[raw]?.let(codecs::add)
                }
            }
        }
        return codecs.toList()
    }

    /** Returns cached probe result immediately without blocking the UI thread; refreshes async if cold or TTL expired. */
    fun getCachedOrProbeAsync(onReady: ((List<String>) -> Unit)? = null): List<String>? {
        val shouldStart: Boolean
        var myGen = 0L
        synchronized(stateLock) {
            cachedCodecs?.let { return it }
            val negAt = negativeCachedAtNs
            if (negAt != null && (System.nanoTime() - negAt) < NEGATIVE_CACHE_TTL_NS) return null
            if (onReady != null) pendingCallbacks.add(onReady)
            if (probeInFlight) {
                shouldStart = false
            } else {
                probeInFlight = true
                myGen = ++probeGeneration
                shouldStart = true
            }
        }
        if (shouldStart) {
            try {
                Thread({
                    var result: List<String>? = null
                    try {
                        result = probeSystemCodecs()
                    } finally {
                        val callbacks: List<(List<String>) -> Unit>
                        synchronized(stateLock) {
                            if (myGen == probeGeneration) {
                                if (result != null) {
                                    cachedCodecs = result
                                    negativeCachedAtNs = null
                                } else {
                                    negativeCachedAtNs = System.nanoTime()
                                }
                                callbacks = pendingCallbacks.toList()
                                pendingCallbacks.clear()
                                probeInFlight = false
                            } else {
                                callbacks = emptyList()
                            }
                        }
                        if (result != null) {
                            callbacks.forEach { cb ->
                                try {
                                    cb(result)
                                } catch (t: Throwable) {
                                    if (t is VirtualMachineError) throw t
                                    System.err.println("PipeWirePassthrough callback error: ${t.message}")
                                }
                            }
                        }
                    }
                }, "pw-dump-probe").apply { isDaemon = true; start() }
            } catch (t: Throwable) {
                synchronized(stateLock) {
                    if (myGen == probeGeneration) {
                        probeInFlight = false
                        negativeCachedAtNs = System.nanoTime()
                        pendingCallbacks.clear()
                    }
                }
                throw t
            }
        }
        return null
    }

    /** Executes `pw-dump` with a drained stdout reader thread before `waitFor` to prevent 64 KB pipe deadlocks and SIGPIPE. */
    fun probeSystemCodecs(): List<String>? {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        if (!os.contains("linux")) return null
        return runCatching {
            val proc = ProcessBuilder("pw-dump")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val baos = ByteArrayOutputStream()
            val reader = Thread({
                runCatching {
                    val buf = ByteArray(8192)
                    proc.inputStream.use { stream ->
                        while (true) {
                            val n = stream.read(buf)
                            if (n <= 0) break
                            val remaining = MAX_OUTPUT_BYTES - baos.size()
                            if (remaining > 0) baos.write(buf, 0, minOf(n, remaining))
                        }
                    }
                }
            }, "pw-dump-reader").apply { isDaemon = true; start() }
            val finished = proc.waitFor(2, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                reader.join(200L)
                return@runCatching null
            }
            reader.join(500L)
            val text = baos.toString(Charsets.UTF_8.name())
            if (proc.exitValue() == 0) parseCodecsFromPwDump(text) else null
        }.onFailure { err -> System.err.println("PipeWirePassthrough probe failed: ${err.message}") }.getOrNull()
    }
}

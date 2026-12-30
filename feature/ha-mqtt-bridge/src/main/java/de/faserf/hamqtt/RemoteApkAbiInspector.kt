// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import de.faserf.updater.ReleaseTarget
import de.faserf.updater.SelectedAssetResult
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

internal data class RemoteApkAbiInfo(
    val abis: List<String>,
    val isUniversal: Boolean,
)

/**
 * Lazily inspects an APK's ZIP Central Directory over HTTP `Range` requests to detect bundled
 * `lib/<abi>/` native library architectures without downloading the full package.
 */
internal object RemoteApkAbiInspector {
    private val ABI_FILENAME_MARKER = Regex(
        "(arm64[-_]?v8a|armeabi[-_]?v7a|x86[-_]?64|\\bx86\\b|universal|noarch|arm64|armv7)",
        RegexOption.IGNORE_CASE,
    )
    private const val TAIL_BYTES = 65_557L
    private const val MAX_DIRECTORY_BYTES = 8L * 1024L * 1024L
    private const val EOCD_SIGNATURE = 0x06054B50
    private const val ZIP64_LOCATOR_SIGNATURE = 0x07064B50
    private const val ZIP64_EOCD_SIGNATURE = 0x06064B50
    private const val CENTRAL_DIRECTORY_SIGNATURE = 0x02014B50
    private val KNOWN_ABI_ORDER = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

    fun refineUntaggedAsset(
        baseClient: OkHttpClient?,
        target: ReleaseTarget,
        selected: SelectedAssetResult,
        supportedAbis: List<String>,
    ): SelectedAssetResult {
        val client = baseClient ?: return selected
        val apkAssets = target.assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        if (apkAssets.isEmpty()) return selected
        val untagged = apkAssets.filterNot { ABI_FILENAME_MARKER.containsMatchIn(it.name) }
        if (untagged.isEmpty() || (apkAssets.size == 1 && selected.asset != null)) return selected
        val supported = supportedAbis.map { it.lowercase() }
        if (supported.isEmpty()) return selected
        var bestAsset = selected.asset
        var bestScore = -1
        for (asset in untagged.take(4)) {
            val info = inspect(client, asset.browserDownloadUrl, asset.size) ?: continue
            val score = when {
                info.abis.isEmpty() -> 50
                else -> info.abis.mapNotNull { abi ->
                    val idx = supported.indexOf(abi.lowercase())
                    if (idx >= 0) 100 - idx else null
                }.maxOrNull() ?: if (info.isUniversal) 40 else -1
            }
            if (score > bestScore) {
                bestScore = score
                bestAsset = asset
            }
        }
        return if (bestAsset != null && bestAsset != selected.asset) selected.copy(asset = bestAsset) else selected
    }

    fun inspect(
        baseClient: OkHttpClient,
        url: String,
        knownSizeBytes: Long = 0L,
    ): RemoteApkAbiInfo? {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return null
        val client = baseClient.newBuilder()
            .callTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .build()
        val size = knownSizeBytes.takeIf { it > 0L } ?: fetchContentLength(client, url) ?: return null
        if (size <= 22L) return null
        val tailLen = minOf(size, TAIL_BYTES)
        val tail = fetchRange(client, url, size - tailLen, size - 1L) ?: return null
        val cdLocation = locateCentralDirectory(tail, size) { start, end ->
            fetchRange(client, url, start, end)
        } ?: return null
        val (cdOffset, cdSize) = cdLocation
        if (cdOffset < 0L || cdSize <= 0L || cdSize > MAX_DIRECTORY_BYTES || cdOffset + cdSize > size) {
            return null
        }
        val directory = fetchRange(client, url, cdOffset, cdOffset + cdSize - 1L) ?: return null
        return parseAbisFromCentralDirectory(directory)
    }

    internal fun parseAbisFromCentralDirectory(directory: ByteArray): RemoteApkAbiInfo {
        val abis = LinkedHashSet<String>()
        var i = 0
        while (i + 46 <= directory.size) {
            if (readIntLe(directory, i) != CENTRAL_DIRECTORY_SIGNATURE) break
            val nameLen = readUShortLe(directory, i + 28)
            val extraLen = readUShortLe(directory, i + 30)
            val commentLen = readUShortLe(directory, i + 32)
            val nameStart = i + 46
            if (nameLen < 0 || nameStart + nameLen > directory.size) break
            val name = String(directory, nameStart, nameLen, Charsets.UTF_8)
            if (name.startsWith("lib/") && name.endsWith(".so")) {
                val abi = name.removePrefix("lib/").substringBefore('/')
                if (abi.isNotBlank()) abis.add(abi)
            }
            val next = nameStart + nameLen + extraLen + commentLen
            if (next <= i) break
            i = next
        }
        val ordered = abis.sortedWith(
            compareBy<String> { KNOWN_ABI_ORDER.indexOf(it).let { idx -> if (idx >= 0) idx else Int.MAX_VALUE } }
                .thenBy { it },
        )
        return RemoteApkAbiInfo(
            abis = ordered,
            isUniversal = ordered.isEmpty() || (ordered.contains("arm64-v8a") && ordered.contains("armeabi-v7a")),
        )
    }

    internal fun locateCentralDirectory(
        tail: ByteArray,
        totalSize: Long,
        rangeReader: (start: Long, end: Long) -> ByteArray?,
    ): Pair<Long, Long>? {
        val eocd = findEocd(tail)
        if (eocd < 0 || eocd + 22 > tail.size) return null
        var cdSize = readIntLe(tail, eocd + 12).toLong() and 0xFFFFFFFFL
        var cdOffset = readIntLe(tail, eocd + 16).toLong() and 0xFFFFFFFFL
        if (cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) {
            val loc = eocd - 20
            if (loc < 0 || readIntLe(tail, loc) != ZIP64_LOCATOR_SIGNATURE) return null
            val z64Offset = readLongLe(tail, loc + 8)
            if (z64Offset < 0L || z64Offset + 56L > totalSize) return null
            val z64 = rangeReader(z64Offset, z64Offset + 55L) ?: return null
            if (z64.size < 56 || readIntLe(z64, 0) != ZIP64_EOCD_SIGNATURE) return null
            cdSize = readLongLe(z64, 40)
            cdOffset = readLongLe(z64, 48)
        }
        return cdOffset to cdSize
    }

    internal fun findEocd(tail: ByteArray): Int {
        for (i in tail.size - 22 downTo 0) {
            if (readIntLe(tail, i) == EOCD_SIGNATURE) {
                val commentLen = readUShortLe(tail, i + 20)
                if (i + 22 + commentLen == tail.size) return i
            }
        }
        return -1
    }

    private fun fetchContentLength(client: OkHttpClient, url: String): Long? = runCatching {
        val req = Request.Builder().url(url).head().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
        }
    }.getOrNull()

    private fun fetchRange(client: OkHttpClient, url: String, start: Long, end: Long): ByteArray? = runCatching {
        val req = Request.Builder().url(url).header("Range", "bytes=$start-$end").build()
        client.newCall(req).execute().use { resp ->
            if (resp.code != 206) return null
            resp.body?.bytes()
        }
    }.getOrNull()

    private fun readUShortLe(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun readIntLe(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or
            ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or
            ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun readLongLe(b: ByteArray, o: Int): Long {
        var out = 0L
        for (i in 0 until 8) {
            out = out or ((b[o + i].toLong() and 0xFFL) shl (8 * i))
        }
        return out
    }
}

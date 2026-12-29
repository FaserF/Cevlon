// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.apps

import android.content.Context
import de.faserf.common.startup.ColdStartSnapshotStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Cold-start disk snapshot stores for Android TV Continue Watching and Preview Channels
 * so Frame 1 after TV boot or RAM-kill (LMK) renders cached media rows immediately.
 */
internal object ContinueSnapshots {
    private const val CONTINUE_KEY = "continue_watching_v1"
    private const val CHANNELS_KEY = "preview_channels_v1"
    private const val SCHEMA_VERSION = 1
    private const val MAX_AGE_MS = 24L * 60L * 60L * 1000L

    fun continueStore(context: Context): ColdStartSnapshotStore<List<ContinueItem>> =
        ColdStartSnapshotStore(
            context = context.applicationContext,
            key = CONTINUE_KEY,
            schemaVersion = SCHEMA_VERSION,
            maxAgeMs = MAX_AGE_MS,
            encode = ::encodeContinueList,
            decode = ::decodeContinueList,
        )

    fun continueStore(dir: File): ColdStartSnapshotStore<List<ContinueItem>> =
        ColdStartSnapshotStore(
            dir = dir,
            key = CONTINUE_KEY,
            schemaVersion = SCHEMA_VERSION,
            maxAgeMs = MAX_AGE_MS,
            encode = ::encodeContinueList,
            decode = ::decodeContinueList,
        )

    fun channelsStore(context: Context): ColdStartSnapshotStore<List<PreviewChannel>> =
        ColdStartSnapshotStore(
            context = context.applicationContext,
            key = CHANNELS_KEY,
            schemaVersion = SCHEMA_VERSION,
            maxAgeMs = MAX_AGE_MS,
            encode = ::encodeChannelsList,
            decode = ::decodeChannelsList,
        )

    fun channelsStore(dir: File): ColdStartSnapshotStore<List<PreviewChannel>> =
        ColdStartSnapshotStore(
            dir = dir,
            key = CHANNELS_KEY,
            schemaVersion = SCHEMA_VERSION,
            maxAgeMs = MAX_AGE_MS,
            encode = ::encodeChannelsList,
            decode = ::decodeChannelsList,
        )

    private fun encodeContinueItem(item: ContinueItem): JSONObject = JSONObject()
        .put("id", item.id)
        .put("pkg", item.packageName)
        .put("t", item.title)
        .put("art", item.artwork ?: JSONObject.NULL)
        .put("uri", item.intentUri)
        .put("p", item.progress.toDouble())
        .put("sub", item.subtitle)
        .put("rem", item.remainingMinutes)
        .put("fb", item.fallbackArtwork ?: JSONObject.NULL)
        .put("po", item.posterArtwork ?: JSONObject.NULL)
        .put("lib", item.libraryName)
        .put("sk", item.sourceKind)
        .put("cm", item.continuityMilestone)
        .put("cb", item.continuityBadge)
        .put("ch", item.continuityHint)

    private fun decodeContinueItem(o: JSONObject): ContinueItem? {
        val pkg = o.optString("pkg")
        val title = o.optString("t")
        if (pkg.isBlank() || title.isBlank()) return null
        fun nullableStr(key: String): String? =
            if (!o.has(key) || o.isNull(key)) null else o.optString(key).takeIf { it.isNotBlank() }
        return ContinueItem(
            id = o.optLong("id", 0L),
            packageName = pkg,
            title = title,
            artwork = nullableStr("art"),
            intentUri = o.optString("uri"),
            progress = o.optDouble("p", 0.0).toFloat(),
            subtitle = o.optString("sub"),
            remainingMinutes = o.optInt("rem", 0),
            fallbackArtwork = nullableStr("fb"),
            posterArtwork = nullableStr("po"),
            libraryName = o.optString("lib"),
            sourceKind = o.optString("sk"),
            continuityMilestone = o.optString("cm"),
            continuityBadge = o.optString("cb"),
            continuityHint = o.optString("ch"),
        )
    }

    internal fun encodeContinueList(items: List<ContinueItem>): String =
        JSONArray().apply { items.take(40).forEach { put(encodeContinueItem(it)) } }.toString()

    internal fun decodeContinueList(raw: String): List<ContinueItem>? = runCatching {
        if (raw.isBlank()) return@runCatching emptyList()
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                decodeContinueItem(o)?.let(::add)
            }
        }
    }.getOrNull()

    internal fun encodeChannelsList(channels: List<PreviewChannel>): String =
        JSONArray().apply {
            channels.take(24).forEach { ch ->
                val items = JSONArray().apply { ch.items.take(20).forEach { put(encodeContinueItem(it)) } }
                put(
                    JSONObject()
                        .put("id", ch.id)
                        .put("pkg", ch.packageName)
                        .put("name", ch.displayName)
                        .put("ip", ch.internalProviderId)
                        .put("items", items),
                )
            }
        }.toString()

    internal fun decodeChannelsList(raw: String): List<PreviewChannel>? = runCatching {
        if (raw.isBlank()) return@runCatching emptyList()
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val pkg = o.optString("pkg")
                val name = o.optString("name")
                if (pkg.isBlank() || name.isBlank()) continue
                val itemsArr = o.optJSONArray("items") ?: JSONArray()
                val items = buildList {
                    for (j in 0 until itemsArr.length()) {
                        val io = itemsArr.optJSONObject(j) ?: continue
                        decodeContinueItem(io)?.let(::add)
                    }
                }
                add(
                    PreviewChannel(
                        id = o.optLong("id", 0L),
                        packageName = pkg,
                        displayName = name,
                        items = items,
                        internalProviderId = o.optString("ip"),
                    ),
                )
            }
        }
    }.getOrNull()
}

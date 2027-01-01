// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.phone

import android.content.Context
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.VirtualAppCatalogueBuilder
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class StoredAppCategoryEntry(
    val categories: List<PhoneAppCategory>,
    val playGenre: String = "",
    val source: String = "play_store",
)

/**
 * Cached-once metadata waterfall for App Drawer categories:
 * 1. Local disk cache (`app_categories_store_v1.json`)
 * 2. Shared Hub cache (`GET /api/v1/launcher/app-categories`)
 * 3. Google Play public HTML JSON-LD `applicationCategory` parser (zero auth)
 * 4. F-Droid package API (`f-droid.org/api/v1/packages/<pkg>`)
 * Newly resolved packages are persisted once locally and merged back to the Hub.
 */
object PhoneAppStoreCategoryCache {
    private const val CACHE_FILE = "app_categories_store_v1.json"
    private const val MAX_FETCH_PER_PASS = 16
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val http by lazy {
        FaserfHttpPool.client(connectTimeoutMs = 4_000, readTimeoutMs = 6_000, callTimeoutMs = 7_000)
    }
    private val refreshMutex = Mutex()
    private val _categories = MutableStateFlow<Map<String, List<PhoneAppCategory>>>(emptyMap())
    val categories: StateFlow<Map<String, List<PhoneAppCategory>>> = _categories.asStateFlow()

    @Volatile private var loaded = false
    @Volatile private var entries: Map<String, StoredAppCategoryEntry> = emptyMap()

    private val JSON_LD_CATEGORY_REGEX = Regex("\"applicationCategory\"\\s*:\\s*\"([^\"]+)\"")
    private val ITEMPROP_GENRE_REGEX = Regex("itemprop=\"genre\"[^>]*>([^<]+)<")

    suspend fun loadCache(context: Context): Map<String, List<PhoneAppCategory>> = withContext(Dispatchers.IO) {
        if (!loaded) {
            val file = File(context.filesDir, CACHE_FILE)
            entries = if (file.exists()) runCatching { decodeCacheJson(file.readText(Charsets.UTF_8)) }.getOrDefault(emptyMap()) else emptyMap()
            loaded = true
            _categories.value = entries.mapValues { it.value.categories }
        }
        _categories.value
    }

    suspend fun syncAndResolveMissing(context: Context, apps: List<AppEntry>) = withContext(Dispatchers.IO) {
        loadCache(context)
        if (!refreshMutex.tryLock()) return@withContext
        try {
            val cfg = runCatching { EcosystemConfigStore.get(context).current }.getOrNull()
            val merged = LinkedHashMap(entries)
            var changed = false

            // Step 1: pull shared Hub cache
            if (cfg != null && cfg.hermesUrl.isNotBlank()) {
                pullHubCache(cfg.hermesUrl, cfg.hermesToken).forEach { (pkg, entry) ->
                    if (!merged.containsKey(pkg)) {
                        merged[pkg] = entry
                        changed = true
                    }
                }
            }

            // Step 2: resolve uncached third-party apps (bounded batch)
            val missing = apps
                .map { it.packageName }
                .distinct()
                .filter { pkg ->
                    !VirtualAppCatalogueBuilder.isVirtualPackage(pkg) &&
                        !merged.containsKey(pkg) &&
                        !pkg.startsWith("com.android.") &&
                        pkg != "android"
                }
                .take(MAX_FETCH_PER_PASS)

            val newlyDiscovered = LinkedHashMap<String, StoredAppCategoryEntry>()
            for (pkg in missing) {
                val resolved = fetchPlayStoreEntry(pkg) ?: fetchFdroidEntry(pkg) ?: continue
                merged[pkg] = resolved
                newlyDiscovered[pkg] = resolved
                changed = true
            }

            if (changed) {
                entries = merged
                _categories.value = merged.mapValues { it.value.categories }
                writeCacheFile(File(context.filesDir, CACHE_FILE), merged)
            }
            if (newlyDiscovered.isNotEmpty() && cfg != null && cfg.hermesUrl.isNotBlank()) {
                pushHubCache(cfg.hermesUrl, cfg.hermesToken, newlyDiscovered)
            }
        } catch (err: kotlinx.coroutines.CancellationException) {
            throw err
        } catch (err: Exception) {
            FaserfLogger.d("StoreCatCache", "Background category fetch skipped: ${err.message}")
        } finally {
            refreshMutex.unlock()
        }
    }

    /** Pure JVM-testable parser extracting Play Store `applicationCategory` / genre from HTML. */
    internal fun parsePlayStoreGenre(html: String): String? {
        if (html.isBlank()) return null
        JSON_LD_CATEGORY_REGEX.find(html)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
        return ITEMPROP_GENRE_REGEX.find(html)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
    }

    internal fun decodeCacheJson(raw: String): Map<String, StoredAppCategoryEntry> = runCatching {
        val root = JSONObject(raw)
        val out = LinkedHashMap<String, StoredAppCategoryEntry>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val pkg = keys.next()
            val obj = root.optJSONObject(pkg) ?: continue
            val arr = obj.optJSONArray("categories") ?: continue
            val cats = (0 until arr.length()).mapNotNull { PhoneAppCategory.fromWireOrLegacy(arr.optString(it)) }
                .filter { it != PhoneAppCategory.ALL && it != PhoneAppCategory.OTHER }
                .distinct()
                .take(PhoneAppCategory.MAX_GROUPS_PER_APP)
            if (cats.isNotEmpty()) {
                out[pkg] = StoredAppCategoryEntry(
                    categories = cats,
                    playGenre = obj.optString("play_genre", ""),
                    source = obj.optString("source", "play_store"),
                )
            }
        }
        out
    }.getOrDefault(emptyMap())

    internal fun encodeCacheJson(data: Map<String, StoredAppCategoryEntry>): String {
        val root = JSONObject()
        for ((pkg, entry) in data) {
            val arr = JSONArray()
            entry.categories.take(PhoneAppCategory.MAX_GROUPS_PER_APP).forEach { arr.put(it.name) }
            root.put(
                pkg,
                JSONObject()
                    .put("categories", arr)
                    .put("play_genre", entry.playGenre)
                    .put("source", entry.source),
            )
        }
        return root.toString()
    }

    private fun fetchPlayStoreEntry(pkg: String): StoredAppCategoryEntry? {
        val url = "https://play.google.com/store/apps/details?id=${java.net.URLEncoder.encode(pkg, "UTF-8")}&hl=en"
        val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()
        val html = runCatching {
            http.newCall(req).execute().use { resp -> if (resp.isSuccessful) resp.body?.string() else null }
        }.getOrNull() ?: return null
        val genre = parsePlayStoreGenre(html) ?: return null
        val cats = PhoneAppCategorizer.mapPlayGenreToCategories(genre)
        return if (cats.isEmpty()) null else StoredAppCategoryEntry(cats, genre, "play_store")
    }

    private fun fetchFdroidEntry(pkg: String): StoredAppCategoryEntry? {
        val url = "https://f-droid.org/api/v1/packages/${java.net.URLEncoder.encode(pkg, "UTF-8")}"
        val req = Request.Builder().url(url).build()
        val body = runCatching {
            http.newCall(req).execute().use { resp -> if (resp.isSuccessful) resp.body?.string() else null }
        }.getOrNull() ?: return null
        val catsArr = runCatching { JSONObject(body).optJSONArray("categories") }.getOrNull() ?: return null
        val mapped = LinkedHashSet<PhoneAppCategory>()
        var firstGenre = ""
        for (i in 0 until catsArr.length()) {
            val g = catsArr.optString(i)
            if (firstGenre.isBlank()) firstGenre = g
            PhoneAppCategorizer.mapPlayGenreToCategories(g).forEach { if (mapped.size < PhoneAppCategory.MAX_GROUPS_PER_APP) mapped.add(it) }
        }
        return if (mapped.isEmpty()) null else StoredAppCategoryEntry(mapped.toList(), firstGenre, "fdroid")
    }

    private fun pullHubCache(baseUrl: String, token: String): Map<String, StoredAppCategoryEntry> {
        val url = "${baseUrl.trimEnd('/')}/api/v1/launcher/app-categories"
        val req = Request.Builder().url(url).apply { if (token.isNotBlank()) header("Authorization", "Bearer $token") }.build()
        val body = runCatching {
            http.newCall(req).execute().use { resp -> if (resp.isSuccessful) resp.body?.string() else null }
        }.getOrNull() ?: return emptyMap()
        return runCatching {
            JSONObject(body).optJSONObject("entries")?.toString()?.let(::decodeCacheJson).orEmpty()
        }.getOrDefault(emptyMap())
    }

    private fun pushHubCache(baseUrl: String, token: String, data: Map<String, StoredAppCategoryEntry>) {
        val url = "${baseUrl.trimEnd('/')}/api/v1/launcher/app-categories/merge"
        val payload = JSONObject().put("entries", JSONObject(encodeCacheJson(data))).toString()
        val req = Request.Builder().url(url)
            .apply { if (token.isNotBlank()) header("Authorization", "Bearer $token") }
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        runCatching { http.newCall(req).execute().close() }
    }

    private fun writeCacheFile(file: File, data: Map<String, StoredAppCategoryEntry>) {
        runCatching {
            val encoded = encodeCacheJson(data)
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(encoded, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(encoded, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}

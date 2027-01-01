// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.digest

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * On-device AES-256-GCM encrypted ring buffer retaining notification items for summarization
 * with automatic 24h TTL pruning, deduplication, and persisted per-app shade configuration.
 */
class EncryptedNotificationDigestStore internal constructor(
    private val storage: StorageBackend,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    constructor(context: Context, prefsName: String = DEFAULT_PREFS_NAME) : this(
        createAndroidStorage(context.applicationContext, prefsName),
    )

    internal interface StorageBackend {
        fun read(key: String): String?
        fun write(key: String, payload: String)
        fun remove(key: String)
    }

    private val lock = Any()
    private val _config = MutableStateFlow(loadConfigInternal())
    val config: StateFlow<NotificationDigestConfig> = _config.asStateFlow()

    private val _items = MutableStateFlow(loadAndPruneItemsInternal(_config.value.retentionHours))
    val items: StateFlow<List<CapturedNotificationItem>> = _items.asStateFlow()

    private val _clusters = MutableStateFlow<List<DigestClusterSummary>>(emptyList())
    val clusters: StateFlow<List<DigestClusterSummary>> = _clusters.asStateFlow()

    fun record(item: CapturedNotificationItem): List<CapturedNotificationItem> = synchronized(lock) {
        val now = clockMs()
        val cfg = _config.value
        val pruned = pruneExpired(_items.value, now, cfg.retentionHours).toMutableList()

        // 1. Collapse live-updating notifications sharing the same OS key (e.g. ticking Clock
        //    alarms, Calendar reminders, updated Telegram chat summaries) in-place as count 1.
        val keyIdx = if (item.key.isNotBlank()) {
            pruned.indexOfFirst { existing ->
                existing.packageName == item.packageName && existing.key == item.key
            }
        } else {
            -1
        }
        if (keyIdx >= 0) {
            val prev = pruned[keyIdx]
            val mergedDetails = mergeDetailLines(prev.detailLines, item.detailLines)
            val contentChanged = prev.title != item.title || prev.text != item.text || mergedDetails != prev.detailLines
            pruned[keyIdx] = item.copy(
                id = prev.id,
                timestampMs = maxOf(prev.timestampMs, item.timestampMs),
                count = prev.count.coerceAtLeast(1),
                isSilenced = item.isSilenced || prev.isSilenced,
                heldByFocus = item.heldByFocus || prev.heldByFocus,
                subText = item.subText.ifBlank { prev.subText },
                conversationTitle = item.conversationTitle.ifBlank { prev.conversationTitle },
                detailLines = mergedDetails,
                activeInShade = item.activeInShade,
                summarizedAtMs = if (contentChanged) 0L else prev.summarizedAtMs,
            )
        } else {
            // 2. Deduplicate rapid identical updates with distinct keys (e.g. Snapchat re-posts).
            val dupIdx = pruned.indexOfFirst { existing ->
                existing.packageName == item.packageName &&
                    existing.sender.equals(item.sender, ignoreCase = true) &&
                    existing.title == item.title &&
                    existing.text == item.text &&
                    (item.timestampMs - existing.timestampMs) in 0L..DEDUP_WINDOW_MS
            }
            if (dupIdx >= 0) {
                val prev = pruned[dupIdx]
                pruned[dupIdx] = prev.copy(
                    timestampMs = maxOf(prev.timestampMs, item.timestampMs),
                    count = prev.count + item.count.coerceAtLeast(1),
                    key = item.key.ifBlank { prev.key },
                    isSilenced = item.isSilenced || prev.isSilenced,
                    heldByFocus = item.heldByFocus || prev.heldByFocus,
                    subText = item.subText.ifBlank { prev.subText },
                    conversationTitle = item.conversationTitle.ifBlank { prev.conversationTitle },
                    detailLines = mergeDetailLines(prev.detailLines, item.detailLines),
                    activeInShade = item.activeInShade || prev.activeInShade,
                    summarizedAtMs = 0L,
                )
            } else {
                pruned.add(item)
            }
        }

        val capped = pruned
            .sortedByDescending { it.timestampMs }
            .take(MAX_ITEMS)
        persistItems(capped)
        _items.value = capped
        capped
    }

    fun publishClusters(nextClusters: List<DigestClusterSummary>) {
        val sorted = nextClusters.sortedWith(
            compareBy<DigestClusterSummary> { it.category.sortOrder }
                .thenByDescending { it.latestTimestampMs },
        )
        _clusters.value = sorted
    }

    fun updateConfig(transform: (NotificationDigestConfig) -> NotificationDigestConfig): NotificationDigestConfig =
        synchronized(lock) {
            val next = transform(_config.value)
            storage.write(KEY_CONFIG, next.toJson().toString())
            _config.value = next
            val pruned = pruneExpired(_items.value, clockMs(), next.retentionHours)
            if (pruned.size != _items.value.size) {
                persistItems(pruned)
                _items.value = pruned
            }
            next
        }

    fun setAppShadeMode(packageName: String, mode: AppShadeMode) {
        val pkg = packageName.trim().lowercase()
        if (pkg.isEmpty()) return
        updateConfig { cfg ->
            val updated = LinkedHashMap(cfg.perAppModes)
            updated[pkg] = mode
            cfg.copy(perAppModes = updated)
        }
    }

    fun pruneExpiredNow(): List<CapturedNotificationItem> = synchronized(lock) {
        val pruned = pruneExpired(_items.value, clockMs(), _config.value.retentionHours)
        if (pruned.size != _items.value.size) {
            persistItems(pruned)
            _items.value = pruned
        }
        pruned
    }

    fun pendingForSummary(nowMs: Long = clockMs()): List<CapturedNotificationItem> = synchronized(lock) {
        val pruned = pruneExpired(_items.value, nowMs, _config.value.retentionHours)
        pruned.filter { item ->
            (item.isSilenced || item.heldByFocus) &&
                item.category != NotificationDigestCategory.PRIORITY_VIP &&
                item.summarizedAtMs == 0L
        }
    }

    fun markRemovedByKey(key: String) = synchronized(lock) {
        if (key.isBlank()) return@synchronized
        var changed = false
        val updated = _items.value.map { item ->
            if (item.key == key && item.activeInShade) {
                changed = true
                item.copy(activeInShade = false)
            } else {
                item
            }
        }
        if (changed) {
            persistItems(updated)
            _items.value = updated
        }
    }

    fun removeItemById(itemId: String): CapturedNotificationItem? = synchronized(lock) {
        if (itemId.isBlank()) return@synchronized null
        val target = _items.value.firstOrNull { it.id == itemId } ?: return@synchronized null
        val remaining = _items.value.filterNot { it.id == itemId }
        persistItems(remaining)
        _items.value = remaining
        target
    }

    fun lastSummaryFlushedMs(): Long = synchronized(lock) {
        storage.read(KEY_LAST_FLUSHED_MS)?.toLongOrNull() ?: 0L
    }

    fun markSummaryFlushed(itemIds: Set<String>, flushedAtMs: Long = clockMs()) = synchronized(lock) {
        if (itemIds.isEmpty()) return@synchronized
        val updated = _items.value.map { item ->
            if (item.id in itemIds && item.summarizedAtMs == 0L) {
                item.copy(summarizedAtMs = flushedAtMs)
            } else {
                item
            }
        }
        persistItems(updated)
        storage.write(KEY_LAST_FLUSHED_MS, flushedAtMs.toString())
        _items.value = updated
    }

    fun clearCluster(clusterKey: String) = synchronized(lock) {
        val remaining = _items.value.filterNot { NotificationCategoryClassifier.clusterKeyFor(it) == clusterKey }
        persistItems(remaining)
        _items.value = remaining
        _clusters.value = _clusters.value.filterNot { it.clusterKey == clusterKey }
    }

    fun clearCategory(category: NotificationDigestCategory) = synchronized(lock) {
        val remaining = _items.value.filterNot { it.category == category }
        persistItems(remaining)
        _items.value = remaining
        _clusters.value = _clusters.value.filterNot { it.category == category }
    }

    fun clearAll() = synchronized(lock) {
        storage.remove(KEY_ITEMS)
        _items.value = emptyList()
        _clusters.value = emptyList()
    }

    private fun loadAndPruneItemsInternal(retentionHours: Int): List<CapturedNotificationItem> {
        val raw = storage.read(KEY_ITEMS)?.takeIf { it.isNotBlank() } ?: return emptyList()
        val parsed = runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let(CapturedNotificationItem::fromJson)?.let(::add)
                }
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed to decode digest buffer: ${err.message}", err)
        }.getOrDefault(emptyList())
        val pruned = pruneExpired(parsed, clockMs(), retentionHours).sortedByDescending { it.timestampMs }.take(MAX_ITEMS)
        if (pruned.size != parsed.size) {
            persistItems(pruned)
        }
        return pruned
    }

    private fun loadConfigInternal(): NotificationDigestConfig {
        val raw = storage.read(KEY_CONFIG)?.takeIf { it.isNotBlank() } ?: return NotificationDigestConfig()
        return runCatching { NotificationDigestConfig.fromJson(JSONObject(raw)) }
            .onFailure { err -> FaserfLogger.w(TAG, "Failed to decode digest config: ${err.message}", err) }
            .getOrDefault(NotificationDigestConfig())
    }

    private fun persistItems(list: List<CapturedNotificationItem>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        storage.write(KEY_ITEMS, arr.toString())
    }

    internal class AesGcmInMemoryStorage(
        private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey(),
    ) : StorageBackend {
        private val rng = SecureRandom()
        private val map = LinkedHashMap<String, String>()

        @Synchronized
        override fun read(key: String): String? {
            val raw = map[key] ?: return null
            val parts = raw.split(':', limit = 2)
            if (parts.size != 2) return null
            return runCatching {
                val iv = Base64.getDecoder().decode(parts[0])
                val ct = Base64.getDecoder().decode(parts[1])
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, this.key, GCMParameterSpec(128, iv))
                String(cipher.doFinal(ct), Charsets.UTF_8)
            }.onFailure { err ->
                FaserfLogger.w(TAG, "AES-GCM fallback decrypt failed", err)
            }.getOrNull()
        }

        @Synchronized
        override fun write(key: String, payload: String) {
            val iv = ByteArray(12).also(rng::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, this.key, GCMParameterSpec(128, iv))
            val ct = cipher.doFinal(payload.toByteArray(Charsets.UTF_8))
            map[key] = "${Base64.getEncoder().encodeToString(iv)}:${Base64.getEncoder().encodeToString(ct)}"
        }

        @Synchronized
        override fun remove(key: String) {
            map.remove(key)
        }
    }

    private class PrefsStorage(
        private val prefs: SharedPreferences,
    ) : StorageBackend {
        override fun read(key: String): String? = prefs.getString(key, null)
        override fun write(key: String, payload: String) { prefs.edit().putString(key, payload).apply() }
        override fun remove(key: String) { prefs.edit().remove(key).apply() }
    }

    companion object {
        private const val TAG = "EncNotifDigestStore"
        const val DEFAULT_PREFS_NAME = "faserf_notif_digest_secure"
        private const val KEY_ITEMS = "digest_items_v1"
        private const val KEY_CONFIG = "digest_config_v1"
        private const val KEY_LAST_FLUSHED_MS = "digest_last_flushed_ms_v1"
        const val MAX_ITEMS = 400
        const val MAX_DETAIL_LINES = 12
        const val DEDUP_WINDOW_MS = 10L * 60L * 1000L

        internal fun mergeDetailLines(existing: List<String>, incoming: List<String>): List<String> =
            (existing + incoming).asSequence()
                .map(String::trim)
                .filter(String::isNotEmpty)
                .distinct()
                .toList()
                .takeLast(MAX_DETAIL_LINES)

        @Volatile
        private var instance: EncryptedNotificationDigestStore? = null

        fun get(context: Context): EncryptedNotificationDigestStore =
            instance ?: synchronized(this) {
                instance ?: EncryptedNotificationDigestStore(context.applicationContext).also { instance = it }
            }

        internal fun pruneExpired(
            items: List<CapturedNotificationItem>,
            nowMs: Long,
            retentionHours: Int,
        ): List<CapturedNotificationItem> {
            val ttlMs = retentionHours.coerceIn(1, 168) * 60L * 60L * 1000L
            val cutoff = nowMs - ttlMs
            return items.filter { it.timestampMs >= cutoff }
        }

        private fun createAndroidStorage(context: Context, prefsName: String): StorageBackend = try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            val enc = EncryptedSharedPreferences.create(
                context,
                prefsName,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
            PrefsStorage(enc)
        } catch (err: RuntimeException) {
            FaserfLogger.w(TAG, "EncryptedSharedPreferences unavailable; using AES-256-GCM memory fallback", err)
            AesGcmInMemoryStorage()
        }
    }
}

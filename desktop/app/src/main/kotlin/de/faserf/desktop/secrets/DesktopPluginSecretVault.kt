package de.faserf.desktop.secrets

import de.faserf.desktop.DesktopCache
import de.faserf.desktop.linux.LinuxPlatform
import de.faserf.desktop.linux.LinuxSecretStore
import de.faserf.plugin.PluginSecretVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * [PluginSecretVault] backed by the desktop [SecretStore] (Windows DPAPI on Windows,
 * in-memory fallback on non-Windows dev hosts) with an in-memory cache warmed on
 * `Dispatchers.IO` so `@Composable` readers never block the UI thread.
 *
 * Persists the key-prefix index inside [SecretStore] so [listSecretKeys] survives restarts.
 */
class DesktopPluginSecretVault(
    private val secretStore: SecretStore,
    private val ioScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : PluginSecretVault {
    private val indexLock = Any()
    private val keysBySlug = ConcurrentHashMap<String, MutableSet<String>>()
    private val valueCache = ConcurrentHashMap<String, String>()
    private val _cacheVersion = MutableStateFlow(0)
    val cacheVersion: StateFlow<Int> = _cacheVersion.asStateFlow()

    init {
        ioScope.launch { warmIndexAndValues() }
    }

    /** Warms the key index and cached secret values off the UI thread. */
    suspend fun warmIndexAndValues() {
        val raw = runCatching { secretStore.get(INDEX_STORAGE_KEY)?.toString(Charsets.UTF_8) }.getOrNull().orEmpty()
        if (raw.isBlank()) return
        val entries = ArrayList<Pair<String, String>>()
        runCatching {
            val obj = JSONObject(raw)
            synchronized(indexLock) {
                obj.keys().forEach { slug ->
                    val arr = obj.optJSONArray(slug) ?: return@forEach
                    val set = keysBySlug.getOrPut(slug) { ConcurrentHashMap.newKeySet() }
                    for (i in 0 until arr.length()) {
                        val k = arr.optString(i).trim()
                        if (k.isNotEmpty()) {
                            set.add(k)
                            entries.add(slug to k)
                        }
                    }
                }
            }
        }
        var changed = false
        for ((slug, key) in entries) {
            val sk = storageKey(slug, key)
            if (valueCache.containsKey(sk)) continue
            val value = runCatching { secretStore.get(sk)?.toString(Charsets.UTF_8) }.getOrNull()
            if (value != null) {
                valueCache[sk] = value
                changed = true
            }
        }
        if (changed) _cacheVersion.value++
    }

    override fun getSecret(slug: String, key: String): String? = valueCache[storageKey(slug, key)]

    override fun putSecret(slug: String, key: String, value: String) {
        val sk = storageKey(slug, key)
        valueCache[sk] = value
        val indexSnapshot = synchronized(indexLock) {
            keysBySlug.getOrPut(slug) { ConcurrentHashMap.newKeySet() }.add(key)
            snapshotIndexLocked()
        }
        _cacheVersion.value++
        ioScope.launch {
            runCatching { secretStore.put(sk, value.toByteArray(Charsets.UTF_8)) }
            runCatching { secretStore.put(INDEX_STORAGE_KEY, indexSnapshot.toByteArray(Charsets.UTF_8)) }
        }
    }

    override fun removeSecret(slug: String, key: String) {
        val sk = storageKey(slug, key)
        valueCache.remove(sk)
        val indexSnapshot = synchronized(indexLock) {
            keysBySlug[slug]?.let { set ->
                set.remove(key)
                if (set.isEmpty()) keysBySlug.remove(slug)
            }
            snapshotIndexLocked()
        }
        _cacheVersion.value++
        ioScope.launch {
            runCatching { secretStore.delete(sk) }
            runCatching { secretStore.put(INDEX_STORAGE_KEY, indexSnapshot.toByteArray(Charsets.UTF_8)) }
        }
    }

    override fun listSecretKeys(slug: String): Set<String> = keysBySlug[slug]?.toSet().orEmpty()

    private fun snapshotIndexLocked(): String {
        val obj = JSONObject()
        keysBySlug.forEach { (slug, keys) ->
            if (keys.isNotEmpty()) obj.put(slug, JSONArray(keys.sorted()))
        }
        return obj.toString()
    }

    private fun storageKey(slug: String, key: String): String = "plugin:$slug:$key"

    companion object {
        private const val INDEX_STORAGE_KEY = "plugin:__index__"

        fun createDefault(dataDir: Path): DesktopPluginSecretVault =
            DesktopPluginSecretVault(launcherSecretStore(dataDir))
    }
}

/** True when [directory] lives under Windows `ProgramData`, requiring a machine-shared vault. */
internal fun isSharedProgramDataDir(
    directory: Path,
    osName: String = System.getProperty("os.name").orEmpty(),
): Boolean {
    if (!osName.startsWith("Windows", ignoreCase = true)) return false
    val normalized = directory.toString().replace('\\', '/').lowercase()
    return normalized.contains("/programdata/") || normalized.endsWith("/programdata")
}

fun launcherSecretStore(directory: Path = DesktopCache.dataDirectory()): SecretStore =
    if (LinuxPlatform.isLinux() || isSharedProgramDataDir(directory)) {
        LinuxSecretStoreAdapter(directory)
    } else {
        desktopSecretStore(directory)
    }

/** Adapts [LinuxSecretStore] (AES-256-GCM keyfile vault in `desktop-linux-core`) to [SecretStore]. */
private class LinuxSecretStoreAdapter(directory: Path) : SecretStore {
    private val delegate = LinuxSecretStore(directory.resolve("linux-secrets"))
    override suspend fun get(key: String): ByteArray? = withContext(Dispatchers.IO) { delegate.get(key) }
    override suspend fun put(key: String, value: ByteArray) = withContext(Dispatchers.IO) { delegate.put(key, value) }
    override suspend fun delete(key: String) = withContext(Dispatchers.IO) { delegate.delete(key) }
    override suspend fun deleteAll(prefix: String) = Unit
}

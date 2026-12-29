// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import de.faserf.common.FaserfLogger
import de.faserf.plugin.PluginUpdateActionResult
import de.faserf.updater.InstalledPluginSnapshot
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.PluginCatalogUpdateProvider
import de.faserf.updater.UpdateCheckContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Bridges [de.faserf.hamqtt.FleetUpdateOrchestrator] plugin update hooks to the host's
 * [de.faserf.pluginstore.PluginStoreController] and Media Hub `/api/v1/plugins/catalog`.
 */
internal object PluginUpdateBridge {
    private const val TAG = "PluginUpdateBridge"
    private const val CACHE_TTL_MS = 30_000L
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val cacheMutex = Mutex()

    @Volatile
    private var cachedCatalogUrl: String = ""

    @Volatile
    private var cachedCatalogAtMs: Long = 0L

    @Volatile
    private var cachedCatalog: Map<String, InstalledPluginSnapshot> = emptyMap()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    suspend fun lookupLatest(
        ecosystem: FaserfEcosystemHost,
        slug: String,
        context: UpdateCheckContext,
    ): InstalledPluginSnapshot? {
        val cleanSlug = slug.trim().lowercase()
        if (cleanSlug.isEmpty()) return null
        val controller = ecosystem.pluginStoreController
        controller.uiState.value.availableRemotePackages
            .firstOrNull { it.manifest.slug.equals(cleanSlug, ignoreCase = true) }
            ?.let { pkg ->
                val m = pkg.manifest
                return InstalledPluginSnapshot(
                    slug = m.slug,
                    name = m.name,
                    installedVersion = controller.registry.get(m.slug)?.manifest?.version ?: m.version,
                    latestVersion = m.version,
                    subtitle = m.description,
                    releaseUrl = pkg.repo.htmlUrl.ifBlank { m.url },
                    isBuiltin = m.builtin,
                    metadata = buildMap {
                        if (pkg.repo.htmlUrl.isNotBlank()) put("source_url", pkg.repo.htmlUrl)
                        if (pkg.repo.repositoryJsonUrl.isNotBlank()) put("repository_url", pkg.repo.repositoryJsonUrl)
                    },
                )
            }
        val cfg = ecosystem.configStore.current
        if (cfg.mediaHubUrl.isBlank() || cfg.mediaHubToken.isBlank()) return null
        val catalog = fetchMediaHubCatalog(cfg.mediaHubUrl, cfg.mediaHubToken, context.devicePlatform)
        return catalog[cleanSlug]
    }

    suspend fun installUpdate(
        ecosystem: FaserfEcosystemHost,
        item: ManagedUpdateItem,
        backup: Boolean?,
        version: String?,
    ): PluginUpdateActionResult {
        val controller = ecosystem.pluginStoreController
        val slug = item.metadata[PluginCatalogUpdateProvider.METADATA_PLUGIN_SLUG]
            ?.takeIf { it.isNotBlank() }
            ?: item.packageName.ifBlank { item.sourceRef }
        if (slug.isBlank()) {
            return PluginUpdateActionResult(ok = false, error = "Missing plugin slug for ${item.id}")
        }

        val cachedPkg = controller.uiState.value.availableRemotePackages
            .firstOrNull { it.manifest.slug.equals(slug, ignoreCase = true) }
        if (cachedPkg != null) {
            val ok = controller.installRemotePackage(cachedPkg, sourceUrl = cachedPkg.repo.htmlUrl)
            return if (ok) {
                invalidateCache()
                PluginUpdateActionResult(ok = true, message = "Updated plugin ${cachedPkg.manifest.name}")
            } else {
                PluginUpdateActionResult(ok = false, error = "Failed installing plugin '$slug'")
            }
        }

        val sourceUrl = item.metadata["source_url"].orEmpty().ifBlank { item.releaseUrl }
        if (sourceUrl.contains("github.com/", ignoreCase = true)) {
            val fetched = controller.addGitHubRepository(sourceUrl)
                .firstOrNull { it.manifest.slug.equals(slug, ignoreCase = true) }
            if (fetched != null) {
                val ok = controller.installRemotePackage(fetched, sourceUrl = sourceUrl)
                return if (ok) {
                    invalidateCache()
                    PluginUpdateActionResult(ok = true, message = "Updated plugin ${fetched.manifest.name}")
                } else {
                    PluginUpdateActionResult(ok = false, error = "Failed installing plugin '$slug' from GitHub")
                }
            }
        }

        val cfg = ecosystem.configStore.current
        if (cfg.mediaHubUrl.isNotBlank() && cfg.mediaHubToken.isNotBlank()) {
            val remoteOk = postMediaHubInstall(cfg.mediaHubUrl, cfg.mediaHubToken, slug, sourceUrl, backup, version)
            if (remoteOk) {
                invalidateCache()
                controller.syncWithMediaHub()
                return PluginUpdateActionResult(ok = true, message = "Triggered Media Hub update for '$slug'")
            }
        }

        val syncResult = controller.syncWithMediaHub()
        return if (syncResult.isSuccess) {
            invalidateCache()
            PluginUpdateActionResult(ok = true, message = "Synced plugin '$slug' (${syncResult.getOrDefault(0)} updated)")
        } else {
            PluginUpdateActionResult(
                ok = false,
                error = syncResult.exceptionOrNull()?.message ?: "Plugin update failed for '$slug'",
            )
        }
    }

    fun invalidateCache() {
        cachedCatalogAtMs = 0L
    }

    private suspend fun fetchMediaHubCatalog(
        baseUrl: String,
        token: String,
        platform: String,
    ): Map<String, InstalledPluginSnapshot> = cacheMutex.withLock {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val now = System.currentTimeMillis()
        val url = if (platform.isNotBlank()) {
            "$cleanBase/api/v1/plugins/catalog?platform=$platform"
        } else {
            "$cleanBase/api/v1/plugins/catalog"
        }
        if (url == cachedCatalogUrl && now - cachedCatalogAtMs < CACHE_TTL_MS && cachedCatalog.isNotEmpty()) {
            return@withLock cachedCatalog
        }
        val parsed = withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("Authorization", "Bearer ${token.trim()}")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use emptyMap()
                    val body = resp.body?.string().orEmpty()
                    parseCatalogJson(body)
                }
            }.onFailure { err ->
                FaserfLogger.d(TAG, "Media Hub plugin catalog fetch failed: ${err.message}")
            }.getOrDefault(emptyMap())
        }
        if (parsed.isNotEmpty()) {
            cachedCatalogUrl = url
            cachedCatalogAtMs = now
            cachedCatalog = parsed
        }
        parsed
    }

    private suspend fun postMediaHubInstall(
        baseUrl: String,
        token: String,
        slug: String,
        sourceUrl: String,
        backup: Boolean?,
        version: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().apply {
                put("slug", slug)
                if (sourceUrl.isNotBlank()) put("source_url", sourceUrl)
                if (backup != null) put("backup", backup)
                if (!version.isNullOrBlank()) put("version", version)
            }.toString()
            val req = Request.Builder()
                .url("${baseUrl.trim().trimEnd('/')}/api/v1/plugins/install")
                .header("Accept", "application/json")
                .header("Authorization", "Bearer ${token.trim()}")
                .post(payload.toRequestBody(jsonMediaType))
                .build()
            httpClient.newCall(req).execute().use { resp -> resp.isSuccessful }
        }.onFailure { err ->
            FaserfLogger.d(TAG, "Media Hub plugin install failed for '$slug': ${err.message}")
        }.getOrDefault(false)
    }

    private fun parseCatalogJson(raw: String): Map<String, InstalledPluginSnapshot> {
        if (raw.isBlank()) return emptyMap()
        val arr = JSONObject(raw).optJSONArray("plugins") ?: return emptyMap()
        return buildMap {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val slug = obj.optString("slug").trim().lowercase()
                if (slug.isEmpty()) continue
                val latest = obj.optString("latest_version").ifBlank { obj.optString("version") }.trim()
                val sourceUrl = obj.optString("source_url").ifBlank { obj.optString("repo_url") }.trim()
                val releaseUrl = obj.optString("release_url").ifBlank { obj.optString("docs_url") }.ifBlank { sourceUrl }.trim()
                put(
                    slug,
                    InstalledPluginSnapshot(
                        slug = slug,
                        name = obj.optString("name", slug),
                        installedVersion = obj.optString("installed_version"),
                        latestVersion = latest.ifBlank { null },
                        subtitle = obj.optString("description"),
                        releaseUrl = releaseUrl,
                        downloadUrl = obj.optString("download_url"),
                        sha256 = obj.optString("sha256"),
                        changelogMarkdown = obj.optString("changelog_markdown"),
                        iconUrl = obj.optString("icon_url"),
                        isBuiltin = obj.optBoolean("builtin", false),
                        metadata = if (sourceUrl.isNotBlank()) mapOf("source_url" to sourceUrl) else emptyMap(),
                    ),
                )
            }
        }
    }
}

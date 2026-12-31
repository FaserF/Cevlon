package de.faserf.pluginstore

import de.faserf.common.FaserfLogger
import de.faserf.plugin.AiPluginStudioClient
import de.faserf.plugin.AiStudioConfig
import de.faserf.plugin.GeneratedPluginBundle
import de.faserf.plugin.GitHubPluginRepositoryClient
import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.NormalizedGitHubRepo
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginPersonalizationOverride
import de.faserf.plugin.PluginRepositoryEntry
import de.faserf.plugin.PluginSearchHit
import de.faserf.plugin.PluginShelf
import de.faserf.plugin.PluginShelfItem
import de.faserf.plugin.PluginUiDocument
import de.faserf.plugin.RemotePluginPackage
import de.faserf.plugin.SandboxedLauncherPlugin
import de.faserf.plugin.SandboxedPluginRuntime
import de.faserf.plugin.optionsReader
import de.faserf.plugin.sync.PluginSyncKind
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Disk-persisted metadata for an installed third-party GitHub or AI-generated plugin bundle.
 */
internal data class PersistedPluginMeta(
    val slug: String,
    val sourceUrl: String = "",
    val kind: PluginSyncKind = PluginSyncKind.GITHUB,
    val installedAtEpochMs: Long = 0L,
    val approvedDomains: Set<String> = emptySet(),
    val permissionApprovalToken: String? = null,
)

internal data class PersistedPluginBundle(
    val manifest: PluginManifest,
    val pluginJs: String,
    val uiDocument: PluginUiDocument?,
    val docsMarkdown: String,
    val meta: PersistedPluginMeta,
)

/**
 * Handles remote GitHub plugin fetching, disk bundle persistence under
 * `<thirdPartyStorageDir>/<slug>/{manifest.json,plugin.js,ui.json,DOCS.md,meta.json}`,
 * real Rhino [SandboxedPluginRuntime] execution, and AI Plugin Studio calls.
 */
internal object PluginStoreRemoteAndAi {
    private const val TAG = "PluginStoreRemoteAi"

    suspend fun fetchRemotePackages(
        repoClient: GitHubPluginRepositoryClient,
        rawRepoUrl: String,
    ): Pair<String, List<RemotePluginPackage>> {
        val (repo, index) = repoClient.fetchRepositoryIndex(rawRepoUrl)
        val packages = index.plugins.mapNotNull { entry ->
            try {
                repoClient.fetchPluginPackage(repo, entry)
            } catch (e: RuntimeException) {
                FaserfLogger.w(TAG, "Skipping unreachable plugin '${entry.slug}' in $rawRepoUrl", e)
                null
            }
        }
        return index.name to packages
    }

    fun toRemotePackage(bundle: GeneratedPluginBundle): RemotePluginPackage {
        val localRepo = NormalizedGitHubRepo(
            owner = "local",
            repo = "ai-studio",
            branch = "local",
            subPath = bundle.slug,
            rawBaseUrl = "local://ai-studio",
            repositoryJsonUrl = "local://ai-studio/repository.json",
            htmlUrl = "local://ai-studio/${bundle.slug}",
        )
        val entry = PluginRepositoryEntry(
            slug = bundle.slug,
            name = bundle.manifest.name,
            version = bundle.manifest.version,
            description = bundle.manifest.description,
            path = bundle.slug,
            engine = bundle.manifest.engine,
            builtin = false,
            removable = true,
            capabilities = bundle.manifest.capabilities,
        )
        return RemotePluginPackage(
            repo = localRepo,
            entry = entry,
            manifest = bundle.manifest.copy(builtin = false, removable = true),
            uiDocument = bundle.uiDocument,
            pluginJs = bundle.pluginJs,
            docsMd = bundle.docsMd,
            translations = emptyMap(),
        )
    }

    fun persistPackage(
        storageDir: File,
        pkg: RemotePluginPackage,
        sourceUrl: String,
        kind: PluginSyncKind,
        approvedDomains: Set<String> = pkg.manifest.allowedDomains.toSet(),
        permissionApprovalToken: String? = null,
    ): File? = PluginBundlePersistence.persist(storageDir, pkg, sourceUrl, kind, approvedDomains, permissionApprovalToken)

    fun deletePersistedPackage(storageDir: File, slug: String): Boolean = PluginBundlePersistence.delete(storageDir, slug)

    fun loadPersistedPackages(storageDir: File): List<PersistedPluginBundle> = PluginBundlePersistence.loadAll(storageDir)

    fun loadMetaMap(storageDir: File): Map<String, PersistedPluginMeta> =
        PluginBundlePersistence.loadAll(storageDir).associate { it.manifest.slug to it.meta }

    /**
     * Wraps a bundled, third-party, or AI JS plugin bundle in [SandboxedLauncherPlugin] so all
     * declared facets and lifecycle hooks execute inside [sandboxRuntime] (Mozilla Rhino ES6
     * interpreted mode with allowlisted `http.fetch`, scoped storage, and typed options).
     */
    fun createSandboxedPlugin(
        manifest: PluginManifest,
        configStore: PluginConfigStore,
        source: String,
        sandboxRuntime: SandboxedPluginRuntime = SandboxedPluginRuntime(),
    ): LauncherPlugin = SandboxedLauncherPlugin(
        manifest = manifest,
        source = source,
        runtime = sandboxRuntime,
        contextProvider = {
            val cfg = configStore.load(manifest)
            JSONObject()
                .put("slug", manifest.slug)
                .put("version", manifest.version)
                .put("enabled", cfg.enabled)
                .put("options", configStore.optionsReader(manifest).toTypedJson(includeSecrets = true))
        },
        isEnabledProvider = { configStore.load(manifest).enabled },
    )

    internal fun parseShelves(slug: String, payload: JSONObject): List<PluginShelf> {
        val arr = payload.optJSONArray("shelves") ?: payload.optJSONArray("value") ?: payload.optJSONArray("items") ?: return emptyList()
        if (arr.length() == 0) return emptyList()
        val first = arr.optJSONObject(0) ?: return emptyList()
        // Support either an array of shelf objects or a flat array of items wrapped into a default shelf.
        return if (first.has("items")) {
            buildList {
                for (i in 0 until arr.length()) {
                    val shelfObj = arr.optJSONObject(i) ?: continue
                    val items = parseShelfItems(shelfObj.optJSONArray("items"))
                    if (items.isNotEmpty()) {
                        add(
                            PluginShelf(
                                id = shelfObj.optString("id").ifBlank { "${slug}_shelf_$i" },
                                title = shelfObj.optString("title").ifBlank { slug },
                                items = items,
                                layout = shelfObj.optString("layout").ifBlank { "row" },
                            ),
                        )
                    }
                }
            }
        } else {
            val items = parseShelfItems(arr)
            if (items.isEmpty()) emptyList() else listOf(PluginShelf(id = "${slug}_shelf_0", title = slug, items = items))
        }
    }

    private fun parseShelfItems(arr: JSONArray?): List<PluginShelfItem> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val title = obj.optString("title").trim()
                if (title.isEmpty()) continue
                add(
                    PluginShelfItem(
                        id = obj.optString("id").ifBlank { "item_$i" },
                        title = title,
                        subtitle = obj.optString("subtitle").ifBlank { null },
                        imageUrl = obj.optString("imageUrl").ifBlank { obj.optString("image_url") }.ifBlank { null },
                        deepLink = obj.optString("deepLink").ifBlank { obj.optString("deep_link") }.ifBlank { obj.optString("path") }.ifBlank { null },
                        badge = obj.optString("badge").ifBlank { null },
                    ),
                )
            }
        }
    }

    internal fun parseSearchHits(slug: String, payload: JSONObject): List<PluginSearchHit> {
        val arr = payload.optJSONArray("hits")
            ?: payload.optJSONArray("results")
            ?: payload.optJSONArray("value")
            ?: payload.optJSONArray("items")
            ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val title = obj.optString("title").trim()
                if (title.isEmpty()) continue
                add(
                    PluginSearchHit(
                        id = obj.optString("id").ifBlank { "${slug}_hit_$i" },
                        pluginSlug = slug,
                        title = title,
                        subtitle = obj.optString("subtitle").ifBlank { obj.optString("description") }.ifBlank { null },
                        imageUrl = obj.optString("imageUrl").ifBlank { obj.optString("image_url") }.ifBlank { null },
                        deepLink = obj.optString("deepLink").ifBlank { obj.optString("deep_link") }.ifBlank { obj.optString("path") }.ifBlank { null },
                        kind = obj.optString("kind").ifBlank { obj.optString("type") }.ifBlank { "item" },
                        score = obj.optDouble("score", 0.5),
                    ),
                )
            }
        }
    }

    fun validateSandboxSource(source: String?) {
        if (!source.isNullOrBlank()) {
            SandboxedPluginRuntime.validateSource(source)
        }
    }

    suspend fun generateBundle(
        client: AiPluginStudioClient,
        prompt: String,
        preferredSlug: String?,
    ): GeneratedPluginBundle = client.generatePlugin(prompt, preferredSlug)

    suspend fun personalize(
        client: AiPluginStudioClient,
        manifest: PluginManifest,
        current: PluginPersonalizationOverride?,
        prompt: String,
    ): PluginPersonalizationOverride = client.personalizePlugin(manifest, current, prompt)

    fun exportZip(
        clientFactory: (AiStudioConfig) -> AiPluginStudioClient,
        bundle: GeneratedPluginBundle,
        dest: File,
    ): File {
        dest.parentFile?.mkdirs()
        val client = clientFactory(AiStudioConfig("https://localhost", "", "auto/coding"))
        return client.exportBundleAsZip(bundle, dest)
    }
}

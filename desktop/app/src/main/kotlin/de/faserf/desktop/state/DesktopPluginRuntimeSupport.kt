// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.cinemaproto.settings.SkipSegmentMode
import de.faserf.plugin.AudioSourceProvider
import de.faserf.plugin.AutomationProvider
import de.faserf.plugin.ConnectorInterfaceProvider
import de.faserf.plugin.GitHubPluginRepositoryClient
import de.faserf.plugin.InlinePreviewProvider
import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.MediaCatalogProvider
import de.faserf.plugin.NotificationAssistantProvider
import de.faserf.plugin.NotificationSourceProvider
import de.faserf.plugin.PluginActionResult
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginHook
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginSearchHit
import de.faserf.plugin.optionsReader
import de.faserf.plugin.PluginSecretVault
import de.faserf.plugin.PluginSettingsProvider
import de.faserf.plugin.PluginShelf
import de.faserf.plugin.PluginShelfItem
import de.faserf.plugin.RemotePluginPackage
import de.faserf.plugin.SandboxedLauncherPlugin
import de.faserf.plugin.SandboxedPluginRuntime
import de.faserf.plugin.SmartHomeInterfaceProvider
import de.faserf.plugin.StoredPluginConfig
import de.faserf.plugin.UpdateSourceProvider
import de.faserf.plugin.VirtualAppContribution
import de.faserf.plugin.sync.PluginSyncRecord
import org.json.JSONArray
import org.json.JSONObject

/**
 * Runtime helpers extracted from [DesktopPluginHost]: Rhino JS lifecycle delegation for
 * `js:<slug>` built-ins and dynamic plugins, config-aware health checks, core option/secret
 * propagation, and remote package installation during fleet sync.
 */
internal object DesktopPluginRuntimeSupport {
    fun buildPluginAdapter(
        manifest: PluginManifest,
        configStore: PluginConfigStore,
        secretVault: PluginSecretVault,
        persistence: DesktopPluginPersistence,
        sandbox: SandboxedPluginRuntime,
        bundledSourceOverride: String? = null,
    ): LauncherPlugin {
        val initialSource = persistence.loadSourceJs(manifest.slug)?.takeIf { it.isNotBlank() }
            ?: bundledSourceOverride?.takeIf { it.isNotBlank() }
        if (!initialSource.isNullOrBlank()) {
            return SandboxedLauncherPlugin(
                manifest = manifest,
                source = initialSource,
                runtime = sandbox,
                contextProvider = {
                    JSONObject()
                        .put("slug", manifest.slug)
                        .put("version", manifest.version)
                        .put("enabled", configStore.load(manifest).enabled)
                        .put("options", configStore.optionsReader(manifest).toTypedJson(includeSecrets = true))
                },
                isEnabledProvider = { configStore.load(manifest).enabled },
            )
        }
        return object : LauncherPlugin {
        override val manifest: PluginManifest = manifest

        private fun resolveSource(): String? =
            persistence.loadSourceJs(manifest.slug)?.takeIf { it.isNotBlank() }
                ?: bundledSourceOverride?.takeIf { it.isNotBlank() }

        private fun isJsBacked(): Boolean =
            manifest.engine.startsWith("js:", ignoreCase = true) ||
                !manifest.builtin ||
                !resolveSource().isNullOrBlank()

        private fun buildContext(): JSONObject = JSONObject()
            .put("slug", manifest.slug)
            .put("version", manifest.version)
            .put("enabled", configStore.load(manifest).enabled)
            .put("options", configStore.optionsReader(manifest).toTypedJson(includeSecrets = true))

        override suspend fun checkHealth(): PluginHealthReport {
            val cfg = configStore.load(manifest)
            if (!cfg.enabled) {
                return PluginHealthReport(manifest.slug, PluginHealthStatus.DISABLED, "Disabled")
            }
            if (isJsBacked() && resolveSource().isNullOrBlank()) {
                return PluginHealthReport(manifest.slug, PluginHealthStatus.DEGRADED, "Missing plugin.js")
            }
            return evaluateConfigHealth(manifest, cfg, secretVault)
        }

        override suspend fun homeShelves(): List<PluginShelf> {
            if (!isJsBacked()) return emptyList()
            val source = resolveSource() ?: return emptyList()
            val out = sandbox.executeHook(manifest, source, PluginHook.ON_HOME_SHELVES, buildContext()).getOrNull()
                ?: return emptyList()
            return parseShelves(out, manifest.slug)
        }

        override suspend fun search(query: String): List<PluginSearchHit> {
            if (!isJsBacked()) return emptyList()
            val source = resolveSource() ?: return emptyList()
            val ctx = buildContext().put("query", query)
            val out = sandbox.executeHook(manifest, source, PluginHook.ON_SEARCH, ctx).getOrNull() ?: return emptyList()
            return parseSearchHits(out, manifest.slug)
        }

        private val facets = DesktopPluginFacetBinder(
            manifest = manifest,
            sandbox = sandbox,
            isEnabled = { configStore.load(manifest).enabled },
            sourceProvider = { if (isJsBacked()) resolveSource() else null },
            contextProvider = ::buildContext,
            actionExecutor = ::executeAction,
        )

        override fun virtualAppFacet(): VirtualAppContribution? = facets.virtualAppFacet()
        override fun mediaCatalogFacet(): MediaCatalogProvider? = facets.mediaCatalogFacet()
        override fun audioSourceFacet(): AudioSourceProvider? = facets.audioSourceFacet()
        override fun smartHomeFacet(): SmartHomeInterfaceProvider? = facets.smartHomeFacet()
        override fun connectorFacet(): ConnectorInterfaceProvider? = facets.connectorFacet(::search)
        override fun automationFacet(): AutomationProvider? = facets.automationFacet()
        override fun notificationAssistantFacet(): NotificationAssistantProvider? = facets.notificationAssistantFacet()
        override fun notificationSourceFacet(): NotificationSourceProvider? = facets.notificationSourceFacet()
        override fun updateSourceFacet(): UpdateSourceProvider? = facets.updateSourceFacet()
        override fun settingsFacet(): PluginSettingsProvider? = facets.settingsFacet()
        override fun inlinePreviewFacet(): InlinePreviewProvider? = facets.inlinePreviewFacet()

        override suspend fun executeAction(actionId: String, params: Map<String, Any?>): PluginActionResult {
            if (!isJsBacked()) return super.executeAction(actionId, params)
            val source = resolveSource()
                ?: return PluginActionResult(false, "Missing plugin.js for '${manifest.slug}'")
            val ctx = buildContext().put("actionId", actionId).put("params", JSONObject(params))
            val initial = sandbox.executeHook(manifest, source, PluginHook.ON_ACTION, ctx)
            val result = if (
                initial.isSuccess &&
                actionId.contains('.') &&
                initial.getOrNull()?.optString("error")?.startsWith("Unsupported action") == true
            ) {
                val shortId = actionId.substringAfterLast('.')
                sandbox.executeHook(manifest, source, PluginHook.ON_ACTION, buildContext().put("actionId", shortId).put("params", JSONObject(params)))
            } else {
                initial
            }
            return result.fold(
                onSuccess = { obj ->
                    PluginActionResult(
                        success = obj.optBoolean("success", obj.optBoolean("ok", true)),
                        message = obj.optString("message").ifBlank { obj.optString("error") },
                        deepLink = obj.optString("deepLink").ifBlank { obj.optString("deep_link") }.ifBlank { null },
                    )
                },
                onFailure = { err -> PluginActionResult(false, err.message ?: "Hook execution failed") },
            )
        }
        }
    }

    fun evaluateConfigHealth(
        manifest: PluginManifest,
        cfg: StoredPluginConfig,
        secretVault: PluginSecretVault,
    ): PluginHealthReport {
        val opts = cfg.options
        fun str(key: String): String = opts[key]?.toString()?.trim().orEmpty()
        fun hasSecret(key: String): Boolean = !secretVault.getSecret(manifest.slug, key).isNullOrBlank()
        val missing = when (manifest.slug) {
            "homeassistant" -> buildList {
                if (str("ha_url").isBlank()) add("ha_url")
                if (!hasSecret("access_token")) add("access_token")
            }
            "seerr" -> buildList {
                if (str("server_url").isBlank()) add("server_url")
                if (!hasSecret("api_key")) add("api_key")
            }
            "hermes-ai" -> buildList {
                if (str("hub_url").isBlank()) add("hub_url")
                if (!hasSecret("api_token")) add("api_token")
            }
            "omniroute" -> buildList {
                if (str("base_url").isBlank()) add("base_url")
                if (!hasSecret("api_key")) add("api_key")
            }
            "media-hub" -> buildList {
                if (str("server_url").isBlank()) add("server_url")
            }
            else -> emptyList()
        }
        return if (missing.isNotEmpty()) {
            PluginHealthReport(
                slug = manifest.slug,
                status = PluginHealthStatus.DEGRADED,
                message = "Configure: ${missing.joinToString(", ")}",
            )
        } else {
            val label = if (manifest.builtin) "Active" else "Installed"
            PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY, label)
        }
    }

    fun legacyOptionsFor(manifest: PluginManifest, preferences: DesktopPreferences): Map<String, Any> =
        when (manifest.slug) {
            "media-hub" -> mapOf("server_url" to preferences.mediaHubBaseUrl)
            "homeassistant" -> mapOf(
                "ha_url" to preferences.haUrl,
                "mqtt_topic_prefix" to preferences.mqttTopicPrefix,
                "companion_port" to preferences.companionPort,
            )
            "seerr" -> mapOf("server_url" to preferences.seerrBaseUrl)
            "hermes-ai" -> mapOf("hub_url" to preferences.launcherAccountBaseUrl)
            "jellyfin" -> mapOf(
                "auto_skip_intros" to (preferences.cinema.skipIntroMode == SkipSegmentMode.AUTO_SKIP),
                "auto_skip_credits" to (preferences.cinema.skipCreditsMode == SkipSegmentMode.AUTO_SKIP),
            )
            else -> emptyMap()
        }.filterValues { it != "" }

    fun propagateCorePluginOptions(
        configs: Map<String, StoredPluginConfig>,
        secretVault: PluginSecretVault,
        onSync: ((DesktopPreferences) -> DesktopPreferences) -> Unit,
        onSecretSync: (String, String) -> Unit,
    ) {
        fun optStr(slug: String, key: String): String? =
            configs[slug]?.options?.get(key)?.toString()?.trim()?.takeIf { it.isNotEmpty() }

        val mediaHubUrl = optStr("media-hub", "server_url")
        val haUrl = optStr("homeassistant", "ha_url")
        val mqttPrefix = optStr("homeassistant", "mqtt_topic_prefix")
        val companionPort = (configs["homeassistant"]?.options?.get("companion_port") as? Number)?.toInt()
            ?.takeIf { it in 1024..65535 }
        val seerrUrl = optStr("seerr", "server_url")
        val hermesUrl = optStr("hermes-ai", "hub_url")
        val skipIntros = configs["jellyfin"]?.options?.get("auto_skip_intros") as? Boolean
        val skipCredits = configs["jellyfin"]?.options?.get("auto_skip_credits") as? Boolean

        if (listOf(mediaHubUrl, haUrl, mqttPrefix, companionPort, seerrUrl, hermesUrl, skipIntros, skipCredits).any { it != null }) {
            onSync { p ->
                val nextCinema = if (skipIntros != null || skipCredits != null) {
                    p.cinema.copy(
                        skipIntroMode = skipIntros?.let { if (it) SkipSegmentMode.AUTO_SKIP else SkipSegmentMode.PROMPT } ?: p.cinema.skipIntroMode,
                        skipCreditsMode = skipCredits?.let { if (it) SkipSegmentMode.AUTO_SKIP else SkipSegmentMode.PROMPT } ?: p.cinema.skipCreditsMode,
                    )
                } else p.cinema
                p.copy(
                    mediaHubBaseUrl = mediaHubUrl ?: p.mediaHubBaseUrl,
                    haUrl = haUrl ?: p.haUrl,
                    mqttTopicPrefix = mqttPrefix ?: p.mqttTopicPrefix,
                    companionPort = companionPort ?: p.companionPort,
                    seerrBaseUrl = seerrUrl ?: p.seerrBaseUrl,
                    launcherAccountBaseUrl = hermesUrl ?: p.launcherAccountBaseUrl,
                    cinema = nextCinema,
                )
            }
        }
        secretVault.getSecret("homeassistant", "access_token")?.takeIf { it.isNotBlank() }?.let { onSecretSync("ha_access_token", it) }
        secretVault.getSecret("homeassistant", "mqtt_password")?.takeIf { it.isNotBlank() }?.let { onSecretSync("mqtt_password", it) }
        secretVault.getSecret("seerr", "api_key")?.takeIf { it.isNotBlank() }?.let { onSecretSync("seerr_api_key", it) }
        secretVault.getSecret("media-hub", "api_token")?.takeIf { it.isNotBlank() }?.let { onSecretSync("launcher_bearer_token", it) }
        secretVault.getSecret("hermes-ai", "api_token")?.takeIf { it.isNotBlank() }?.let { onSecretSync("launcher_bearer_token", it) }
        secretVault.getSecret("omniroute", "api_key")?.takeIf { it.isNotBlank() }?.let { onSecretSync("omniroute_api_key", it) }
        optStr("omniroute", "base_url")?.let { onSecretSync("omniroute_base_url", it) }
    }

    suspend fun fetchAndInstallSyncedRecord(
        slug: String,
        record: PluginSyncRecord,
        repoClient: GitHubPluginRepositoryClient,
        installPackage: (RemotePluginPackage) -> Unit,
    ): Result<PluginManifest> = runCatching {
        val (repo, index) = repoClient.fetchRepositoryIndex(record.sourceUrl)
        val entry = index.plugins.firstOrNull { it.slug == slug }
            ?: error("Synced plugin '$slug' not found in ${record.sourceUrl}")
        val pkg = repoClient.fetchPluginPackage(repo, entry)
        installPackage(pkg)
        pkg.manifest
    }

    private fun parseShelves(out: JSONObject, slug: String): List<PluginShelf> {
        val arr = out.optJSONArray("shelves") ?: out.optJSONArray("result") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val itemsArr = o.optJSONArray("items") ?: JSONArray()
            val items = (0 until itemsArr.length()).mapNotNull { j ->
                val it = itemsArr.optJSONObject(j) ?: return@mapNotNull null
                PluginShelfItem(
                    id = it.optString("id").ifBlank { "$slug-$i-$j" },
                    title = it.optString("title"),
                    subtitle = it.optString("subtitle").ifBlank { null },
                    imageUrl = it.optString("imageUrl").ifBlank { null },
                    deepLink = it.optString("deepLink").ifBlank { null },
                )
            }
            PluginShelf(
                id = o.optString("id").ifBlank { "$slug-shelf-$i" },
                title = o.optString("title"),
                items = items,
            )
        }
    }

    private fun parseSearchHits(out: JSONObject, slug: String): List<PluginSearchHit> {
        val arr = out.optJSONArray("results") ?: out.optJSONArray("hits") ?: out.optJSONArray("result") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            PluginSearchHit(
                id = o.optString("id").ifBlank { "$slug-hit-$i" },
                pluginSlug = slug,
                title = o.optString("title"),
                subtitle = o.optString("subtitle").ifBlank { o.optString("description") }.ifBlank { null },
                imageUrl = o.optString("imageUrl").ifBlank { o.optString("image_url") }.ifBlank { null },
                deepLink = o.optString("deepLink").ifBlank { o.optString("deep_link") }.ifBlank { o.optString("path") }.ifBlank { null },
                kind = o.optString("kind").ifBlank { o.optString("type") }.ifBlank { "item" },
            )
        }
    }
}

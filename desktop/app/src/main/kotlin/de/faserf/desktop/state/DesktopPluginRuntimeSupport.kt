// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.cinemaproto.settings.SkipSegmentMode
import de.faserf.plugin.GitHubPluginRepositoryClient
import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.PluginActionResult
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginHook
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginSearchHit
import de.faserf.plugin.PluginSecretVault
import de.faserf.plugin.PluginShelf
import de.faserf.plugin.PluginShelfItem
import de.faserf.plugin.RemotePluginPackage
import de.faserf.plugin.SandboxedPluginRuntime
import de.faserf.plugin.StoredPluginConfig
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
    ): LauncherPlugin = object : LauncherPlugin {
        override val manifest: PluginManifest = manifest

        private fun isJsBacked(): Boolean =
            manifest.engine.startsWith("js:", ignoreCase = true) || !manifest.builtin

        private fun buildContext(): JSONObject {
            val opts = DesktopTypedPluginOptions.fromStore(manifest, configStore).toTypedMap()
            return JSONObject().put("slug", manifest.slug).put("options", JSONObject(opts))
        }

        override suspend fun checkHealth(): PluginHealthReport {
            val cfg = configStore.load(manifest)
            if (!cfg.enabled) {
                return PluginHealthReport(manifest.slug, PluginHealthStatus.DISABLED, "Disabled")
            }
            if (isJsBacked() && persistence.loadSourceJs(manifest.slug).isNullOrBlank()) {
                return PluginHealthReport(manifest.slug, PluginHealthStatus.DEGRADED, "Missing plugin.js")
            }
            return evaluateConfigHealth(manifest, cfg, secretVault)
        }

        override suspend fun homeShelves(): List<PluginShelf> {
            if (!isJsBacked()) return emptyList()
            val source = persistence.loadSourceJs(manifest.slug) ?: return emptyList()
            val out = sandbox.executeHook(manifest, source, PluginHook.ON_HOME_SHELVES, buildContext()).getOrNull()
                ?: return emptyList()
            return parseShelves(out, manifest.slug)
        }

        override suspend fun search(query: String): List<PluginSearchHit> {
            if (!isJsBacked()) return emptyList()
            val source = persistence.loadSourceJs(manifest.slug) ?: return emptyList()
            val ctx = buildContext().put("query", query)
            val out = sandbox.executeHook(manifest, source, PluginHook.ON_SEARCH, ctx).getOrNull() ?: return emptyList()
            return parseSearchHits(out, manifest.slug)
        }

        override suspend fun executeAction(actionId: String, params: Map<String, Any?>): PluginActionResult {
            if (!isJsBacked()) return super.executeAction(actionId, params)
            val source = persistence.loadSourceJs(manifest.slug)
                ?: return PluginActionResult(false, "Missing plugin.js for '${manifest.slug}'")
            val ctx = buildContext().put("actionId", actionId).put("params", JSONObject(params))
            return sandbox.executeHook(manifest, source, PluginHook.ON_ACTION, ctx).fold(
                onSuccess = { obj ->
                    PluginActionResult(
                        success = obj.optBoolean("success", obj.optBoolean("ok", true)),
                        message = obj.optString("message"),
                        deepLink = obj.optString("deepLink").ifBlank { null },
                    )
                },
                onFailure = { err -> PluginActionResult(false, err.message ?: "Hook execution failed") },
            )
        }
    }

    fun evaluateConfigHealth(
        manifest: PluginManifest,
        cfg: StoredPluginConfig,
        secretVault: PluginSecretVault,
    ): PluginHealthReport {
        val opts = DesktopTypedPluginOptions.fromMap(manifest, cfg.options)
        fun hasSecret(key: String): Boolean = !secretVault.getSecret(manifest.slug, key).isNullOrBlank()
        val missing = when (manifest.slug) {
            "homeassistant" -> buildList {
                if (opts.url("ha_url").isBlank()) add("ha_url")
                if (!hasSecret("access_token")) add("access_token")
            }
            "seerr" -> buildList {
                if (opts.url("server_url").isBlank()) add("server_url")
                if (!hasSecret("api_key")) add("api_key")
            }
            "hermes-ai" -> buildList {
                if (opts.url("hub_url").isBlank()) add("hub_url")
                if (!hasSecret("api_token")) add("api_token")
            }
            "omniroute" -> buildList {
                if (opts.url("base_url").isBlank()) add("base_url")
                if (!hasSecret("api_key")) add("api_key")
            }
            "media-hub" -> buildList {
                if (opts.url("server_url").isBlank()) add("server_url")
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

        fun typedFor(slug: String): DesktopTypedPluginOptions? {
            val opts = configs[slug]?.options ?: return null
            return DesktopTypedPluginOptions.fromMap(
                PluginManifest(slug = slug, name = slug, version = "1.0.0"),
                opts,
            )
        }

        val mediaHubUrl = optStr("media-hub", "server_url")
        val haUrl = optStr("homeassistant", "ha_url")
        val mqttPrefix = optStr("homeassistant", "mqtt_topic_prefix")
        val companionPort = typedFor("homeassistant")?.intOrNull("companion_port", 1024..65535)
        val seerrUrl = optStr("seerr", "server_url")
        val hermesUrl = optStr("hermes-ai", "hub_url")
        val skipIntros = typedFor("jellyfin")?.boolOrNull("auto_skip_intros")
        val skipCredits = typedFor("jellyfin")?.boolOrNull("auto_skip_credits")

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
                subtitle = o.optString("subtitle").ifBlank { null },
                imageUrl = o.optString("imageUrl").ifBlank { null },
                deepLink = o.optString("deepLink").ifBlank { null },
            )
        }
    }
}

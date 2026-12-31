// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.pluginstore

import de.faserf.plugin.AudioSourceProvider
import de.faserf.plugin.AutomationProvider
import de.faserf.plugin.ConnectorInterfaceProvider
import de.faserf.plugin.InlinePreviewProvider
import de.faserf.plugin.InlinePreviewRequest
import de.faserf.plugin.InlinePreviewSpec
import de.faserf.plugin.LauncherPluginHost
import de.faserf.plugin.MediaCatalogProvider
import de.faserf.plugin.PluginActionResult
import de.faserf.plugin.PluginAudioStream
import de.faserf.plugin.PluginAudioTrack
import de.faserf.plugin.PluginCapability
import de.faserf.plugin.PluginConnectorCard
import de.faserf.plugin.PluginFacetNames
import de.faserf.plugin.PluginHook
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginMediaItem
import de.faserf.plugin.PluginMediaStream
import de.faserf.plugin.PluginPlatform
import de.faserf.plugin.PluginSettingsContribution
import de.faserf.plugin.PluginSettingsPlacement
import de.faserf.plugin.PluginSettingsProvider
import de.faserf.plugin.PluginSettingsTrustPolicy
import de.faserf.plugin.PluginSmartHomeEntity
import de.faserf.plugin.PluginUiDslCodec
import de.faserf.plugin.PluginUiPage
import de.faserf.plugin.PluginUpdateActionResult
import de.faserf.plugin.PluginUpdateSourceCapabilities
import de.faserf.plugin.SandboxedPluginRuntime
import de.faserf.plugin.SmartHomeInterfaceProvider
import de.faserf.plugin.UpdateSourceProvider
import de.faserf.plugin.VirtualAppContribution
import org.json.JSONArray
import org.json.JSONObject

/**
 * Config-gated, option-injecting bindings for all 9 core `SandboxedLauncherPlugin` facets.
 * Ensures every facet hook respects `PluginConfigStore.enabled` and receives `ctx.options`.
 */
internal object SandboxedCoreFacetSupport {
    private fun JSONObject.cleanStr(key: String): String? =
        optString(key).trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }

    private fun JSONObject?.toStrMap(): Map<String, String> =
        if (this == null) emptyMap() else buildMap { for (k in keys()) put(k, optString(k)) }

    fun declares(manifest: PluginManifest, facetNames: Set<String>, capability: PluginCapability? = null): Boolean =
        manifest.facets.any { it.lowercase() in facetNames } || (capability != null && capability in manifest.capabilities)

    fun mergeJsonInto(base: JSONObject, raw: String): JSONObject {
        if (raw.isBlank()) return base
        val parsed = runCatching { JSONObject(raw) }.getOrNull() ?: return base
        for (key in parsed.keys()) {
            if (key == "options") {
                val inc = parsed.optJSONObject("options") ?: continue
                val dst = base.optJSONObject("options") ?: JSONObject().also { base.put("options", it) }
                for (ok in inc.keys()) dst.put(ok, inc.opt(ok))
            } else if (!base.has(key)) {
                base.put(key, parsed.opt(key))
            }
        }
        return base
    }

    fun virtualAppFacet(
        manifest: PluginManifest,
        runtime: SandboxedPluginRuntime,
        isEnabled: () -> Boolean,
        source: () -> String,
        baseContext: () -> JSONObject,
    ): VirtualAppContribution? {
        if (!declares(manifest, setOf(PluginFacetNames.VIRTUAL_APP), PluginCapability.VIRTUAL_APP)) return null
        val appId = manifest.virtualAppId ?: manifest.slug.replace('-', '_')
        return object : VirtualAppContribution {
            override val appId: String = appId
            override val virtualPackage: String = "de.faserf.virtual.plugin.${appId.replace('_', '.')}"
            override val title: String = manifest.name
            override val iconKey: String = appId
            override val category: String = manifest.category
            override val supportsTv: Boolean = manifest.supportsPlatform(PluginPlatform.ANDROID_TV)
            override val supportsPhone: Boolean = manifest.supportsPlatform(PluginPlatform.ANDROID_PHONE)
            override val supportsDesktop: Boolean = manifest.supportsPlatform(PluginPlatform.WINDOWS)
            override val supportsWeb: Boolean = manifest.supportsPlatform(PluginPlatform.WEB)
            override val deepLink: String = "faserf-app://$appId"

            override suspend fun renderPage(route: String, params: Map<String, String>): PluginUiPage? {
                val src = source()
                if (!isEnabled() || src.isBlank()) return null
                val ctx = baseContext().put("route", route).put("params", JSONObject(params))
                val json = runtime.executeHook(manifest, src, PluginHook.ON_VIRTUAL_APP_PAGE, ctx).getOrNull() ?: return null
                if (json.length() == 0) return null
                val doc = json.optJSONObject("document")?.let { PluginUiDslCodec.parse(it.toString()) }
                return PluginUiPage(
                    route = json.cleanStr("route") ?: route,
                    title = json.cleanStr("title") ?: manifest.name,
                    subtitle = json.cleanStr("subtitle"),
                    document = doc,
                    metadata = json.optJSONObject("metadata").toStrMap(),
                )
            }
        }
    }

    fun mediaCatalogFacet(
        manifest: PluginManifest,
        runtime: SandboxedPluginRuntime,
        isEnabled: () -> Boolean,
        source: () -> String,
        baseContext: () -> JSONObject,
    ): MediaCatalogProvider? {
        if (!declares(manifest, setOf(PluginFacetNames.MEDIA_CATALOG, "cinema_source"), PluginCapability.CINEMA_SOURCE)) return null
        return object : MediaCatalogProvider {
            override suspend fun browse(libraryId: String, page: Int): List<PluginMediaItem> {
                val src = source()
                if (!isEnabled() || src.isBlank()) return emptyList()
                val ctx = baseContext().put("libraryId", libraryId).put("page", page)
                val arr = runtime.executeHook(manifest, src, PluginHook.ON_MEDIA_BROWSE, ctx)
                    .getOrNull()?.optJSONArray("items") ?: return emptyList()
                return parseMediaItems(arr, libraryId)
            }

            override suspend fun resolveStream(itemId: String): PluginMediaStream? {
                val src = source()
                if (!isEnabled() || src.isBlank()) return null
                val ctx = baseContext().put("itemId", itemId)
                val json = runtime.executeHook(manifest, src, PluginHook.ON_MEDIA_RESOLVE_STREAM, ctx).getOrNull() ?: return null
                val url = json.cleanStr("url") ?: return null
                return PluginMediaStream(
                    itemId = json.cleanStr("item_id") ?: itemId,
                    url = url,
                    mimeType = json.cleanStr("mime_type") ?: "application/vnd.apple.mpegurl",
                    headers = json.optJSONObject("headers").toStrMap(),
                    isLive = json.optBoolean("is_live", false),
                    subtitleUrls = json.optJSONObject("subtitle_urls").toStrMap(),
                )
            }
        }
    }

    fun audioSourceFacet(
        manifest: PluginManifest,
        runtime: SandboxedPluginRuntime,
        isEnabled: () -> Boolean,
        source: () -> String,
        baseContext: () -> JSONObject,
    ): AudioSourceProvider? {
        if (!declares(manifest, setOf(PluginFacetNames.AUDIO_SOURCE), PluginCapability.AUDIO_SOURCE)) return null
        return object : AudioSourceProvider {
            override suspend fun searchTracks(query: String): List<PluginAudioTrack> {
                val src = source()
                if (!isEnabled() || src.isBlank()) return emptyList()
                val ctx = baseContext().put("query", query)
                val arr = runtime.executeHook(manifest, src, PluginHook.ON_AUDIO_SEARCH, ctx)
                    .getOrNull()?.optJSONArray("items") ?: return emptyList()
                return parseAudioTracks(arr, manifest.slug)
            }

            override suspend fun resolveAudioStream(trackId: String): PluginAudioStream? {
                val src = source()
                if (!isEnabled() || src.isBlank()) return null
                val ctx = baseContext().put("trackId", trackId)
                val json = runtime.executeHook(manifest, src, PluginHook.ON_AUDIO_RESOLVE_STREAM, ctx).getOrNull() ?: return null
                val url = json.cleanStr("url") ?: return null
                return PluginAudioStream(
                    trackId = json.cleanStr("track_id") ?: trackId,
                    url = url,
                    mimeType = json.cleanStr("mime_type") ?: "audio/mpeg",
                    bitrateKbps = if (json.has("bitrate_kbps") && !json.isNull("bitrate_kbps")) json.optInt("bitrate_kbps") else null,
                    headers = json.optJSONObject("headers").toStrMap(),
                )
            }
        }
    }

    fun smartHomeFacet(
        manifest: PluginManifest,
        runtime: SandboxedPluginRuntime,
        isEnabled: () -> Boolean,
        source: () -> String,
        baseContext: () -> JSONObject,
    ): SmartHomeInterfaceProvider? {
        if (!declares(manifest, setOf(PluginFacetNames.SMART_HOME, "smart_home_interface"), PluginCapability.SMART_HOME_INTERFACE)) return null
        return object : SmartHomeInterfaceProvider {
            override suspend fun listEntities(domainFilter: String?): List<PluginSmartHomeEntity> {
                val src = source()
                if (!isEnabled() || src.isBlank()) return emptyList()
                val ctx = baseContext().put("domainFilter", domainFilter.orEmpty())
                val json = runtime.executeHook(manifest, src, PluginHook.ON_SMARTHOME_ENTITIES, ctx).getOrNull() ?: return emptyList()
                val arr = json.optJSONArray("entities") ?: json.optJSONArray("items") ?: return emptyList()
                return buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val entityId = obj.cleanStr("entity_id") ?: obj.cleanStr("id") ?: continue
                        add(
                            PluginSmartHomeEntity(
                                entityId = entityId,
                                domain = obj.cleanStr("domain") ?: entityId.substringBefore('.'),
                                name = obj.cleanStr("name") ?: entityId,
                                state = obj.optString("state", "unknown"),
                                area = obj.cleanStr("area"),
                            ),
                        )
                    }
                }
            }

            override suspend fun callService(
                domain: String,
                service: String,
                entityId: String?,
                data: Map<String, Any?>,
            ): PluginActionResult {
                if (!isEnabled()) return PluginActionResult(false, "Plugin '${manifest.name}' is disabled.")
                val src = source()
                if (src.isBlank()) return PluginActionResult(false, "Plugin '${manifest.name}' defines no script.")
                val ctx = baseContext()
                    .put("domain", domain)
                    .put("service", service)
                    .put("entityId", entityId.orEmpty())
                    .put("data", JSONObject().apply { data.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } })
                return runtime.executeHook(manifest, src, PluginHook.ON_SMARTHOME_CALL, ctx).fold(
                    onSuccess = { PluginActionResult(it.optBoolean("success", true), it.cleanStr("message").orEmpty()) },
                    onFailure = { PluginActionResult(false, it.message ?: "Service call failed") },
                )
            }
        }
    }

    fun connectorFacet(
        manifest: PluginManifest,
        runtime: SandboxedPluginRuntime,
        isEnabled: () -> Boolean,
        source: () -> String,
        baseContext: () -> JSONObject,
    ): ConnectorInterfaceProvider? {
        if (!declares(manifest, setOf(PluginFacetNames.CONNECTOR, "connector_interface"), PluginCapability.CONNECTOR_INTERFACE)) return null
        return object : ConnectorInterfaceProvider {
            override suspend fun summaryCards(): List<PluginConnectorCard> {
                val src = source()
                if (!isEnabled() || src.isBlank()) return emptyList()
                val json = runtime.executeHook(manifest, src, PluginHook.ON_CONNECTOR_CARDS, baseContext()).getOrNull() ?: return emptyList()
                val arr = json.optJSONArray("cards") ?: json.optJSONArray("items") ?: json.optJSONArray("value") ?: return emptyList()
                return parseConnectorCards(arr)
            }
        }
    }

    fun automationFacet(
        manifest: PluginManifest,
        executeAction: suspend (String, Map<String, Any?>) -> PluginActionResult,
    ): AutomationProvider? {
        if (!declares(manifest, setOf(PluginFacetNames.AUTOMATION, "automation_actions"), PluginCapability.AUTOMATION_ACTIONS)) return null
        return object : AutomationProvider {
            override suspend fun executeAutomationAction(actionId: String, params: Map<String, Any?>): PluginActionResult =
                executeAction(actionId, params)
        }
    }

    fun settingsFacet(
        manifest: PluginManifest,
        base: PluginSettingsProvider?,
        executeAction: suspend (String, Map<String, Any?>) -> PluginActionResult,
    ): PluginSettingsProvider? {
        val provider = base ?: run {
            if (!declares(manifest, setOf(PluginFacetNames.SETTINGS, "settings_panel"), PluginCapability.SETTINGS_PANEL)) {
                return null
            }
            val placement = PluginSettingsTrustPolicy.enforcePlacement(manifest, PluginSettingsPlacement())
            object : PluginSettingsProvider {
                override fun placement(): PluginSettingsPlacement = placement
                override fun buildSettingsContributions(host: LauncherPluginHost): List<PluginSettingsContribution> {
                    val c = PluginSettingsContribution(
                        id = "main",
                        pluginSlug = manifest.slug,
                        placement = placement,
                        title = placement.title ?: manifest.name,
                        subtitle = placement.subtitle ?: manifest.description.ifBlank { null },
                        iconKey = placement.iconKey ?: "extension",
                        keywords = placement.keywords,
                        isCommunityPlugin = PluginSettingsTrustPolicy.isCommunity(manifest),
                        uiNodes = manifest.settingsUi,
                    )
                    return listOf(PluginSettingsTrustPolicy.enforceContribution(manifest, c))
                }
            }
        }
        return object : PluginSettingsProvider {
            override fun placement(): PluginSettingsPlacement = provider.placement()
            override fun buildSettingsContributions(host: LauncherPluginHost): List<PluginSettingsContribution> =
                provider.buildSettingsContributions(host)
            override suspend fun onAction(actionId: String, params: Map<String, Any?>): PluginActionResult =
                executeAction(actionId, params)
        }
    }

    fun inlinePreviewFacet(
        manifest: PluginManifest,
        runtime: SandboxedPluginRuntime,
        isEnabled: () -> Boolean,
        source: () -> String,
        baseContext: () -> JSONObject,
    ): InlinePreviewProvider? {
        if (!declares(manifest, setOf(PluginFacetNames.INLINE_PREVIEW), PluginCapability.INLINE_PREVIEW)) return null
        return object : InlinePreviewProvider {
            override val providerSlug: String = manifest.slug
            override fun canHandle(request: InlinePreviewRequest): Boolean =
                request.sourcePlugin.isBlank() || request.sourcePlugin.equals(manifest.slug, ignoreCase = true)

            override suspend fun resolvePreview(request: InlinePreviewRequest): InlinePreviewSpec? {
                val src = source()
                if (!isEnabled() || src.isBlank()) return null
                val ctx = mergeJsonInto(baseContext(), request.toJson().toString())
                val json = runtime.executeHook(manifest, src, PluginHook.ON_INLINE_PREVIEW_RESOLVE, ctx).getOrNull() ?: return null
                return InlinePreviewSpec.fromJson(json, defaultProviderSlug = manifest.slug)
            }
        }
    }

    fun updateSourceFacet(
        manifest: PluginManifest,
        runtime: SandboxedPluginRuntime,
        isEnabled: () -> Boolean,
        source: () -> String,
        baseContext: () -> JSONObject,
    ): UpdateSourceProvider? {
        if (!declares(manifest, setOf(PluginFacetNames.UPDATE_SOURCE), PluginCapability.UPDATE_SOURCE)) return null
        return object : UpdateSourceProvider {
            override val providerId: String = manifest.slug
            override val displayName: String = manifest.name
            override val defaultCategoryId: String = manifest.category.ifBlank { "custom" }
            override val defaultCategoryLabel: String = manifest.name

            override fun capabilities(): PluginUpdateSourceCapabilities = PluginUpdateSourceCapabilities(
                canInstall = true,
                canSkip = true,
                canCancel = true,
                supportsReleaseNotes = true,
            )

            override suspend fun checkUpdates(contextJson: String): List<String> {
                val src = source()
                if (!isEnabled() || src.isBlank()) return emptyList()
                val ctx = mergeJsonInto(baseContext(), contextJson)
                val arr = runtime.executeHook(manifest, src, PluginHook.ON_UPDATE_CHECK, ctx)
                    .getOrNull()?.optJSONArray("items") ?: return emptyList()
                return buildList { for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(it.toString()) } }
            }

            override suspend fun installUpdate(itemId: String, optionsJson: String): PluginUpdateActionResult =
                invokeUpdate(PluginHook.ON_UPDATE_INSTALL, itemId, optionsJson)

            override suspend fun skipUpdate(itemId: String): PluginUpdateActionResult =
                invokeUpdate(PluginHook.ON_UPDATE_SKIP, itemId, "{}")

            override suspend fun clearSkip(itemId: String): PluginUpdateActionResult =
                invokeUpdate(PluginHook.ON_UPDATE_CLEAR_SKIP, itemId, "{}")

            override suspend fun cancelUpdate(itemId: String): PluginUpdateActionResult =
                invokeUpdate(PluginHook.ON_UPDATE_CANCEL, itemId, "{}")

            override suspend fun fetchReleaseNotes(itemId: String): String? {
                val src = source()
                if (!isEnabled() || src.isBlank()) return null
                val ctx = baseContext().put("item_id", itemId)
                val json = runtime.executeHook(manifest, src, PluginHook.ON_UPDATE_RELEASE_NOTES, ctx).getOrNull() ?: return null
                return json.cleanStr("markdown") ?: json.cleanStr("release_notes")
            }

            private suspend fun invokeUpdate(hook: PluginHook, itemId: String, optionsJson: String): PluginUpdateActionResult {
                if (!isEnabled()) return PluginUpdateActionResult(ok = false, error = "disabled")
                val src = source()
                if (src.isBlank()) return PluginUpdateActionResult(ok = false, error = "no_script")
                val ctx = baseContext().put("item_id", itemId)
                val incOpts = runCatching { JSONObject(optionsJson) }.getOrNull()
                if (incOpts != null) {
                    val dst = ctx.optJSONObject("options") ?: JSONObject().also { ctx.put("options", it) }
                    for (k in incOpts.keys()) dst.put(k, incOpts.opt(k))
                }
                return runtime.executeHook(manifest, src, hook, ctx).fold(
                    onSuccess = {
                        PluginUpdateActionResult(
                            ok = it.optBoolean("ok", true),
                            message = it.cleanStr("message").orEmpty(),
                            error = it.cleanStr("error").orEmpty(),
                            dataJson = it.optJSONObject("data")?.toString() ?: "{}",
                        )
                    },
                    onFailure = { PluginUpdateActionResult(ok = false, error = it.message ?: "Hook execution failed") },
                )
            }
        }
    }

    private fun parseConnectorCards(arr: JSONArray): List<PluginConnectorCard> = buildList {
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.cleanStr("id") ?: continue
            add(
                PluginConnectorCard(
                    id = id,
                    title = obj.cleanStr("title") ?: id,
                    subtitle = obj.cleanStr("subtitle") ?: obj.cleanStr("summary"),
                    value = obj.cleanStr("value") ?: obj.cleanStr("status"),
                    badge = obj.cleanStr("badge"),
                    deepLink = obj.cleanStr("deep_link") ?: obj.cleanStr("deepLink"),
                    accentHex = obj.cleanStr("accent_hex"),
                ),
            )
        }
    }

    private fun parseMediaItems(arr: JSONArray, defaultLibraryId: String): List<PluginMediaItem> = buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.cleanStr("id") ?: continue
            add(
                PluginMediaItem(
                    id = id,
                    libraryId = o.cleanStr("library_id") ?: defaultLibraryId,
                    title = o.cleanStr("title") ?: id,
                    subtitle = o.cleanStr("subtitle"),
                    kind = o.cleanStr("kind") ?: "movie",
                    imageUrl = o.cleanStr("image_url") ?: o.cleanStr("imageUrl"),
                    deepLink = o.cleanStr("deep_link") ?: o.cleanStr("deepLink"),
                    previewRequest = o.optJSONObject("preview_request")?.let(InlinePreviewRequest::fromJson),
                ),
            )
        }
    }

    private fun parseAudioTracks(arr: JSONArray, slug: String): List<PluginAudioTrack> = buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.cleanStr("id") ?: continue
            add(
                PluginAudioTrack(
                    id = id,
                    title = o.cleanStr("title") ?: id,
                    artist = o.cleanStr("artist").orEmpty(),
                    album = o.cleanStr("album"),
                    durationMs = o.optLong("duration_ms", 0L),
                    artworkUrl = o.cleanStr("artwork_url") ?: o.cleanStr("artworkUrl"),
                    sourcePlugin = slug,
                ),
            )
        }
    }

    fun defaultReflexDecision(slug: String, patternId: String, approved: Boolean): String {
        val known = setOf(
            "approve_routine", "deny_routine", "snooze_loop", "mark_done", "dismiss_loop",
            "allow_next_time", "allow_source", "keep_dismissed_7d", "soft_dismiss",
            "restore_once", "reset_rule", "reject_source", "suppress_package", "confirm",
            "suppress_sender", "allow_sender", "preferred_tone", "edited_draft",
        )
        if (patternId in known) return patternId
        return when (slug) {
            "action-loop-assistant" -> if (approved) "approve_routine" else "deny_routine"
            "noise-janitor-digest" -> if (approved) "allow_source" else "soft_dismiss"
            "smart-reply-drafter" -> if (approved) "allow_sender" else "suppress_sender"
            else -> if (approved) "allow_source" else "reject_source"
        }
    }
}

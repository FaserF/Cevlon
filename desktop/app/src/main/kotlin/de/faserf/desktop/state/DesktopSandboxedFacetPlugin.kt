// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopLog
import de.faserf.plugin.AssistantJobResult
import de.faserf.plugin.AssistantTriageResult
import de.faserf.plugin.AudioSourceProvider
import de.faserf.plugin.AutomationProvider
import de.faserf.plugin.ConnectorInterfaceProvider
import de.faserf.plugin.InlinePreviewProvider
import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.MediaCatalogProvider
import de.faserf.plugin.NotificationAssistantProvider
import de.faserf.plugin.NotificationSourceOpResult
import de.faserf.plugin.NotificationSourceProvider
import de.faserf.plugin.PluginActionResult
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginHook
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginNotificationSourceCapabilities
import de.faserf.plugin.PluginSearchHit
import de.faserf.plugin.PluginSettingsProvider
import de.faserf.plugin.PluginShelf
import de.faserf.plugin.SandboxedLauncherPlugin
import de.faserf.plugin.SandboxedPluginRuntime
import de.faserf.plugin.SmartHomeInterfaceProvider
import de.faserf.plugin.UpdateSourceProvider
import de.faserf.plugin.VirtualAppContribution
import org.json.JSONArray
import org.json.JSONObject

/**
 * Desktop full-facet adapter wrapping [SandboxedLauncherPlugin] with [PluginConfigStore] gating,
 * resolved option context injection, and notification facet bindings (`notification_assistant`
 * and `notification_source`) for all 18 bundled `plugins/` JS modules and dynamic plugins.
 */
class DesktopSandboxedFacetPlugin(
    override val manifest: PluginManifest,
    private val configStore: PluginConfigStore,
    private val sourceProvider: () -> String?,
    private val runtime: SandboxedPluginRuntime = SandboxedPluginRuntime(),
    private val activeStatusMessage: String = "Active",
) : LauncherPlugin {

    private fun currentSource(): String = sourceProvider().orEmpty()
    private fun delegate(): SandboxedLauncherPlugin = SandboxedLauncherPlugin(manifest, currentSource(), runtime)
    private fun isEnabled(): Boolean = configStore.load(manifest).enabled

    private fun declaresFacet(facetName: String): Boolean =
        DesktopSandboxedCoreFacetSupport.declares(manifest, setOf(facetName.lowercase()))

    private fun baseContext(): JSONObject = JSONObject().apply {
        val cfg = configStore.load(manifest)
        put("slug", manifest.slug)
        put("version", manifest.version)
        put("enabled", cfg.enabled)
        put("options", JSONObject().apply {
            DesktopTypedPluginOptions.fromStore(manifest, configStore).toTypedMap().forEach { (k, v) ->
                put(k, when (v) {
                    is Iterable<*> -> JSONArray(v.toList())
                    null -> JSONObject.NULL
                    else -> v
                })
            }
            put("enabled", cfg.enabled)
        })
    }

    override suspend fun checkHealth(): PluginHealthReport {
        if (!isEnabled()) return PluginHealthReport(manifest.slug, PluginHealthStatus.DISABLED, "Disabled")
        val source = currentSource()
        if (source.isBlank()) return PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY, activeStatusMessage)
        return runtime.executeHook(manifest, source, PluginHook.ON_SETTINGS_CHANGED, baseContext()).fold(
            onSuccess = { json ->
                val status = when (json.optString("status").lowercase()) {
                    "degraded" -> PluginHealthStatus.DEGRADED
                    "unavailable", "error" -> PluginHealthStatus.UNAVAILABLE
                    "disabled" -> PluginHealthStatus.DISABLED
                    else -> PluginHealthStatus.HEALTHY
                }
                PluginHealthReport(
                    slug = manifest.slug,
                    status = status,
                    message = json.optString("message").ifBlank { activeStatusMessage },
                )
            },
            onFailure = { err ->
                DesktopLog.w(TAG, err) { "healthCheck hook failed for '${manifest.slug}'" }
                PluginHealthReport(manifest.slug, PluginHealthStatus.DEGRADED, err.message ?: "Hook error")
            },
        )
    }

    override suspend fun homeShelves(): List<PluginShelf> {
        val source = currentSource()
        if (!isEnabled() || source.isBlank()) return emptyList()
        return runtime.executeHook(manifest, source, PluginHook.ON_HOME_SHELVES, baseContext())
            .map { DesktopSandboxedCoreFacetSupport.parseShelves(manifest.slug, it) }
            .getOrDefault(emptyList())
    }

    override suspend fun search(query: String): List<PluginSearchHit> {
        val source = currentSource()
        if (!isEnabled() || source.isBlank() || query.isBlank()) return emptyList()
        val ctx = baseContext().put("query", query)
        return runtime.executeHook(manifest, source, PluginHook.ON_SEARCH, ctx)
            .map { json ->
                val arr = json.optJSONArray("hits") ?: json.optJSONArray("value") ?: json.optJSONArray("items")
                    ?: return@map emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val title = obj.optString("title").trim().ifEmpty { continue }
                        add(
                            PluginSearchHit(
                                id = obj.optString("id").ifBlank { "${manifest.slug}_hit_$i" },
                                pluginSlug = manifest.slug,
                                title = title,
                                subtitle = obj.optString("subtitle").ifBlank { obj.optString("description") }.ifBlank { null },
                                deepLink = obj.optString("deepLink").ifBlank { obj.optString("deep_link") }.ifBlank { obj.optString("path") }.ifBlank { null },
                                kind = obj.optString("kind").ifBlank { obj.optString("type").ifBlank { "item" } },
                                score = obj.optDouble("score", 0.5),
                            ),
                        )
                    }
                }
            }
            .getOrDefault(emptyList())
    }

    override suspend fun executeAction(actionId: String, params: Map<String, Any?>): PluginActionResult {
        if (!isEnabled()) return PluginActionResult(success = false, message = "Plugin '${manifest.name}' is disabled.")
        val source = currentSource()
        if (source.isBlank()) return PluginActionResult(success = false, message = "Plugin '${manifest.name}' has no script.")
        val paramsJson = JSONObject().apply { params.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } }
        val ctx = baseContext().put("actionId", actionId).put("params", paramsJson)
        return runtime.executeHook(manifest, source, PluginHook.ON_ACTION, ctx).fold(
            onSuccess = { json ->
                val data = buildMap<String, Any?> {
                    json.optJSONObject("data")?.let { d -> for (k in d.keys()) put(k, d.opt(k)) }
                }
                val ok = if (json.has("success")) json.optBoolean("success", true) else json.optBoolean("ok", true)
                PluginActionResult(
                    success = ok,
                    message = json.optString("message").ifBlank { json.optString("error").ifBlank { "Executed '$actionId'" } },
                    data = data,
                    deepLink = json.optString("deepLink").ifBlank { json.optString("deep_link") }.ifBlank { null },
                )
            },
            onFailure = { err -> PluginActionResult(success = false, message = err.message ?: "Action failed") },
        )
    }

    override fun virtualAppFacet(): VirtualAppContribution? =
        DesktopSandboxedCoreFacetSupport.virtualAppFacet(manifest, runtime, ::isEnabled, ::currentSource, ::baseContext)

    override fun mediaCatalogFacet(): MediaCatalogProvider? =
        DesktopSandboxedCoreFacetSupport.mediaCatalogFacet(manifest, runtime, ::isEnabled, ::currentSource, ::baseContext)

    override fun audioSourceFacet(): AudioSourceProvider? =
        DesktopSandboxedCoreFacetSupport.audioSourceFacet(manifest, runtime, ::isEnabled, ::currentSource, ::baseContext)

    override fun smartHomeFacet(): SmartHomeInterfaceProvider? =
        DesktopSandboxedCoreFacetSupport.smartHomeFacet(manifest, runtime, ::isEnabled, ::currentSource, ::baseContext)

    override fun connectorFacet(): ConnectorInterfaceProvider? =
        DesktopSandboxedCoreFacetSupport.connectorFacet(manifest, runtime, ::isEnabled, ::currentSource, ::baseContext)

    override fun automationFacet(): AutomationProvider? =
        DesktopSandboxedCoreFacetSupport.automationFacet(manifest, ::executeAction)

    override fun settingsFacet(): PluginSettingsProvider? =
        DesktopSandboxedCoreFacetSupport.settingsFacet(manifest, delegate().settingsFacet(), ::executeAction)

    override fun inlinePreviewFacet(): InlinePreviewProvider? =
        DesktopSandboxedCoreFacetSupport.inlinePreviewFacet(manifest, runtime, ::isEnabled, ::currentSource, ::baseContext)

    override fun updateSourceFacet(): UpdateSourceProvider? =
        DesktopSandboxedCoreFacetSupport.updateSourceFacet(manifest, runtime, ::isEnabled, ::currentSource, ::baseContext)

    override fun notificationAssistantFacet(): NotificationAssistantProvider? {
        if (!declaresFacet(FACET_NOTIFICATION_ASSISTANT)) return null
        return object : NotificationAssistantProvider {
            override val providerId: String = manifest.slug
            override val displayName: String = manifest.name

            override suspend fun triageNotification(payloadJson: String): AssistantTriageResult? {
                val source = currentSource()
                if (!isEnabled() || source.isBlank()) return null
                val ctx = DesktopSandboxedCoreFacetSupport.mergeJsonInto(baseContext(), payloadJson)
                val json = runtime.executeHook(manifest, source, PluginHook.ON_NOTIFICATION_TRIAGE, ctx)
                    .getOrNull() ?: return null
                val liveUpdate = json.optJSONObject("live_update")
                val firstDraft = json.optJSONArray("drafts")?.optJSONObject(0)
                val firstLoop = json.optJSONArray("loops")?.optJSONObject(0)
                val action = json.optString("action").ifBlank { "keep" }
                return AssistantTriageResult(
                    pluginId = manifest.slug,
                    recommendedAction = action,
                    priorityScore = json.optDouble("confidence", json.optDouble("priority_score", 0.5)),
                    extractedOtp = json.optString("otp").ifBlank { json.optString("otp_code") },
                    trackingNumber = json.optString("tracking_number")
                        .ifBlank { liveUpdate?.optString("tracking_id").orEmpty() }
                        .ifBlank { liveUpdate?.optString("flight_number").orEmpty() },
                    draftReply = json.optString("draft_reply")
                        .ifBlank { firstDraft?.optString("text").orEmpty() },
                    draftConfidence = json.optDouble(
                        "draft_confidence",
                        if (firstDraft != null) json.optDouble("confidence", 0.0) else 0.0,
                    ),
                    reflexQuestion = json.optString("reflex_question")
                        .ifBlank { json.optString("reflex_prompt_label") },
                    reflexPatternId = json.optString("pattern_id")
                        .ifBlank { json.optString("bucket") },
                    proposedJobAction = json.optJSONObject("routine_suggestion")?.optString("routine_id").orEmpty(),
                    reason = json.optString("reason")
                        .ifBlank { firstLoop?.optString("summary").orEmpty() },
                )
            }

            override suspend fun executeAssistantJob(jobId: String, paramsJson: String): AssistantJobResult {
                if (!isEnabled()) return AssistantJobResult(ok = false, summary = "disabled")
                val source = currentSource()
                if (source.isBlank()) return AssistantJobResult(ok = false, summary = "no_script")
                val ctx = DesktopSandboxedCoreFacetSupport.mergeJsonInto(baseContext(), paramsJson).put("job_id", jobId).put("kind", jobId)
                return runtime.executeHook(manifest, source, PluginHook.ON_ASSISTANT_JOB, ctx).fold(
                    onSuccess = { json ->
                        AssistantJobResult(
                            ok = json.optBoolean("ok", true),
                            summary = json.optString("summary").ifBlank { json.optString("error") },
                            auditEntry = json.optString("audit_entry"),
                            undoPayload = json.optJSONObject("undo_payload")?.toString().orEmpty(),
                        )
                    },
                    onFailure = { err -> AssistantJobResult(ok = false, summary = err.message ?: "hook_error") },
                )
            }

            override suspend fun onReflexFeedback(patternId: String, approved: Boolean) {
                val source = currentSource()
                if (!isEnabled() || source.isBlank()) return
                val decision = DesktopSandboxedCoreFacetSupport.defaultReflexDecision(manifest.slug, patternId, approved)
                val ctx = baseContext().put("pattern_id", patternId).put("approved", approved).put("decision", decision)
                runtime.executeHook(manifest, source, PluginHook.ON_REFLEX_FEEDBACK, ctx)
            }
        }
    }

    override fun notificationSourceFacet(): NotificationSourceProvider? {
        if (!declaresFacet(FACET_NOTIFICATION_SOURCE)) return null
        return object : NotificationSourceProvider {
            override val sourcePluginId: String = manifest.slug
            override val displayName: String = manifest.name

            override fun capabilities(): PluginNotificationSourceCapabilities = PluginNotificationSourceCapabilities(
                accessMode = "full_access",
                canDismissRemote = true,
                canInlineReply = manifest.slug == "source-android-os" || manifest.slug == "source-redroid",
                canExecuteActions = true,
                canMarkRead = true,
                canConfigure = true,
            )

            override suspend fun pollNotifications(userContextJson: String): List<String> {
                val source = currentSource()
                if (!isEnabled() || source.isBlank()) return emptyList()
                val ctx = DesktopSandboxedCoreFacetSupport.mergeJsonInto(baseContext(), userContextJson)
                val json = runtime.executeHook(manifest, source, PluginHook.ON_NOTIFICATION_SOURCE_POLL, ctx)
                    .getOrNull() ?: return emptyList()
                val arr = json.optJSONArray("items") ?: return emptyList()
                return buildList { for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(it.toString()) } }
            }

            override suspend fun dismissRemote(notificationId: String, osKey: String): NotificationSourceOpResult {
                if (!isEnabled() || currentSource().isBlank()) return NotificationSourceOpResult(ok = false, error = "disabled")
                val ctx = baseContext().put("id", notificationId).put("os_key", osKey).put("notification_id", notificationId)
                return invokeSourceOp(PluginHook.ON_NOTIFICATION_SOURCE_DISMISS, ctx)
            }

            override suspend fun executeRemoteAction(
                notificationId: String,
                actionId: String,
                paramsJson: String,
            ): NotificationSourceOpResult {
                if (!isEnabled() || currentSource().isBlank()) return NotificationSourceOpResult(ok = false, error = "disabled")
                val ctx = DesktopSandboxedCoreFacetSupport.mergeJsonInto(baseContext(), paramsJson)
                    .put("item_id", notificationId).put("notification_id", notificationId).put("action_id", actionId)
                return invokeSourceOp(PluginHook.ON_NOTIFICATION_SOURCE_ACT, ctx)
            }

            private suspend fun invokeSourceOp(hook: PluginHook, ctx: JSONObject): NotificationSourceOpResult =
                runtime.executeHook(manifest, currentSource(), hook, ctx).fold(
                    onSuccess = { json ->
                        NotificationSourceOpResult(
                            ok = json.optBoolean("ok", true),
                            error = json.optString("error"),
                            detail = json.toString(),
                        )
                    },
                    onFailure = { err -> NotificationSourceOpResult(ok = false, error = err.message ?: "hook_error") },
                )
        }
    }

    companion object {
        private const val TAG = "DesktopSandboxedFacet"
        const val FACET_NOTIFICATION_ASSISTANT = "notification_assistant"
        const val FACET_NOTIFICATION_SOURCE = "notification_source"
    }
}

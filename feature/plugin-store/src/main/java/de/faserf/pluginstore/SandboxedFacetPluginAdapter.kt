// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.pluginstore

import de.faserf.common.FaserfLogger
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
 * Full-facet adapter wrapping [SandboxedLauncherPlugin] with [PluginConfigStore] gating,
 * resolved option context injection, and notification facet bindings (`notification_assistant`
 * and `notification_source`) so all 18 bundled `plugins/` JS modules execute runtime hooks.
 */
class SandboxedFacetPluginAdapter(
    override val manifest: PluginManifest,
    private val configStore: PluginConfigStore,
    private val source: String,
    private val runtime: SandboxedPluginRuntime = SandboxedPluginRuntime(),
) : LauncherPlugin {

    private val delegate = SandboxedLauncherPlugin(manifest, source, runtime)

    private fun isEnabled(): Boolean = configStore.load(manifest).enabled

    private fun declaresFacet(facetName: String): Boolean =
        SandboxedCoreFacetSupport.declares(manifest, setOf(facetName.lowercase()))

    private fun baseContext(): JSONObject = JSONObject().apply {
        val cfg = configStore.load(manifest)
        put("slug", manifest.slug)
        put("version", manifest.version)
        put("enabled", cfg.enabled)
        put("options", JSONObject().apply {
            TypedPluginOptions.fromStore(manifest, configStore).toTypedMap().forEach { (k, v) ->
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
        if (!isEnabled()) {
            return PluginHealthReport(manifest.slug, PluginHealthStatus.DISABLED, "Disabled by user")
        }
        if (source.isBlank()) {
            return PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY, "Declarative plugin ready")
        }
        val result = runtime.executeHook(manifest, source, PluginHook.ON_SETTINGS_CHANGED, baseContext())
        return result.fold(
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
                    message = json.optString("message").ifBlank { "Sandboxed plugin healthy" },
                )
            },
            onFailure = { err ->
                FaserfLogger.w(TAG, "healthCheck hook failed for '${manifest.slug}'", err)
                PluginHealthReport(manifest.slug, PluginHealthStatus.DEGRADED, err.message ?: "Hook error")
            },
        )
    }

    override suspend fun homeShelves(): List<PluginShelf> {
        if (!isEnabled() || source.isBlank()) return emptyList()
        return runtime.executeHook(manifest, source, PluginHook.ON_HOME_SHELVES, baseContext())
            .onFailure { err -> FaserfLogger.w(TAG, "homeShelves hook failed for '${manifest.slug}'", err) }
            .map { PluginStoreRemoteAndAi.parseShelves(manifest.slug, it) }
            .getOrDefault(emptyList())
    }

    override suspend fun search(query: String): List<PluginSearchHit> {
        if (!isEnabled() || source.isBlank() || query.isBlank()) return emptyList()
        val ctx = baseContext().put("query", query)
        return runtime.executeHook(manifest, source, PluginHook.ON_SEARCH, ctx)
            .onFailure { err -> FaserfLogger.w(TAG, "search hook failed for '${manifest.slug}'", err) }
            .map { PluginStoreRemoteAndAi.parseSearchHits(manifest.slug, it) }
            .getOrDefault(emptyList())
    }

    override suspend fun executeAction(actionId: String, params: Map<String, Any?>): PluginActionResult {
        if (!isEnabled()) {
            return PluginActionResult(success = false, message = "Plugin '${manifest.name}' is disabled.")
        }
        if (source.isBlank()) {
            return PluginActionResult(success = false, message = "Plugin '${manifest.name}' defines no script.")
        }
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
            onFailure = { err ->
                FaserfLogger.w(TAG, "executeAction '$actionId' failed for '${manifest.slug}'", err)
                PluginActionResult(success = false, message = err.message ?: "Sandbox action failed")
            },
        )
    }

    override fun virtualAppFacet(): VirtualAppContribution? =
        SandboxedCoreFacetSupport.virtualAppFacet(manifest, runtime, ::isEnabled, { source }, ::baseContext)

    override fun mediaCatalogFacet(): MediaCatalogProvider? =
        SandboxedCoreFacetSupport.mediaCatalogFacet(manifest, runtime, ::isEnabled, { source }, ::baseContext)

    override fun audioSourceFacet(): AudioSourceProvider? =
        SandboxedCoreFacetSupport.audioSourceFacet(manifest, runtime, ::isEnabled, { source }, ::baseContext)

    override fun smartHomeFacet(): SmartHomeInterfaceProvider? =
        SandboxedCoreFacetSupport.smartHomeFacet(manifest, runtime, ::isEnabled, { source }, ::baseContext)

    override fun connectorFacet(): ConnectorInterfaceProvider? =
        SandboxedCoreFacetSupport.connectorFacet(manifest, runtime, ::isEnabled, { source }, ::baseContext)

    override fun automationFacet(): AutomationProvider? =
        SandboxedCoreFacetSupport.automationFacet(manifest, ::executeAction)

    override fun settingsFacet(): PluginSettingsProvider? =
        SandboxedCoreFacetSupport.settingsFacet(manifest, delegate.settingsFacet(), ::executeAction)

    override fun inlinePreviewFacet(): InlinePreviewProvider? =
        SandboxedCoreFacetSupport.inlinePreviewFacet(manifest, runtime, ::isEnabled, { source }, ::baseContext)

    override fun updateSourceFacet(): UpdateSourceProvider? =
        SandboxedCoreFacetSupport.updateSourceFacet(manifest, runtime, ::isEnabled, { source }, ::baseContext)

    override fun notificationAssistantFacet(): NotificationAssistantProvider? {
        if (!declaresFacet(FACET_NOTIFICATION_ASSISTANT)) return null
        return object : NotificationAssistantProvider {
            override val providerId: String = manifest.slug
            override val displayName: String = manifest.name

            override suspend fun triageNotification(payloadJson: String): AssistantTriageResult? {
                if (!isEnabled() || source.isBlank()) return null
                val ctx = SandboxedCoreFacetSupport.mergeJsonInto(baseContext(), payloadJson)
                val json = runtime.executeHook(manifest, source, PluginHook.ON_NOTIFICATION_TRIAGE, ctx)
                    .onFailure { err -> FaserfLogger.w(TAG, "triage hook failed for '${manifest.slug}'", err) }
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
                if (source.isBlank()) return AssistantJobResult(ok = false, summary = "no_script")
                val ctx = SandboxedCoreFacetSupport.mergeJsonInto(baseContext(), paramsJson).put("job_id", jobId).put("kind", jobId)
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
                if (!isEnabled() || source.isBlank()) return
                val decision = SandboxedCoreFacetSupport.defaultReflexDecision(manifest.slug, patternId, approved)
                val ctx = baseContext().put("pattern_id", patternId).put("approved", approved).put("decision", decision)
                runtime.executeHook(manifest, source, PluginHook.ON_REFLEX_FEEDBACK, ctx)
                    .onFailure { err -> FaserfLogger.w(TAG, "reflex feedback failed for '${manifest.slug}'", err) }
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
                if (!isEnabled() || source.isBlank()) return emptyList()
                val ctx = SandboxedCoreFacetSupport.mergeJsonInto(baseContext(), userContextJson)
                val json = runtime.executeHook(manifest, source, PluginHook.ON_NOTIFICATION_SOURCE_POLL, ctx)
                    .onFailure { err -> FaserfLogger.w(TAG, "poll hook failed for '${manifest.slug}'", err) }
                    .getOrNull() ?: return emptyList()
                val arr = json.optJSONArray("items") ?: return emptyList()
                return buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { add(it.toString()) }
                    }
                }
            }

            override suspend fun dismissRemote(notificationId: String, osKey: String): NotificationSourceOpResult {
                if (!isEnabled() || source.isBlank()) return NotificationSourceOpResult(ok = false, error = "disabled")
                val ctx = baseContext().put("id", notificationId).put("os_key", osKey).put("notification_id", notificationId)
                return invokeSourceOp(PluginHook.ON_NOTIFICATION_SOURCE_DISMISS, ctx)
            }

            override suspend fun executeRemoteAction(
                notificationId: String,
                actionId: String,
                paramsJson: String,
            ): NotificationSourceOpResult {
                if (!isEnabled() || source.isBlank()) return NotificationSourceOpResult(ok = false, error = "disabled")
                val ctx = SandboxedCoreFacetSupport.mergeJsonInto(baseContext(), paramsJson)
                    .put("item_id", notificationId)
                    .put("notification_id", notificationId)
                    .put("action_id", actionId)
                return invokeSourceOp(PluginHook.ON_NOTIFICATION_SOURCE_ACT, ctx)
            }

            private suspend fun invokeSourceOp(hook: PluginHook, ctx: JSONObject): NotificationSourceOpResult =
                runtime.executeHook(manifest, source, hook, ctx).fold(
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
        private const val TAG = "SandboxedFacetAdapter"
        const val FACET_NOTIFICATION_ASSISTANT = "notification_assistant"
        const val FACET_NOTIFICATION_SOURCE = "notification_source"
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopLog
import de.faserf.plugin.AssistantJobResult
import de.faserf.plugin.AssistantTriageResult
import de.faserf.plugin.AudioSourceProvider
import de.faserf.plugin.AutomationProvider
import de.faserf.plugin.ConnectorInterfaceProvider
import de.faserf.plugin.InlinePreviewProvider
import de.faserf.plugin.MediaCatalogProvider
import de.faserf.plugin.NotificationAssistantProvider
import de.faserf.plugin.NotificationSourceOpResult
import de.faserf.plugin.NotificationSourceProvider
import de.faserf.plugin.PluginActionResult
import de.faserf.plugin.PluginCapability
import de.faserf.plugin.PluginConnectorCard
import de.faserf.plugin.PluginFacetNames
import de.faserf.plugin.PluginHook
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginNotificationSourceCapabilities
import de.faserf.plugin.PluginSettingsProvider
import de.faserf.plugin.RhinoPluginSandbox
import de.faserf.plugin.SandboxedLauncherPlugin
import de.faserf.plugin.SandboxedPluginRuntime
import de.faserf.plugin.SmartHomeInterfaceProvider
import de.faserf.plugin.UpdateSourceProvider
import de.faserf.plugin.VirtualAppContribution
import org.json.JSONObject

/**
 * Lazy Desktop facet binder exposing all 9 [SandboxedLauncherPlugin] facets plus
 * notification assistant and notification source facets for JS-backed plugins.
 */
internal class DesktopPluginFacetBinder(
    private val manifest: PluginManifest,
    private val sandbox: SandboxedPluginRuntime,
    private val isEnabled: () -> Boolean,
    private val sourceProvider: () -> String?,
    private val contextProvider: () -> JSONObject,
    private val actionExecutor: suspend (String, Map<String, Any?>) -> PluginActionResult,
    private val rhinoSandbox: RhinoPluginSandbox = RhinoPluginSandbox(),
) {
    private fun delegate(): SandboxedLauncherPlugin? {
        if (!isEnabled()) return null
        val source = sourceProvider()?.takeIf { it.isNotBlank() } ?: return null
        return SandboxedLauncherPlugin(manifest, source, sandbox)
    }

    private fun declaresFacet(facetName: String, capability: PluginCapability? = null): Boolean =
        manifest.facets.any { it.equals(facetName, ignoreCase = true) } ||
            (capability != null && capability in manifest.capabilities)

    private fun invokeTwoArg(source: String, primary: String, firstArg: JSONObject, fallback: String): Result<JSONObject> = runCatching {
        SandboxedPluginRuntime.validateSource(source)
        rhinoSandbox.invokeFunction(
            manifest = manifest,
            source = source,
            functionName = primary,
            args = listOf(firstArg, contextProvider()),
            storage = sandbox.storageFor(manifest.slug),
            fallbackNames = listOf(fallback),
        ).getOrThrow()
    }

    fun virtualAppFacet(): VirtualAppContribution? = delegate()?.virtualAppFacet()
    fun mediaCatalogFacet(): MediaCatalogProvider? = delegate()?.mediaCatalogFacet()
    fun audioSourceFacet(): AudioSourceProvider? = delegate()?.audioSourceFacet()
    fun smartHomeFacet(): SmartHomeInterfaceProvider? = delegate()?.smartHomeFacet()
    fun automationFacet(): AutomationProvider? {
        if (!isEnabled() || sourceProvider().isNullOrBlank()) return null
        if (!declaresFacet(PluginFacetNames.AUTOMATION, PluginCapability.AUTOMATION_ACTIONS)) return null
        return object : AutomationProvider {
            override suspend fun executeAutomationAction(
                actionId: String,
                params: Map<String, Any?>,
            ): PluginActionResult = actionExecutor(actionId, params)
        }
    }

    fun settingsFacet(): PluginSettingsProvider? {
        val base = SandboxedLauncherPlugin(manifest, sourceProvider().orEmpty(), sandbox).settingsFacet() ?: return null
        return object : PluginSettingsProvider by base {
            override suspend fun onAction(actionId: String, params: Map<String, Any?>): PluginActionResult =
                actionExecutor(actionId, params)
        }
    }
    fun inlinePreviewFacet(): InlinePreviewProvider? = delegate()?.inlinePreviewFacet()
    fun updateSourceFacet(): UpdateSourceProvider? = delegate()?.updateSourceFacet()

    fun connectorFacet(
        searchHandler: (suspend (String) -> List<de.faserf.plugin.PluginSearchHit>)? = null,
    ): ConnectorInterfaceProvider? {
        if (!isEnabled()) return null
        val source = sourceProvider()?.takeIf { it.isNotBlank() } ?: return null
        if (!declaresFacet(PluginFacetNames.CONNECTOR, PluginCapability.CONNECTOR_INTERFACE)) return null
        return object : ConnectorInterfaceProvider {
            override suspend fun summaryCards(): List<PluginConnectorCard> {
                val json = sandbox.executeHook(
                    manifest,
                    source,
                    PluginHook.ON_CONNECTOR_CARDS,
                    contextProvider(),
                ).getOrNull() ?: return emptyList()
                val arr = json.optJSONArray("cards") ?: json.optJSONArray("items") ?: return emptyList()
                return buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id").trim().ifEmpty { continue }
                        add(
                            PluginConnectorCard(
                                id = id,
                                title = obj.optString("title").trim().ifEmpty { id },
                                subtitle = obj.optString("subtitle").ifBlank { obj.optString("summary") }.ifBlank { null },
                                value = obj.optString("value").ifBlank { obj.optString("status") }.ifBlank { null },
                                badge = obj.optString("badge").ifBlank { obj.optString("status") }.ifBlank { null },
                                deepLink = obj.optString("deep_link").ifBlank { obj.optString("deepLink") }.ifBlank { null },
                                accentHex = obj.optString("accent_hex").ifBlank { null },
                            ),
                        )
                    }
                }
            }

            override suspend fun connectorSearch(query: String): List<de.faserf.plugin.PluginSearchHit> =
                searchHandler?.invoke(query) ?: emptyList()
        }
    }

    fun notificationAssistantFacet(): NotificationAssistantProvider? {
        if (!isEnabled()) return null
        val source = sourceProvider()?.takeIf { it.isNotBlank() } ?: return null
        if (!declaresFacet(PluginFacetNames.NOTIFICATION_ASSISTANT)) return null
        return object : NotificationAssistantProvider {
            override val providerId: String = manifest.slug
            override val displayName: String = manifest.name

            override suspend fun triageNotification(payloadJson: String): AssistantTriageResult? {
                val payload = runCatching { JSONObject(payloadJson) }.getOrDefault(JSONObject())
                val out = sandbox.executeHook(manifest, source, PluginHook.ON_NOTIFICATION_TRIAGE, mergeContext(payload))
                    .getOrNull() ?: return null
                val extracted = out.optJSONObject("extracted")
                val routine = out.optJSONObject("routine_suggestion")
                val drafts = out.optJSONArray("drafts")
                val firstDraft = drafts?.optJSONObject(0)?.optString("text").orEmpty()
                    .ifBlank { drafts?.optString(0).orEmpty() }
                return AssistantTriageResult(
                    pluginId = manifest.slug,
                    recommendedAction = out.optString("recommended_action").ifBlank { out.optString("action") }.ifBlank { "keep" },
                    priorityScore = out.optDouble("priority_score", out.optDouble("confidence", 0.5)),
                    extractedOtp = out.optString("extracted_otp")
                        .ifBlank { out.optString("otp_code") }
                        .ifBlank { out.optString("otp") }
                        .ifBlank { extracted?.optString("otp_code").orEmpty() },
                    trackingNumber = out.optString("tracking_number")
                        .ifBlank { extracted?.optString("tracking_number").orEmpty() },
                    draftReply = out.optString("draft_reply")
                        .ifBlank { out.optString("draft") }
                        .ifBlank { firstDraft },
                    draftConfidence = out.optDouble("draft_confidence", out.optDouble("confidence", 0.0)),
                    reflexQuestion = out.optString("reflex_question").ifBlank { out.optString("question") },
                    reflexPatternId = out.optString("reflex_pattern_id").ifBlank { out.optString("pattern_id") },
                    proposedJobAction = out.optString("proposed_job_action")
                        .ifBlank { routine?.optString("routine_id").orEmpty() },
                    reason = out.optString("reason"),
                )
            }

            override suspend fun executeAssistantJob(jobId: String, paramsJson: String): AssistantJobResult {
                val job = runCatching { JSONObject(paramsJson) }.getOrDefault(JSONObject()).apply {
                    if (!has("kind")) put("kind", jobId)
                    if (!has("job_id")) put("job_id", jobId)
                }
                return invokeTwoArg(source, "onAssistantJob", job, "runAssistantJob").fold(
                    onSuccess = { out ->
                        AssistantJobResult(
                            ok = out.optBoolean("ok", out.optBoolean("success", true)),
                            summary = out.optString("summary").ifBlank { out.optString("message") }.ifBlank { out.optString("error") },
                            auditEntry = out.optString("audit_entry"),
                            undoPayload = out.optString("undo_payload"),
                        )
                    },
                    onFailure = { err -> AssistantJobResult(ok = false, summary = err.message ?: "Assistant job failed") },
                )
            }

            override suspend fun onReflexFeedback(patternId: String, approved: Boolean) {
                val decision = when (source.manifest.slug) {
                    "noise-janitor-digest" -> if (approved) "allow_next_time" else "keep_dismissed_7d"
                    "otp-parcel-extractor" -> if (approved) "confirm" else "reject_source"
                    "smart-reply-drafter" -> if (approved) "allow_next_time" else "reject_source"
                    else -> if (approved) "approve_routine" else "deny_routine"
                }
                val feedback = JSONObject()
                    .put("pattern_id", patternId)
                    .put("approved", approved)
                    .put("decision", decision)
                invokeTwoArg(source, "onReflexFeedback", feedback, "reflexFeedback")
                    .onFailure { err -> DesktopLog.w("DesktopPluginFacetBinder", err) { "onReflexFeedback failed for ${source.manifest.slug}" } }
            }
        }
    }

    fun notificationSourceFacet(): NotificationSourceProvider? {
        if (!isEnabled()) return null
        val source = sourceProvider()?.takeIf { it.isNotBlank() } ?: return null
        if (!declaresFacet("notification_source")) return null
        return object : NotificationSourceProvider {
            override val sourcePluginId: String = manifest.slug
            override val displayName: String = manifest.name

            override fun capabilities(): PluginNotificationSourceCapabilities =
                PluginNotificationSourceCapabilities(accessMode = "full_access")

            override suspend fun pollNotifications(userContextJson: String): List<String> {
                val userCtx = runCatching { JSONObject(userContextJson) }.getOrDefault(JSONObject())
                val out = sandbox.executeHook(manifest, source, PluginHook.ON_NOTIFICATION_SOURCE_POLL, mergeContext(userCtx))
                    .getOrNull() ?: return emptyList()
                val arr = out.optJSONArray("items") ?: return emptyList()
                return buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { add(it.toString()) }
                    }
                }
            }

            override suspend fun dismissRemote(notificationId: String, osKey: String): NotificationSourceOpResult {
                val item = JSONObject().put("id", notificationId).put("notification_id", notificationId).put("os_key", osKey.ifBlank { notificationId })
                return invokeTwoArg(source, "onNotificationSourceDismiss", item, "dismissRemote").toOpResult()
            }

            override suspend fun executeRemoteAction(
                notificationId: String,
                actionId: String,
                paramsJson: String,
            ): NotificationSourceOpResult {
                val action = runCatching { JSONObject(paramsJson) }.getOrDefault(JSONObject()).apply {
                    put("item_id", notificationId)
                    put("notification_id", notificationId)
                    put("action_id", actionId)
                }
                return invokeTwoArg(source, "onNotificationSourceAct", action, "executeRemoteAction").toOpResult()
            }
        }
    }

    private fun mergeContext(extra: JSONObject): JSONObject {
        val base = contextProvider()
        for (key in extra.keys()) {
            base.put(key, extra.opt(key))
        }
        return base
    }

    private fun Result<JSONObject>.toOpResult(): NotificationSourceOpResult = fold(
        onSuccess = { out ->
            NotificationSourceOpResult(
                ok = out.optBoolean("ok", out.optBoolean("success", true)),
                error = out.optString("error"),
                detail = out.optString("detail").ifBlank { out.optString("message") },
            )
        },
        onFailure = { err -> NotificationSourceOpResult(ok = false, error = err.message ?: "Source hook failed") },
    )
}

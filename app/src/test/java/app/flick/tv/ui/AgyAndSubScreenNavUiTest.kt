// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import de.faserf.agy.model.AgyChatSession
import de.faserf.agy.model.AgyExecutionMode
import de.faserf.agy.model.AgyRelayFallback
import de.faserf.antigravity.ui.AgySessionsAndChatPane
import de.faserf.plugin.PluginOptionSpec
import de.faserf.plugin.PluginOptionType
import de.faserf.plugin.PluginYamlParser
import de.faserf.plugin.StoredPluginConfig
import de.faserf.pluginstore.PluginCardItem
import de.faserf.pluginstore.PluginConfigForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AgyAndSubScreenNavUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w1280dp-h720dp")
    fun agySessionsPaneRendersModesAndRelayFallbackOnTvAndFormatsPromptSafely() {
        var selectedMode: AgyExecutionMode? = null
        var selectedRelay: AgyRelayFallback? = null
        val sessions = listOf(AgyChatSession(id = "s-1", title = "Audit UI", project = "smarthome-launcher", status = "idle"))

        composeRule.setContent {
            MaterialTheme {
                AgySessionsAndChatPane(
                    sessions = sessions,
                    projects = emptyList(),
                    selectedProject = "",
                    autoRouteNewTasks = false,
                    executionMode = AgyExecutionMode.STANDARD,
                    relayFallback = AgyRelayFallback.OFF,
                    activeSessionId = "s-1",
                    activeNodeName = "Dell",
                    isNodeWorking = false,
                    smartActions = emptyList(),
                    messages = emptyList(),
                    entryId = "entry-1",
                    isTv = true,
                    isSending = false,
                    lang = "en",
                    onSelectSession = {},
                    onNewSession = {},
                    onSelectProject = {},
                    onToggleAutoRoute = {},
                    onSelectExecutionMode = { selectedMode = it },
                    onSelectRelayFallback = { selectedRelay = it },
                    onSmartAction = {},
                    onSendPrompt = {},
                    onSessionAction = { _, _ -> },
                    onOpenHaWebUi = {},
                    haBaseUrl = "http://localhost:8123",
                )
            }
        }

        composeRule.onNodeWithText("Suite Plan").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("Omniroute").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(AgyExecutionMode.SUITE_PLAN, selectedMode)
        assertEquals(AgyRelayFallback.OMNIROUTE, selectedRelay)
        assertEquals(16, AgyExecutionMode.entries.size)
        assertEquals("/swarm-review ui check focus", AgyExecutionMode.UI_REVIEW.formatPrompt("check focus"))
        assertEquals("/plan already", AgyExecutionMode.UI_REVIEW.formatPrompt("/plan already"))
    }

    @Test
    fun pluginConfigFormListChoicesEmitStringValueNotList() {
        val manifest = PluginYamlParser.parseManifest(
            """
            slug: antigravity
            name: Antigravity Agents
            version: 1.0.0
            options:
              default_mode: standard
              relay_fallback: off
            schema:
              default_mode: list(standard|suite-plan|ui-review)
              relay_fallback: list(off|omniroute|agx|paseo)
            """.trimIndent(),
        )
        assertEquals(PluginOptionType.LIST, manifest.schema["default_mode"]?.type)
        val item = PluginCardItem(
            manifest = manifest,
            config = StoredPluginConfig(slug = "antigravity", options = manifest.options),
        )
        var savedOptions: Map<String, Any?> = emptyMap()

        composeRule.setContent {
            MaterialTheme {
                PluginConfigForm(
                    item = item,
                    validationErrors = emptyList(),
                    onSave = { opts, _ -> savedOptions = opts },
                    onReset = {},
                    onExportJson = {},
                    onClose = {},
                )
            }
        }

        composeRule.onNodeWithText("ui-review").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("agx").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("Save").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals("ui-review", savedOptions["default_mode"])
        assertTrue(savedOptions["default_mode"] is String)
        assertEquals("agx", savedOptions["relay_fallback"])
        assertTrue(savedOptions["relay_fallback"] is String)
        assertTrue(PluginYamlParser.validateOptions(manifest, savedOptions).isEmpty())
    }

    @Test
    fun phoneChatPaneBackButtonReturnsToSessionListWithoutClosingHost() {
        val sessions = listOf(AgyChatSession(id = "s-1", title = "Mobile Chat", project = "smarthome-launcher", status = "idle"))
        composeRule.setContent {
            MaterialTheme {
                AgySessionsAndChatPane(
                    sessions = sessions,
                    projects = emptyList(),
                    selectedProject = "",
                    autoRouteNewTasks = false,
                    activeSessionId = "s-1",
                    activeNodeName = "Oracle",
                    isNodeWorking = false,
                    smartActions = emptyList(),
                    messages = emptyList(),
                    entryId = "entry-1",
                    isTv = false,
                    isSending = false,
                    lang = "en",
                    onSelectSession = {},
                    onNewSession = {},
                    onSelectProject = {},
                    onToggleAutoRoute = {},
                    onSmartAction = {},
                    onSendPrompt = {},
                    onSessionAction = { _, _ -> },
                    onOpenHaWebUi = {},
                    haBaseUrl = "http://localhost:8123",
                )
            }
        }

        composeRule.onNodeWithContentDescription("Sessions").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Mobile Chat").assertIsDisplayed()
        assertEquals(PluginOptionSpec("test", PluginOptionType.STR).key, "test")
    }
}

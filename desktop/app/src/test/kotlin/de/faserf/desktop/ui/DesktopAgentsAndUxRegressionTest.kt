// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginManifest
import de.faserf.agy.model.AgyExecutionMode
import de.faserf.agy.model.AgyRelayFallback
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.i18n.DesktopI18n
import de.faserf.desktop.i18n.LocalDesktopI18n
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopSettingsStore
import de.faserf.plugin.PluginYamlParser
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DesktopAgentsAndUxRegressionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var tempDir: Path
    private lateinit var controller: DesktopAppController

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("shl-desktop-ux-")
        DesktopCache.dataDirOverride = tempDir
        controller = DesktopAppController(settingsStore = DesktopSettingsStore(tempDir))
    }

    @After
    fun tearDown() {
        controller.close()
        DesktopCache.dataDirOverride = null
        tempDir.toFile().deleteRecursively()
    }

    @Test
    fun hotkeyPreviewFilterNeverHijacksTypingOrArrows() {
        val unmodified = listOf("SPACE", "F", "M", "J", "K", "L", "LEFT", "RIGHT", "UP", "DOWN", "HOME", "END", "0", "9")
        for (combo in unmodified) {
            assertFalse(isPreviewPhaseHotkey(combo), "Unmodified '$combo' must not intercept in preview phase")
        }
        assertTrue(isPreviewPhaseHotkey("CTRL+K"))
        assertTrue(isPreviewPhaseHotkey("ALT+LEFT"))
        assertTrue(isPreviewPhaseHotkey("ESCAPE"))
        assertTrue(isPreviewPhaseHotkey("F11"))
        assertEquals("HOME", keyToName(Key.MoveHome))
        assertEquals("END", keyToName(Key.MoveEnd))
        assertEquals("PAGE_UP", keyToName(Key.PageUp))
        assertEquals("PAGE_DOWN", keyToName(Key.PageDown))
        assertEquals("Z", keyToName(Key.Z))
        assertEquals("9", keyToName(Key.Nine))
    }

    @Test
    fun canonical16AgyModesAndAliasNormalizationMatchSpec() {
        assertEquals(16, AgyExecutionMode.entries.size)
        assertEquals(AgyExecutionMode.SWARM_REVIEW, AgyExecutionMode.fromId("swarm_review"))
        assertEquals(AgyExecutionMode.DEEP_SHARDED, AgyExecutionMode.fromId("deep_review"))
        assertEquals(AgyExecutionMode.UI_REVIEW, AgyExecutionMode.fromId("ui-ux-review"))
        assertEquals(AgyRelayFallback.OFF, AgyRelayFallback.fromId("auto"))
        assertEquals("/swarm-review ui audit header", AgyExecutionMode.UI_REVIEW.formatPrompt("audit header"))
        assertEquals("/fswarm keep prefix", AgyExecutionMode.UI_REVIEW.formatPrompt("/fswarm keep prefix"))
        assertEquals("Fehlerbehebung", AgyExecutionMode.BUG_FIX.label("de"))
        assertEquals("Bug Fix", AgyExecutionMode.BUG_FIX.label("en"))
    }

    @Test
    fun antigravityManifestValidatesStringListOptionsAndRejectsListValues() {
        val manifestFile = sequenceOf(
            File("plugins/antigravity/config.yaml"),
            File("../plugins/antigravity/config.yaml"),
            File("../../plugins/antigravity/config.yaml"),
        ).firstOrNull { it.isFile }
            ?: error("plugins/antigravity/config.yaml not found from ${File(".").absolutePath}")

        val manifest = PluginYamlParser.parseManifest(manifestFile.readText(Charsets.UTF_8))
        val valid = manifest.options + mapOf("default_mode" to "ui-review", "relay_fallback" to "agx")
        assertTrue(PluginYamlParser.validateOptions(manifest, valid).isEmpty())

        val invalid = manifest.options + mapOf("default_mode" to listOf("ui-review"))
        assertTrue(PluginYamlParser.validateOptions(manifest, invalid).isNotEmpty())
    }

    @Test
    fun pluginOptionsFormSavesListOptionsAsStringAndPreservesTextInput() {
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
        controller.pluginHost.registry.register(
            object : LauncherPlugin {
                override val manifest: PluginManifest = manifest
                override suspend fun checkHealth(): PluginHealthReport =
                    PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY, "OK")
            },
        )
        composeRule.setContent {
            var draft by remember { mutableStateOf("") }
            CompositionLocalProvider(LocalDesktopI18n provides DesktopI18n.bundleFor(DesktopI18n.MODE_EN)) {
                androidx.compose.foundation.layout.Column {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        modifier = Modifier.testTag("ux_text_input"),
                    )
                    PluginOptionsForm(
                        manifest = manifest,
                        currentOptions = manifest.options,
                        controller = controller,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ux_text_input").performClick()
        composeRule.onNodeWithTag("ux_text_input").performTextInput("https://media.local/f m")
        composeRule.onNodeWithTag("ux_text_input").performTextInput(" ")
        composeRule.onNodeWithTag("ux_text_input").assertTextContains("https://media.local/f m ")

        composeRule.onNodeWithText("ui-review").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("agx").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("Save").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val saved = controller.pluginHost.configStore.load(manifest).options
        assertEquals("ui-review", saved["default_mode"])
        assertEquals("agx", saved["relay_fallback"])
        assertTrue(PluginYamlParser.validateOptions(manifest, saved).isEmpty())
    }
}

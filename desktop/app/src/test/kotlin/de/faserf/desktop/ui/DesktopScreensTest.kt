// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.state.DesktopSettingsStore
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.assertEquals

/**
 * Compose Desktop UI test harness covering every [DesktopRoute] and optional golden capture.
 * Pass `-PupdateGoldens` to Gradle to write/update golden PNGs under `src/test/resources/goldens`.
 */
class DesktopScreensTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var tempDir: Path
    private lateinit var controller: DesktopAppController
    private val updateGoldens: Boolean
        get() = System.getProperty("cevlon.updateGoldens") == "true"

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("shl-ui-test-")
        DesktopCache.dataDirOverride = tempDir
        controller = DesktopAppController(settingsStore = DesktopSettingsStore(tempDir))
        controller.updatePreferences { it.copy(setupCompleted = true) }
    }

    @After
    fun tearDown() {
        controller.close()
        DesktopCache.dataDirOverride = null
        tempDir.toFile().deleteRecursively()
    }

    @Test
    fun allRoutesRenderAndRespondToNavigationRail() {
        composeRule.setContent {
            DesktopShell(controller = controller)
        }
        composeRule.waitForIdle()

        for (primary in listOf(DesktopRoute.HUB, DesktopRoute.CINEMA, DesktopRoute.GOOGLE_HOME, DesktopRoute.STORE, DesktopRoute.SETTINGS)) {
            val tag = "route/${primary.name.lowercase()}"
            val navNode = composeRule.onNode(hasTestTag(tag) and hasClickAction())
            navNode.assertExists()
            navNode.performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            assertEquals(primary, controller.state.value.route)
            composeRule.onNodeWithTag("route/active/${primary.name.lowercase()}").assertExists()
        }
        for (route in DesktopRoute.entries) {
            controller.navigate(route)
            composeRule.waitForIdle()
            assertEquals(route, controller.state.value.route)
            composeRule.onNodeWithTag("route/active/${route.name.lowercase()}").assertExists()
            maybeCaptureGolden(route.name.lowercase())
        }
    }

    @Test
    fun settingsRouteExposesKeyControlTags() {
        controller.navigate(DesktopRoute.SETTINGS)
        composeRule.setContent {
            DesktopShell(controller = controller)
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithTag("route/settings").onFirst().assertExists()
        composeRule.onNodeWithTag("route/active/settings").assertExists()

        // Verify 5-pillar Settings (+ OS Settings shortcut).
        for (pillarId in listOf("os_settings", "general", "appearance", "connections", "plugins_updates", "advanced")) {
            composeRule.onNodeWithTag("pillar/$pillarId").assertExists()
        }

        composeRule.onNodeWithTag("pillar/os_settings").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings/windows_deeplinks").assertExists()

        composeRule.onNodeWithTag("pillar/appearance").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("setting/forceTvMode").assertExists()
        composeRule.onNodeWithTag("setting/cinema.autoFrameRate").assertExists()

        composeRule.onNodeWithTag("pillar/plugins_updates").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("action/update.check").assertExists()

        composeRule.onNodeWithTag("pillar/advanced").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings/about_card").assertExists()
        composeRule.onNodeWithTag("about/repo").assertExists()
        composeRule.onNodeWithTag("about/docs").assertExists()
    }

    private fun maybeCaptureGolden(name: String) {
        if (!updateGoldens) return
        val dir = File("src/test/resources/goldens").apply { mkdirs() }
        val target = File(dir, "$name.png")
        val image = composeRule.onRoot().captureToImage().toAwtImage()
        ImageIO.write(image, "PNG", target)
    }
}

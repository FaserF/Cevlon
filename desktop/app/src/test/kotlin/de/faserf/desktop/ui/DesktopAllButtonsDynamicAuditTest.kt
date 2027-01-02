// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.ui.test.junit4.createComposeRule
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.state.DesktopSettingsStore
import de.faserf.desktop.state.toggleNotificationCenter
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertTrue

/**
 * Dynamic all-buttons audit for Desktop/Windows & TV mode across every [DesktopRoute].
 */
class DesktopAllButtonsDynamicAuditTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var tempDir: Path
    private lateinit var controller: DesktopAppController

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("cevlon-desktop-btn-audit-")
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
    fun allDesktopRoutesHaveResponsiveButtons() {
        composeRule.setContent {
            DesktopShell(controller = controller)
        }
        composeRule.waitForIdle()

        val allFindings = mutableListOf<DesktopButtonFinding>()
        var totalClicked = 0

        val offlineAsyncAllowlist = setOf(
            "eye care",
            "enable calm defaults",
            "cinema pause",
            "off",
            "relaxed",
            "balanced",
            "strict",
            "os night light",
            "reset 30d stats",
            "upgrade",
            "install (winget)",
            "run",
            "for you",
            "merged",
            "all",
            "general",
            "home",
            "hub",
            "cinema",
            "media",
            "control",
            "apps",
            "google home",
            "store",
            "settings",
            "explore",
            "d",
            "notifications",
        )

        for (route in listOf(
            DesktopRoute.HUB,
            DesktopRoute.CINEMA,
            DesktopRoute.GOOGLE_HOME,
            DesktopRoute.STORE,
            DesktopRoute.SETTINGS,
        )) {
            controller.updatePreferences { it.copy(forceTvMode = false) }
            controller.toggleCastSheet(false)
            controller.toggleQuickSearch(false)
            controller.toggleNotificationCenter(false)
            controller.navigate(route)
            composeRule.waitForIdle()
            val res = DesktopDynamicButtonCrawler.crawlAllButtons(
                rule = composeRule,
                screenName = "desktop:${route.name}",
                stateProbe = {
                    val s = controller.state.value
                    "${s.route}|${s.showCastSheet}|${s.showQuickSearch}|${s.showNotificationCenter}|${s.preferences.forceTvMode}|${s.toast}|${s.searchQuery}|${s.activeVirtualAppId}|${s.isLoading}"
                },
                allowlist = offlineAsyncAllowlist,
                resetRoute = {
                    if (controller.state.value.preferences.forceTvMode) controller.updatePreferences { it.copy(forceTvMode = false) }
                    if (controller.state.value.showCastSheet) controller.toggleCastSheet(false)
                    if (controller.state.value.showQuickSearch) controller.toggleQuickSearch(false)
                    if (controller.state.value.showNotificationCenter) controller.toggleNotificationCenter(false)
                    if (controller.state.value.route != route) controller.navigate(route)
                },
                maxControls = 16,
            )
            totalClicked += res.clicked
            allFindings.addAll(res.findings)
        }

        // Verify TV mode shell as well.
        controller.updatePreferences { it.copy(forceTvMode = true) }
        controller.navigate(DesktopRoute.HUB)
        composeRule.waitForIdle()
        val tvRes = DesktopDynamicButtonCrawler.crawlAllButtons(
            rule = composeRule,
            screenName = "desktop:TV_MODE_HUB",
            stateProbe = {
                val s = controller.state.value
                "${s.route}|${s.showCastSheet}|${s.showQuickSearch}|${s.showNotificationCenter}|${s.preferences.forceTvMode}|${s.toast}|${s.searchQuery}|${s.activeVirtualAppId}|${s.isLoading}"
            },
            allowlist = offlineAsyncAllowlist,
            maxControls = 12,
            usePointerJitter = false,
        )
        totalClicked += tvRes.clicked
        allFindings.addAll(tvRes.findings)

        assertTrue(totalClicked >= 10, "Expected crawler to exercise >= 10 desktop controls, got $totalClicked")
        if (allFindings.isNotEmpty()) {
            val report = allFindings.joinToString("\n") {
                "  [NO_OP] screen=${it.screen} label='${it.label}' tag='${it.testTag}' (${it.reason})"
            }
            System.err.println(report)
            throw AssertionError("Desktop dynamic button audit found ${allFindings.size} NO_OP(s):\n$report")
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.flick.tv.phone.PhoneHomeLongPressMenu
import de.faserf.designsystem.components.faserfBlockUnderlyingTouches
import app.flick.tv.wallpaper.BuiltInWallpapers
import de.faserf.agy.model.AgyChatSession
import de.faserf.agy.model.AgyExecutionMode
import de.faserf.agy.model.AgyRelayFallback
import de.faserf.antigravity.ui.AgySessionsAndChatPane
import de.faserf.common.widgets.GlobalWidgetThemeConfig
import de.faserf.widgetui.FaserfGlobalWidgetThemeSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Dynamic all-buttons audit covering Android Phone (jittered touch) and Android TV (D-pad).
 * Specifically guards against PointerEventPass.Main touch-consumption regressions such as
 * broken `Widget style` / `Apps list` rows inside `PhoneHomeLongPressMenu`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AllLauncherButtonsDynamicAuditTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun blockUnderlyingTouchesAllowsChildJitterTapAndScrollButBlocksScrimDismiss() {
        var scrimDismisses = 0
        var childClicks = 0
        composeRule.setContent {
            MaterialTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("scrim")
                        .clickable { scrimDismisses += 1 },
                ) {
                    Column(
                        modifier = Modifier
                            .width(320.dp)
                            .height(220.dp)
                            .background(Color.DarkGray)
                            .faserfBlockUnderlyingTouches()
                            .testTag("card")
                            .padding(16.dp),
                    ) {
                        Button(
                            onClick = { childClicks += 1 },
                            modifier = Modifier.testTag("child_btn"),
                        ) {
                            Text("Action")
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .testTag("child_scroll"),
                        ) {
                            repeat(12) { idx ->
                                Text("Item $idx", modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                            }
                        }
                    }
                }
            }
        }

        // Jittered tap on child button must fire child and NEVER dismiss underlying scrim.
        composeRule.onNodeWithTag("child_btn").performTouchInput {
            down(center)
            moveBy(Offset(4f, 3f))
            up()
        }
        composeRule.waitForIdle()
        assertEquals("Child button should fire despite touch jitter", 1, childClicks)
        assertEquals("Child click must not leak to scrim", 0, scrimDismisses)

        // Tap on empty area inside card must NOT leak to underlying scrim.
        composeRule.onNodeWithTag("card", useUnmergedTree = true).performTouchInput {
            down(Offset(280f, 180f))
            moveBy(Offset(2f, 2f))
            up()
        }
        composeRule.waitForIdle()
        assertEquals("Empty card tap must be swallowed", 0, scrimDismisses)

        // Horizontal scroll inside card must still receive drag gestures.
        composeRule.onNodeWithTag("child_scroll", useUnmergedTree = true).performTouchInput {
            down(centerRight - Offset(10f, 0f))
            moveBy(Offset(-180f, 0f))
            up()
        }
        composeRule.waitForIdle()
        assertEquals("Scroll inside card must not leak to scrim", 0, scrimDismisses)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun phoneHomeLongPressMenuAllButtonsRespondToJitteredTouch() {
        val events = mutableListOf<String>()
        composeRule.setContent {
            MaterialTheme {
                PhoneHomeLongPressMenu(
                    recentWallpaperModels = BuiltInWallpapers.items.take(2).map { it.drawable },
                    activeWallpaperIndex = 0,
                    onSelectWallpaper = { events.add("wallpaper:$it") },
                    onOpenWallpaperAndStyle = { events.add("wallpaper_and_style") },
                    onOpenWidgets = { events.add("widgets") },
                    onOpenAppsList = { events.add("apps_list") },
                    onOpenHomeSettings = { events.add("home_settings") },
                    onDismiss = { events.add("dismiss") },
                    visible = true,
                    onOpenWidgetTheme = { events.add("widget_style") },
                )
            }
        }

        val result = ComposeDynamicButtonCrawler.crawlAllButtons(
            rule = composeRule,
            screenName = "PhoneHomeLongPressMenu",
            mode = DynamicButtonCrawlMode.TOUCH_JITTER,
            stateProbe = { events.joinToString(",") },
        )
        ComposeDynamicButtonCrawler.assertNoFindings(result)
        assertTrue("Widget style must fire, got=$events", "widget_style" in events)
        assertTrue("Apps list must fire, got=$events", "apps_list" in events)
        assertTrue("Widgets must fire, got=$events", "widgets" in events)
        assertTrue("Wallpaper & style must fire, got=$events", "wallpaper_and_style" in events)
        assertTrue("Home settings must fire, got=$events", "home_settings" in events)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun globalWidgetThemeSheetAllButtonsRespondToJitteredTouch() {
        var saveCount by mutableIntStateOf(0)
        var dismissCount by mutableIntStateOf(0)
        var current by mutableStateOf(GlobalWidgetThemeConfig())
        composeRule.setContent {
            MaterialTheme {
                FaserfGlobalWidgetThemeSheet(
                    current = current,
                    german = false,
                    onSave = {
                        current = it
                        saveCount += 1
                    },
                    onDismiss = { dismissCount += 1 },
                )
            }
        }
        val result = ComposeDynamicButtonCrawler.crawlAllButtons(
            rule = composeRule,
            screenName = "FaserfGlobalWidgetThemeSheet",
            mode = DynamicButtonCrawlMode.TOUCH_JITTER,
            stateProbe = { "saves=$saveCount;dismiss=$dismissCount;cfg=${current.hashCode()}" },
            maxControls = 20,
        )
        ComposeDynamicButtonCrawler.assertNoFindings(result)
        assertTrue("Expected at least 3 interactive controls in GlobalWidgetThemeSheet", result.clicked >= 3)
    }

    @Test
    @Config(qualifiers = "w1280dp-h720dp")
    fun tvAgySessionsPaneAllButtonsRespondToDpadSemantics() {
        val log = mutableListOf<String>()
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
                    onSelectSession = { log.add("select:$it") },
                    onNewSession = { log.add("new") },
                    onSelectProject = { log.add("proj:$it") },
                    onToggleAutoRoute = { log.add("auto") },
                    onSelectExecutionMode = { log.add("mode:${it.name}") },
                    onSelectRelayFallback = { log.add("relay:${it.name}") },
                    onSmartAction = { log.add("action:${it.id}") },
                    onSendPrompt = { log.add("send:$it") },
                    onSessionAction = { id, act -> log.add("sess:$id:$act") },
                    onOpenHaWebUi = { log.add("ha") },
                    haBaseUrl = "http://localhost:8123",
                )
            }
        }

        val result = ComposeDynamicButtonCrawler.crawlAllButtons(
            rule = composeRule,
            screenName = "AgySessionsAndChatPane(TV)",
            mode = DynamicButtonCrawlMode.TV_DPAD,
            stateProbe = { log.joinToString(",") },
            allowlist = setOf("handoff"),
            maxControls = 25,
        )
        ComposeDynamicButtonCrawler.assertNoFindings(result)
        assertTrue("Expected TV pane to expose clickable controls", result.clicked >= 4)
    }

    @Test
    @Config(qualifiers = "w1280dp-h720dp")
    fun tvHeaderControlsRespondToDpadSemantics() {
        val log = mutableListOf<String>()
        val env = de.faserf.designsystem.media.NowPlayingEnvelope(
            source = de.faserf.designsystem.media.NowPlayingSource.MUSIC,
            title = "Evening Jazz",
            subtitle = "Miles · Music",
            isPlaying = true,
        )
        composeRule.setContent {
            MaterialTheme {
                de.faserf.designsystem.media.FaserfOmnipresentMiniPlayer(
                    envelope = env,
                    presentation = de.faserf.designsystem.media.MiniPlayerPresentation.TV_TOP_PILL,
                    onOpenPlayer = { log.add("open") },
                    onTogglePlayPause = { log.add("toggle") },
                    onOpenQuickRemote = { log.add("remote") },
                    showQuickRemote = true,
                )
            }
        }
        val result = ComposeDynamicButtonCrawler.crawlAllButtons(
            rule = composeRule,
            screenName = "TvTopPillMiniPlayer",
            mode = DynamicButtonCrawlMode.TV_DPAD,
            stateProbe = { log.joinToString(",") },
        )
        ComposeDynamicButtonCrawler.assertNoFindings(result)
        assertTrue("Expected TV pill controls to fire, got=$log", log.size >= 2)
    }
}

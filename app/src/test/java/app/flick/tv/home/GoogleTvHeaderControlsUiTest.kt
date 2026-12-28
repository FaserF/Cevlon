package app.flick.tv.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import android.app.Application
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class GoogleTvHeaderControlsUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun omnipresentTvTopPillDisplaysTitleAndDispatchesPlayPauseWithoutDuplicateQuickRemote() {
        var openClicks = 0
        var toggleClicks = 0
        val env = de.faserf.designsystem.media.NowPlayingEnvelope(
            source = de.faserf.designsystem.media.NowPlayingSource.MUSIC,
            title = "Evening Jazz",
            subtitle = "Miles · Music",
            isPlaying = true,
        )
        composeRule.setContent {
            de.faserf.designsystem.media.FaserfOmnipresentMiniPlayer(
                envelope = env,
                presentation = de.faserf.designsystem.media.MiniPlayerPresentation.TV_TOP_PILL,
                onOpenPlayer = { openClicks += 1 },
                onTogglePlayPause = { toggleClicks += 1 },
                onOpenQuickRemote = { },
                showQuickRemote = false,
            )
        }

        composeRule.onNodeWithText("Evening Jazz").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithContentDescription("Pause").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(1, openClicks)
        assertEquals(1, toggleClicks)
    }

    @Test
    fun minimalIconButtonExposesAccessibilityLabelAndHandlesClick() {
        var clicks = 0
        composeRule.setContent {
            MinimalIconButton(
                icon = Icons.Default.Search,
                desc = "Search Launcher",
                onClick = { clicks += 1 },
            )
        }

        composeRule.onNodeWithContentDescription("Search Launcher").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(1, clicks)
    }
}

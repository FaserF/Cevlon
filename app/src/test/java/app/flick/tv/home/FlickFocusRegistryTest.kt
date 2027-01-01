// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import android.media.tv.TvInputManager
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.ContinueItem
import de.faserf.common.SmartFeedCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlickFocusRegistryTest {
    private val sampleApps = listOf(
        AppEntry("com.example.one", "One", null),
        AppEntry("com.example.two", "Two", null),
    )
    private val sampleContinue = listOf(
        ContinueItem(1L, "com.example.one", "Show A", null, "intent://a"),
    )

    @Test fun visibleRowsInsertTvInputsAtBottomWhenConnected() {
        val visible = computeVisibleHomeRowKeys(
            orderedRows = listOf("your_apps", "continue_watching", "smart_feed"),
            hiddenRows = emptySet(),
            child = false,
            showContinue = true,
            hasSmartFeed = true,
            hasContinue = true,
            hasJellyfinRecs = false,
            hasSeerrTrending = false,
            hasVideoSubs = false,
            hasVideoRecs = false,
            hasChannels = false,
            hasTvInputs = true,
        )
        assertEquals(listOf("your_apps", "continue_watching", "smart_feed", "tv_inputs"), visible)
    }

    @Test fun visibleRowsRespectHiddenTvInputsAndChildMode() {
        val hidden = computeVisibleHomeRowKeys(
            orderedRows = listOf("your_apps", "tv_inputs", "continue_watching"),
            hiddenRows = setOf("tv_inputs"),
            child = false,
            showContinue = true,
            hasSmartFeed = false,
            hasContinue = true,
            hasJellyfinRecs = false,
            hasSeerrTrending = false,
            hasVideoSubs = false,
            hasVideoRecs = false,
            hasChannels = false,
            hasTvInputs = true,
        )
        assertEquals(listOf("your_apps", "continue_watching"), hidden)

        val childRows = computeVisibleHomeRowKeys(
            orderedRows = listOf("your_apps", "continue_watching", "smart_feed"),
            hiddenRows = emptySet(),
            child = true,
            showContinue = true,
            hasSmartFeed = true,
            hasContinue = true,
            hasJellyfinRecs = true,
            hasSeerrTrending = true,
            hasVideoSubs = true,
            hasVideoRecs = true,
            hasChannels = true,
            hasTvInputs = true,
        )
        assertEquals(listOf("your_apps"), childRows)
    }

    @Test fun upwardFocusStepsStrictlyOneRowUpAndRemembersLastFocusedKey() {
        val visible = listOf("your_apps", "tv_inputs", "continue_watching", "jellyfin_recs")
        val lastByRow = mapOf(
            "your_apps" to "app:com.example.two",
            "tv_inputs" to "tv_input:hdmi2",
        )
        val fromContinue = resolveUpwardRowFocusTarget("continue_watching", visible, lastByRow) { row ->
            when (row) {
                "your_apps" -> "app:com.example.one"
                "tv_inputs" -> "tv_input:hdmi1"
                else -> null
            }
        }
        assertEquals(UpwardRowFocusTarget("tv_inputs", "tv_input:hdmi2"), fromContinue)

        val fromTvInputs = resolveUpwardRowFocusTarget("tv_inputs", visible, lastByRow) { row ->
            if (row == "your_apps") "app:com.example.one" else null
        }
        assertEquals(UpwardRowFocusTarget("your_apps", "app:com.example.two"), fromTvInputs)

        val fromTopRow = resolveUpwardRowFocusTarget("your_apps", visible, lastByRow) { "app:com.example.one" }
        assertNull(fromTopRow)
    }

    @Test fun upwardFocusFallsBackToRowStartKeyWhenRowNeverFocused() {
        val target = resolveUpwardRowFocusTarget(
            activeRowKey = "continue_watching",
            visibleRowKeys = listOf("your_apps", "continue_watching"),
            lastFocusedKeyByRow = emptyMap(),
            rowStartKey = { row -> if (row == "your_apps") "app:com.example.one" else null },
        )
        assertEquals(UpwardRowFocusTarget("your_apps", "app:com.example.one"), target)
    }

    @Test fun topRowFromHeaderAlwaysTargetsRowZero() {
        val visible = listOf("your_apps", "continue_watching", "jellyfin_recs")
        val target = resolveTopRowFocusTarget(
            visibleRowKeys = visible,
            lastFocusedKeyByRow = mapOf("continue_watching" to "show:1", "jellyfin_recs" to "jfrec:99"),
            rowStartKey = { row -> if (row == "your_apps") "app:com.example.one" else null },
        )
        assertEquals(UpwardRowFocusTarget("your_apps", "app:com.example.one"), target)
    }

    @Test fun rowLazyColumnIndexAccountsForHeaderItems() {
        val visible = listOf("your_apps", "tv_inputs", "continue_watching")
        assertEquals(0, rowLazyColumnIndex("your_apps", visible, headerItemsCount = 0))
        assertEquals(2, rowLazyColumnIndex("your_apps", visible, headerItemsCount = 2))
        assertEquals(3, rowLazyColumnIndex("tv_inputs", visible, headerItemsCount = 2))
    }

    @Test fun validKeysIncludeTvInputsAndAllRows() {
        val keys = computeValidHomeFocusKeys(
            displayedApps = sampleApps,
            continueItems = sampleContinue,
            smartFeed = emptyList<SmartFeedCard>(),
            previewChannels = emptyList(),
            jellyfinRecs = emptyList(),
            seerrTrending = emptyList(),
            videoSubscriptions = emptyList(),
            videoRecommended = emptyList(),
            tvInputIds = listOf("hdmi1", "hdmi2"),
        )
        assertTrue("tv_input:hdmi1" in keys)
        assertTrue("tv_input:hdmi2" in keys)
        assertTrue("app:com.example.one" in keys)
        assertTrue("show:1" in keys)
        assertTrue("all-apps" in keys)
    }

    @Test fun filterConnectedTvInputsKeepsConnectedAndSortsHdmiFirst() {
        val inputs = listOf(
            TvInputItem("tuner", "Live TV", TvInputManager.INPUT_STATE_CONNECTED, isTuner = true, isPassthrough = false),
            TvInputItem("hdmi3", "HDMI 3", TvInputManager.INPUT_STATE_DISCONNECTED, isTuner = false, isPassthrough = true),
            TvInputItem("hdmi2", "HDMI 2", TvInputManager.INPUT_STATE_CONNECTED, isTuner = false, isPassthrough = true),
            TvInputItem("hdmi1", "HDMI 1", TvInputManager.INPUT_STATE_CONNECTED, isTuner = false, isPassthrough = true),
            TvInputItem("av1", "AV", TvInputManager.INPUT_STATE_CONNECTED, isTuner = false, isPassthrough = true),
            TvInputItem("hdmi1", "HDMI 1 dup", TvInputManager.INPUT_STATE_CONNECTED, isTuner = false, isPassthrough = true),
        )
        assertEquals(listOf("hdmi1", "hdmi2", "av1", "tuner"), filterConnectedTvInputs(inputs).map { it.id })
    }

    @Test fun heroCarouselDownToYourAppsTargetsLeftmostOrLastFocused() {
        val visible = listOf("hero_carousel", "your_apps", "continue_watching")
        val startFn: (String) -> String? = { row ->
            when (row) {
                "hero_carousel" -> "hero:carousel"
                "your_apps" -> "app:com.example.one"
                else -> null
            }
        }
        val firstEnter = resolveDownwardRowFocusTarget("hero_carousel", visible, emptyMap(), startFn)
        assertEquals(UpwardRowFocusTarget("your_apps", "app:com.example.one"), firstEnter)

        val restored = resolveDownwardRowFocusTarget(
            "hero_carousel",
            visible,
            mapOf("your_apps" to "app:com.example.two"),
            startFn,
        )
        assertEquals(UpwardRowFocusTarget("your_apps", "app:com.example.two"), restored)

        val upFromApps = resolveUpwardRowFocusTarget("your_apps", visible, emptyMap(), startFn)
        assertEquals(UpwardRowFocusTarget("hero_carousel", "hero:carousel"), upFromApps)

        val upFromHero = resolveUpwardRowFocusTarget("hero_carousel", visible, emptyMap(), startFn)
        assertNull(upFromHero)
    }

    @Test fun headerDownWithoutHeroRestoresYourAppsOrLeftmost() {
        val visible = listOf("your_apps", "continue_watching")
        val startFn: (String) -> String? = { row -> if (row == "your_apps") "app:com.example.one" else null }
        assertEquals(
            UpwardRowFocusTarget("your_apps", "app:com.example.one"),
            resolveTopRowFocusTarget(visible, emptyMap(), startFn),
        )
        assertEquals(
            UpwardRowFocusTarget("your_apps", "app:com.example.two"),
            resolveTopRowFocusTarget(visible, mapOf("your_apps" to "app:com.example.two"), startFn),
        )
    }

    @Test fun homeAssistantHeaderButtonDoesNotOverwriteYourAppsRememberedTile() {
        val fs = TvHomeFocusState("your_apps")
        fs.onItemFocused("your_apps", "app:com.example.two", 1, recordReturn = true)
        fs.onItemFocused("your_apps", "home-assistant", 0, recordReturn = true)
        assertEquals("app:com.example.two", fs.lastFocusedKeyByRow["your_apps"])
        assertEquals("app:com.example.two", fs.returnFocus)
    }

    @Test fun smartForYouChipsUpNavigatesAboveWithoutTrapping() {
        val visible = listOf("your_apps", "jellyfin_recs", "seerr_trending")
        val fs = TvHomeFocusState("your_apps")
        fs.commitActiveRow(JELLYFIN_CHIPS_ROW_KEY, visible)
        assertEquals(JELLYFIN_CHIPS_ROW_KEY, fs.activeRowKey)
        // Outer TvChannelRowShell focus bubble must NOT clobber chip sub-row back to parent.
        fs.commitActiveRow("jellyfin_recs", visible)
        assertEquals(JELLYFIN_CHIPS_ROW_KEY, fs.activeRowKey)

        val upTarget = resolveUpwardRowFocusTarget(
            activeRowKey = fs.activeRowKey,
            visibleRowKeys = visible,
            lastFocusedKeyByRow = mapOf("your_apps" to "app:com.example.one"),
            rowStartKey = { row -> if (row == "your_apps") "app:com.example.one" else null },
        )
        assertEquals(UpwardRowFocusTarget("your_apps", "app:com.example.one"), upTarget)

        val topChips = resolveUpwardRowFocusTarget(
            activeRowKey = JELLYFIN_CHIPS_ROW_KEY,
            visibleRowKeys = listOf("jellyfin_recs", "seerr_trending"),
            lastFocusedKeyByRow = emptyMap(),
            rowStartKey = { null },
        )
        assertNull(topChips)
    }

    @Test fun pluginShelfAndCustomizeFooterParticipateInVisibleRowsAndFocusKeys() {
        val shelf = de.faserf.plugin.PluginShelf(
            id = "streaming-hub:trending_all",
            title = "Trending Across Services",
            items = listOf(de.faserf.plugin.PluginShelfItem(id = "t1", title = "Dune")),
        )
        val visible = computeVisibleHomeRowKeys(
            orderedRows = listOf("your_apps", "plugin:streaming-hub:trending_all"),
            hiddenRows = emptySet(),
            child = false,
            showContinue = true,
            hasSmartFeed = false,
            hasContinue = false,
            hasJellyfinRecs = false,
            hasSeerrTrending = false,
            hasVideoSubs = false,
            hasVideoRecs = false,
            hasChannels = false,
            hasTvInputs = false,
            pluginShelfChannelIds = setOf("plugin:streaming-hub:trending_all"),
            includeCustomizeFooter = true,
        )
        assertEquals(listOf("your_apps", "plugin:streaming-hub:trending_all", "customize_channels"), visible)
        assertEquals(
            "plugin:streaming-hub:trending_all:t1",
            resolveRowStartKey(
                "plugin:streaming-hub:trending_all", sampleApps, sampleContinue, emptyList(),
                emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), pluginShelves = listOf(shelf),
            ),
        )
        assertEquals(
            "customize-channels",
            resolveRowStartKey(
                "customize_channels", sampleApps, sampleContinue, emptyList(),
                emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
            ),
        )
    }

    @Test fun musicContinueAndSkeletonRowsProduceExactLazyIndices() {
        val visible = computeVisibleHomeRowKeys(
            orderedRows = listOf("hero_carousel", "your_apps", "continue_watching", "music_continue"),
            hiddenRows = emptySet(),
            child = false,
            showContinue = true,
            hasSmartFeed = false,
            hasContinue = false,
            hasJellyfinRecs = false,
            hasSeerrTrending = false,
            hasVideoSubs = false,
            hasVideoRecs = false,
            hasChannels = false,
            hasTvInputs = false,
            hasHeroCarousel = false,
            hasMusicContinue = true,
            includeCustomizeFooter = true,
        )
        assertEquals(listOf("your_apps", "music_continue", "customize_channels"), visible)
        assertEquals(
            "music:local:t1",
            resolveRowStartKey(
                "music_continue", sampleApps, sampleContinue, emptyList(),
                emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
                musicTrackKeys = listOf("music:local:t1"),
            ),
        )
        val channels = listOf(
            de.faserf.common.TvHomeChannelConfig("hero_carousel", de.faserf.common.TvChannelKind.BUILTIN, visible = true),
            de.faserf.common.TvHomeChannelConfig("your_apps", de.faserf.common.TvChannelKind.BUILTIN, visible = true),
            de.faserf.common.TvHomeChannelConfig("continue_watching", de.faserf.common.TvChannelKind.BUILTIN, visible = true),
            de.faserf.common.TvHomeChannelConfig("music_continue", de.faserf.common.TvChannelKind.BUILTIN, visible = true),
        )
        val map = computeRenderedLazyIndexMap(
            channels = channels,
            visibleRowKeys = visible,
            headerItemsCount = 1,
            child = false,
            showContinue = true,
            continueSkeleton = true,
            heroSkeleton = true,
        )
        // idx 0 = banner, idx 1 = hero skeleton, idx 2 = your_apps, idx 3 = continue skeleton, idx 4 = music_continue, idx 5 = footer
        assertEquals(2, map["your_apps"])
        assertEquals(4, map["music_continue"])
        assertEquals(5, map["customize_channels"])
        assertEquals(4, rowLazyColumnIndex("music_continue", visible, 1, map))
    }

    @Test fun verticalNavigationSkipsNullStartKeyRowsAndSupportsContinueLeadMedia() {
        val visible = listOf("your_apps", "music_continue", "continue_watching", "tv_inputs")
        val rowStart: (String) -> String? = { row ->
            resolveRowStartKey(
                rowKey = row,
                displayedApps = sampleApps,
                continueItems = emptyList(),
                smartFeed = emptyList(),
                previewChannels = emptyList(),
                jellyfinRecs = emptyList(),
                seerrTrending = emptyList(),
                videoSubscriptions = emptyList(),
                videoRecommended = emptyList(),
                tvInputIds = listOf("hdmi1"),
                musicTrackKeys = emptyList(),
                hasContinueLeadMedia = true,
            )
        }
        // Down from your_apps skips unresolvable music_continue and lands on continue_watching lead media
        val down = resolveDownwardRowFocusTarget("your_apps", visible, emptyMap(), rowStart)
        assertEquals(UpwardRowFocusTarget("continue_watching", "media:continue:lead"), down)
        // Up from continue_watching skips music_continue and returns to your_apps
        val up = resolveUpwardRowFocusTarget("continue_watching", visible, emptyMap(), rowStart)
        assertEquals(UpwardRowFocusTarget("your_apps", "app:com.example.one"), up)
    }

    @Test fun orderVisibleChannelsForHomePinsTvInputsAtBottomMatchingVisibleRows() {
        val channels = listOf(
            de.faserf.common.TvHomeChannelConfig("your_apps", de.faserf.common.TvChannelKind.BUILTIN, visible = true),
            de.faserf.common.TvHomeChannelConfig("tv_inputs", de.faserf.common.TvChannelKind.BUILTIN, visible = true),
            de.faserf.common.TvHomeChannelConfig("continue_watching", de.faserf.common.TvChannelKind.BUILTIN, visible = true),
        )
        val ordered = orderVisibleChannelsForHome(channels)
        assertEquals(listOf("your_apps", "continue_watching", "tv_inputs"), ordered.map { it.id })
        val visible = listOf("your_apps", "continue_watching", "tv_inputs")
        val map = computeRenderedLazyIndexMap(
            channels = channels,
            visibleRowKeys = visible,
            headerItemsCount = 0,
            child = false,
            showContinue = true,
        )
        assertEquals(0, map["your_apps"])
        assertEquals(1, map["continue_watching"])
        assertEquals(2, map["tv_inputs"])
    }

    @Test fun orderVisibleChannelsForHomeAlwaysPlacesSmartFeedAfterYourApps() {
        val feedBeforeApps = listOf(
            de.faserf.common.TvHomeChannelConfig("smart_feed", de.faserf.common.TvChannelKind.BUILTIN, visible = true),
            de.faserf.common.TvHomeChannelConfig("continue_watching", de.faserf.common.TvChannelKind.BUILTIN, visible = true),
            de.faserf.common.TvHomeChannelConfig("your_apps", de.faserf.common.TvChannelKind.BUILTIN, visible = true),
            de.faserf.common.TvHomeChannelConfig("tv_inputs", de.faserf.common.TvChannelKind.BUILTIN, visible = true),
        )
        assertEquals(
            listOf("continue_watching", "your_apps", "smart_feed", "tv_inputs"),
            orderVisibleChannelsForHome(feedBeforeApps).map { it.id },
        )
        val map = computeRenderedLazyIndexMap(
            channels = feedBeforeApps,
            visibleRowKeys = listOf("continue_watching", "your_apps", "smart_feed", "tv_inputs"),
            headerItemsCount = 0,
            child = false,
            showContinue = true,
        )
        assertEquals(0, map["continue_watching"])
        assertEquals(1, map["your_apps"])
        assertEquals(2, map["smart_feed"])
        assertEquals(3, map["tv_inputs"])

        val alreadyAfter = listOf(
            de.faserf.common.TvHomeChannelConfig("hero_carousel", de.faserf.common.TvChannelKind.BUILTIN, visible = true),
            de.faserf.common.TvHomeChannelConfig("your_apps", de.faserf.common.TvChannelKind.BUILTIN, visible = true),
            de.faserf.common.TvHomeChannelConfig("continue_watching", de.faserf.common.TvChannelKind.BUILTIN, visible = true),
            de.faserf.common.TvHomeChannelConfig("smart_feed", de.faserf.common.TvChannelKind.BUILTIN, visible = true),
        )
        assertEquals(
            listOf("hero_carousel", "your_apps", "continue_watching", "smart_feed"),
            orderVisibleChannelsForHome(alreadyAfter).map { it.id },
        )
    }
}

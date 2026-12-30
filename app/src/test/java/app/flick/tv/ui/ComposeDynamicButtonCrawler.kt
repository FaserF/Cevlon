// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput

enum class DynamicButtonCrawlMode {
    TOUCH_JITTER,
    TV_DPAD,
}

data class DynamicButtonFinding(
    val screen: String,
    val label: String,
    val testTag: String,
    val reason: String,
)

data class DynamicButtonCrawlResult(
    val screen: String,
    val discovered: Int,
    val clicked: Int,
    val skippedAllowlist: Int,
    val findings: List<DynamicButtonFinding>,
)

object ComposeDynamicButtonCrawler {
    private val defaultAllowExact = setOf("ok", "version", "build")
    private val defaultAllowPatterns = listOf(
        Regex("^v?\\d+\\.\\d+\\.\\d+"),
        Regex("^\\d{1,2}:\\d{2}(\\s*[AP]M)?$"),
        Regex("^Copyright\\b"),
    )

    fun semanticsFingerprint(rule: ComposeContentTestRule): String {
        val roots = rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()
        val sb = StringBuilder()
        fun walk(node: SemanticsNode, depth: Int) {
            val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
            val desc = node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
            val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
            val sel = node.config.getOrNull(SemanticsProperties.Selected)
            val toggle = node.config.getOrNull(SemanticsProperties.ToggleableState)
            val focused = node.config.getOrNull(SemanticsProperties.Focused)
            sb.append(depth).append(':').append(tag).append('|').append(text).append('|')
                .append(desc).append('|').append(sel).append('|').append(toggle).append('|')
                .append(focused).append(';')
            node.children.forEach { walk(it, depth + 1) }
        }
        roots.forEach { walk(it, 0) }
        return sb.toString()
    }

    private fun nodeLabel(node: SemanticsNode): String {
        val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty().trim()
        if (text.isNotEmpty()) return text
        val desc = node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty().trim()
        if (desc.isNotEmpty()) return desc
        return node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
    }

    private fun isAllowlisted(label: String, extraAllow: Set<String>): Boolean {
        val norm = label.trim().lowercase()
        if (norm.isEmpty()) return true
        if (norm in defaultAllowExact || norm in extraAllow) return true
        return defaultAllowPatterns.any { it.containsMatchIn(label.trim()) }
    }

    /**
     * Dynamically discovers every enabled clickable node currently rendered and activates
     * each one with either jittered touch (`down -> moveBy(3f, 2f) -> up`) or TV semantics
     * click, asserting every non-allowlisted control produces a semantics or state delta.
     */
    fun crawlAllButtons(
        rule: ComposeContentTestRule,
        screenName: String,
        mode: DynamicButtonCrawlMode,
        stateProbe: () -> String,
        allowlist: Set<String> = emptySet(),
        resetBetweenClicks: (() -> Unit)? = null,
        maxControls: Int = 40,
    ): DynamicButtonCrawlResult {
        rule.waitForIdle()
        val matcher = hasClickAction() and isEnabled()
        val extraAllow = allowlist.map { it.trim().lowercase() }.toSet()
        val initialNodes = rule.onAllNodes(matcher, useUnmergedTree = false).fetchSemanticsNodes()
        val targets = initialNodes.mapNotNull { node ->
            val label = nodeLabel(node)
            val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
            // Ignore full-screen scrim backdrops whose click box covers the entire viewport.
            val bounds = node.boundsInRoot
            val isGiantScrim = label.isEmpty() && bounds.width > 300f && bounds.height > 400f
            if (isGiantScrim) null else Triple(label, tag, node.id)
        }.distinctBy { "${it.first}#${it.second}" }

        val findings = mutableListOf<DynamicButtonFinding>()
        var clicked = 0
        var skipped = 0

        for ((label, tag, _) in targets.take(maxControls)) {
            if (isAllowlisted(label, extraAllow)) {
                skipped += 1
                continue
            }
            resetBetweenClicks?.invoke()
            rule.waitForIdle()
            val candidate = rule.onAllNodes(matcher, useUnmergedTree = false)
                .fetchSemanticsNodes()
                .firstOrNull { nodeLabel(it) == label && it.config.getOrNull(SemanticsProperties.TestTag).orEmpty() == tag }
                ?: continue
            val beforeSem = semanticsFingerprint(rule)
            val beforeState = stateProbe()

            val nodeInteraction = rule.onNode(
                SemanticsMatcher("target:$label#$tag") { it.id == candidate.id },
                useUnmergedTree = false,
            )
            when (mode) {
                DynamicButtonCrawlMode.TOUCH_JITTER -> {
                    nodeInteraction.performTouchInput {
                        down(center)
                        moveBy(Offset(3f, 2f))
                        up()
                    }
                }
                DynamicButtonCrawlMode.TV_DPAD -> {
                    nodeInteraction.performSemanticsAction(SemanticsActions.OnClick)
                }
            }
            rule.waitForIdle()

            val afterSem = semanticsFingerprint(rule)
            val afterState = stateProbe()
            clicked += 1
            if (afterSem == beforeSem && afterState == beforeState) {
                findings.add(
                    DynamicButtonFinding(
                        screen = screenName,
                        label = label,
                        testTag = tag,
                        reason = "NO_OP under $mode (no semantics or state delta)",
                    ),
                )
            }
        }
        return DynamicButtonCrawlResult(
            screen = screenName,
            discovered = targets.size,
            clicked = clicked,
            skippedAllowlist = skipped,
            findings = findings,
        )
    }

    fun assertNoFindings(result: DynamicButtonCrawlResult) {
        if (result.findings.isNotEmpty()) {
            val details = result.findings.joinToString("\n") {
                "  [NO_OP] screen=${it.screen} label='${it.label}' tag='${it.testTag}' (${it.reason})"
            }
            throw AssertionError(
                "Dynamic button audit failed on '${result.screen}' (${result.findings.size}/${result.clicked} clicked):\n$details",
            )
        }
    }
}

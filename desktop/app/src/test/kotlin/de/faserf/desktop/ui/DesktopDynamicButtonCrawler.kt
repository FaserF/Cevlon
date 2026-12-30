// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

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

data class DesktopButtonFinding(
    val screen: String,
    val label: String,
    val testTag: String,
    val reason: String,
)

data class DesktopButtonCrawlResult(
    val screen: String,
    val discovered: Int,
    val clicked: Int,
    val skipped: Int,
    val findings: List<DesktopButtonFinding>,
)

object DesktopDynamicButtonCrawler {
    private val defaultAllowExact = setOf("ok", "version", "build")
    private val defaultAllowPatterns = listOf(
        Regex("^v?\\d+\\.\\d+\\.\\d+"),
        Regex("^\\d{1,2}:\\d{2}(\\s*[AP]M)?$"),
        Regex("^Copyright\\b"),
        Regex("(?i)\\b(logout|sign out|delete|remove|reset|purge|factory|wipe|uninstall|open in browser|github|docs)\\b"),
    )

    private fun fingerprint(rule: ComposeContentTestRule): String {
        val roots = rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()
        val sb = StringBuilder()
        fun walk(node: SemanticsNode, depth: Int) {
            val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
            val desc = node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
            val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
            val sel = node.config.getOrNull(SemanticsProperties.Selected)
            val tog = node.config.getOrNull(SemanticsProperties.ToggleableState)
            sb.append(depth).append(':').append(tag).append('|').append(text).append('|')
                .append(desc).append('|').append(sel).append('|').append(tog).append(';')
            node.children.forEach { walk(it, depth + 1) }
        }
        roots.forEach { walk(it, 0) }
        return sb.toString()
    }

    private fun labelOf(node: SemanticsNode): String {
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

    fun crawlAllButtons(
        rule: ComposeContentTestRule,
        screenName: String,
        stateProbe: () -> String,
        allowlist: Set<String> = emptySet(),
        resetRoute: (() -> Unit)? = null,
        maxControls: Int = 20,
        usePointerJitter: Boolean = true,
    ): DesktopButtonCrawlResult {
        rule.waitForIdle()
        val matcher = hasClickAction() and isEnabled()
        val extraAllow = allowlist.map { it.trim().lowercase() }.toSet()
        val targets = rule.onAllNodes(matcher, useUnmergedTree = false)
            .fetchSemanticsNodes()
            .mapNotNull { n ->
                val label = labelOf(n)
                val tag = n.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
                val alreadySelected = n.config.getOrNull(SemanticsProperties.Selected) == true
                if (alreadySelected) return@mapNotNull null
                if (label.isEmpty() && n.boundsInRoot.width > 400f && n.boundsInRoot.height > 400f) null
                else Triple(label, tag, n.id)
            }
            .distinctBy { "${it.first}#${it.second}" }

        val findings = mutableListOf<DesktopButtonFinding>()
        var clicked = 0
        var skipped = 0

        for ((label, tag, _) in targets.take(maxControls)) {
            if (isAllowlisted(label, extraAllow)) {
                skipped += 1
                continue
            }
            resetRoute?.invoke()
            rule.waitForIdle()
            val candidate = rule.onAllNodes(matcher, useUnmergedTree = false)
                .fetchSemanticsNodes()
                .firstOrNull { labelOf(it) == label && it.config.getOrNull(SemanticsProperties.TestTag).orEmpty() == tag }
                ?: continue
            val beforeSem = fingerprint(rule)
            val beforeState = stateProbe()
            val node = rule.onNode(
                SemanticsMatcher("target:$label#$tag") { it.id == candidate.id },
                useUnmergedTree = false,
            )
            if (usePointerJitter) {
                runCatching {
                    node.performTouchInput {
                        down(center)
                        moveBy(Offset(2f, 2f))
                        up()
                    }
                }.onFailure {
                    node.performSemanticsAction(SemanticsActions.OnClick)
                }
            } else {
                node.performSemanticsAction(SemanticsActions.OnClick)
            }
            rule.waitForIdle()
            val afterSem = fingerprint(rule)
            val afterState = stateProbe()
            clicked += 1
            if (afterSem == beforeSem && afterState == beforeState) {
                findings.add(
                    DesktopButtonFinding(
                        screen = screenName,
                        label = label,
                        testTag = tag,
                        reason = "NO_OP (no semantics or controller state delta)",
                    ),
                )
            }
        }
        return DesktopButtonCrawlResult(screenName, targets.size, clicked, skipped, findings)
    }
}

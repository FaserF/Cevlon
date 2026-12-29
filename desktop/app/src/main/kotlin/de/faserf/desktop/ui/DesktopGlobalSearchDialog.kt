// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.DesktopAnimatedClearButton
import de.faserf.desktop.shell.DesktopEdgeBumpDirection
import de.faserf.desktop.shell.desktopEdgeBump
import de.faserf.desktop.shell.desktopEmptyBackspaceDetector
import de.faserf.desktop.shell.desktopRejectShake
import de.faserf.desktop.shell.rememberDesktopEdgeBumpState
import de.faserf.desktop.shell.rememberDesktopRejectShakeState
import de.faserf.desktop.shell.rememberEffectiveDesktopMotionMode
import de.faserf.desktop.search.DesktopUniversalSearchFactory
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.search.QueryIntentRouter
import de.faserf.search.SearchActionKind
import de.faserf.search.SearchScope
import de.faserf.search.SubCommandParser
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchState

private val DESKTOP_SCOPES = listOf(
    SearchScope.ALL,
    SearchScope.APPS,
    SearchScope.MEDIA,
    SearchScope.MUSIC,
    SearchScope.INTEGRATIONS,
    SearchScope.SYSTEM,
    SearchScope.SCRUM,
    SearchScope.HERMES,
)

/**
 * Unified Desktop Global Search modal (`Ctrl+K`) powered by `de.faserf:universal-search-engine`.
 * Enforces 4-char / 280ms external gating (2-char / 200ms on explicit `/cmd`), Cusm bilingual
 * scoring, slash command palette, Top Hit highlight, and keyboard navigation (`↑/↓`/`Enter`/`Esc`).
 */
@Composable
fun DesktopGlobalSearchDialog(
    controller: DesktopAppController,
    onDismiss: () -> Unit,
) {
    val state by controller.state.collectAsState()
    val focusRequester = remember { FocusRequester() }
    val personalizer = remember { DesktopUniversalSearchFactory.loadPersonalizer() }
    val engine = remember(controller, personalizer) {
        DesktopUniversalSearchFactory.build(controller, personalizer, onDismiss)
    }

    var query by remember { mutableStateOf("") }
    var activeScope by remember { mutableStateOf(SearchScope.ALL) }
    var searchState by remember { mutableStateOf(UniversalSearchState()) }
    var activeIndex by remember { mutableIntStateOf(0) }
    val motionMode = rememberEffectiveDesktopMotionMode()
    val shakeState = rememberDesktopRejectShakeState()
    val edgeBumpState = rememberDesktopEdgeBumpState()

    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    LaunchedEffect(query, activeScope, state.cinemaItems.size, state.musicTracks.size) {
        if (query.isBlank() && activeScope == SearchScope.ALL) {
            searchState = UniversalSearchState()
            activeIndex = 0
            return@LaunchedEffect
        }
        engine.searchStream(query, activeScope).collect { next ->
            searchState = next
            activeIndex = 0
        }
    }

    val flatItems = remember(searchState) {
        buildList {
            searchState.topHit?.let(::add)
            searchState.sections.forEach { addAll(it.items) }
        }
    }
    val actionRec = remember(query, searchState) {
        QueryIntentRouter.recommend(
            rawQuery = query,
            cleanQuery = searchState.parsed.cleanQuery,
            scope = if (searchState.parsed.isExplicitCommand) searchState.parsed.scope else activeScope,
            isExplicitCommand = searchState.parsed.isExplicitCommand,
            hasLocalResults = flatItems.isNotEmpty(),
            isLoadingLive = searchState.isLoadingLive,
        )
    }

    fun selectItem(item: UniversalSearchItem?) {
        item ?: return
        personalizer.recordSelection(item, searchState.parsed.cleanQuery)
        item.onPrimaryAction()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("desk_ui_universal_search_title"), fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .animateContentSize(spring(dampingRatio = 0.78f, stiffness = 420f))
                    .desktopEdgeBump(edgeBumpState, motionMode),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(tr("desk_ui_universal_search_hint")) },
                    singleLine = true,
                    trailingIcon = {
                        DesktopAnimatedClearButton(
                            visible = query.isNotEmpty(),
                            onClick = { query = "" },
                            mode = motionMode,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .desktopRejectShake(shakeState, motionMode)
                        .desktopEmptyBackspaceDetector(
                            isEmpty = { query.isEmpty() },
                            onEmptyBackspace = { shakeState.trigger(motionMode) },
                        )
                        .onPreviewKeyEvent { ev ->
                            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (ev.key) {
                                Key.Escape -> { onDismiss(); true }
                                Key.DirectionDown -> {
                                    if (flatItems.isEmpty() || activeIndex >= flatItems.lastIndex) {
                                        edgeBumpState.bump(DesktopEdgeBumpDirection.DOWN, motionMode)
                                    } else {
                                        activeIndex = (activeIndex + 1).coerceAtMost(flatItems.lastIndex)
                                    }
                                    true
                                }
                                Key.DirectionUp -> {
                                    if (flatItems.isEmpty() || activeIndex <= 0) {
                                        edgeBumpState.bump(DesktopEdgeBumpDirection.UP, motionMode)
                                    } else {
                                        activeIndex = (activeIndex - 1).coerceAtLeast(0)
                                    }
                                    true
                                }
                                Key.Enter -> {
                                    val target = flatItems.getOrNull(activeIndex)
                                    if (target == null) shakeState.trigger(motionMode) else selectItem(target)
                                    true
                                }
                                else -> false
                            }
                        },
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(DESKTOP_SCOPES, key = { it.id }) { scope ->
                        ProviderPill(scope.label(german = false), activeScope == scope) { activeScope = scope }
                    }
                }
                if (searchState.parsed.showCommandPalette) {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(SubCommandParser.matchingHints(query), key = { it.command }) { hint ->
                            GlassCard(modifier = Modifier.fillMaxWidth(), onClick = { query = "${hint.command} " }) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(hint.command, fontWeight = FontWeight.Bold, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodySmall)
                                    Text(hint.description(german = false), color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                } else if (flatItems.isEmpty()) {
                    Text(
                        if (query.isBlank()) "Type to search locally or use /commands."
                        else if (searchState.isLoadingLive) "Searching live backends…"
                        else "No matching results.",
                        color = DesktopColors.TextMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    LazyColumn(modifier = Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(flatItems, key = { _, it -> it.id }) { idx, item ->
                            val isTop = idx == 0 && searchState.topHit?.id == item.id
                            GlassCard(modifier = Modifier.fillMaxWidth(), onClick = { selectItem(item) }) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (isTop) "★ ${item.title}" else item.title,
                                            color = DesktopColors.TextPrimary,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = if (idx == activeIndex || isTop) FontWeight.Bold else FontWeight.SemiBold,
                                        )
                                        Text(
                                            text = listOfNotNull(item.badge, item.subtitle.takeIf { it.isNotBlank() }).joinToString(" · "),
                                            color = DesktopColors.TextMuted,
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    }
                                    TextButton(onClick = { selectItem(item) }) { Text(tr("desk_ui_open")) }
                                }
                            }
                        }
                    }
                }
                if (actionRec.showBar) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        actionRec.allActions.forEach { kind ->
                            val label = when (kind) {
                                SearchActionKind.HA_ASSIST -> "HA Assist"
                                SearchActionKind.GOOGLE_AI -> "Google AI"
                                SearchActionKind.GOOGLE_WEB -> "Web"
                                SearchActionKind.GEMINI -> "Gemini"
                                SearchActionKind.HERMES_CHAT -> "Hermes"
                            }
                            ProviderPill(label, kind == actionRec.primary) {
                                if (kind == SearchActionKind.HERMES_CHAT) controller.navigate(DesktopRoute.AGENTS)
                                onDismiss()
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = flatItems.isNotEmpty(), onClick = { selectItem(flatItems.getOrNull(activeIndex)) }) {
                Text(tr("desk_search"))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("desk_close")) } },
    )
}

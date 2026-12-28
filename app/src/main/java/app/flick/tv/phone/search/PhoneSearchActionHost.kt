// SPDX-License-Identifier: MIT
package app.flick.tv.phone.search

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.search.InlineHaAssistSheetCard
import de.faserf.search.QueryIntentRouter
import de.faserf.search.SearchScope
import de.faserf.search.SmartContextualActionBar
import de.faserf.search.UniversalSearchState
import kotlinx.coroutines.CoroutineScope

/** Hosts the native inline HA Assist sheet & smart contextual action bar for Phone Drawer Search. */
@Composable
internal fun PhoneSearchAssistAndActionHost(
    context: Context,
    scope: CoroutineScope,
    ecoCfg: FaserfRuntimeConfig,
    searchQuery: String,
    universalState: UniversalSearchState,
    activeChipScope: SearchScope,
    german: Boolean,
    reducedMotion: Boolean,
    onGoogleAi: (String) -> Unit,
    onGoogleWeb: (String) -> Unit,
    onGemini: (String) -> Unit,
    onHermesChat: (String) -> Unit,
    onHideKeyboard: () -> Unit,
    assistCoord: PhoneContextAndAssistCoordinator = remember(context, scope) {
        PhoneContextAndAssistCoordinator(context, scope) { ecoCfg }
    },
) {
    val actionRec = QueryIntentRouter.recommend(
        rawQuery = searchQuery,
        cleanQuery = universalState.parsed.cleanQuery,
        scope = if (universalState.parsed.isExplicitCommand) universalState.parsed.scope else activeChipScope,
        isExplicitCommand = universalState.parsed.isExplicitCommand,
        hasLocalResults = !universalState.isEmpty,
        isLoadingLive = universalState.isLoadingLive,
    )
    val q = universalState.parsed.cleanQuery.ifBlank { searchQuery }
    InlineHaAssistSheetCard(
        visible = assistCoord.assistState.visible,
        transcript = assistCoord.assistState.transcript,
        replyText = assistCoord.assistState.replyText,
        isProcessing = assistCoord.assistState.isProcessing,
        errorText = assistCoord.assistState.errorText,
        affectedEntities = assistCoord.assistState.affectedEntities,
        ttsEnabled = assistCoord.assistState.ttsEnabled,
        german = german,
        reducedMotion = reducedMotion,
        onToggleTts = assistCoord::toggleTts,
        onDismiss = assistCoord::dismissAssist,
        onContinueHermes = {
            assistCoord.dismissAssist()
            onHermesChat(assistCoord.assistState.transcript.ifBlank { searchQuery })
        },
        onAskGemini = {
            assistCoord.dismissAssist()
            onHideKeyboard()
            onGemini(assistCoord.assistState.transcript.ifBlank { searchQuery })
        },
    )
    SmartContextualActionBar(
        recommendation = actionRec,
        german = german,
        reducedMotion = reducedMotion,
        onHaAssist = { onHideKeyboard(); assistCoord.runHaAssist(q, german) },
        onGoogleAi = { onHideKeyboard(); onGoogleAi(q) },
        onGoogleWeb = { onHideKeyboard(); onGoogleWeb(q) },
        onGemini = { onHideKeyboard(); onGemini(q) },
        onHermesChat = { onHideKeyboard(); onHermesChat(searchQuery) },
    )
}

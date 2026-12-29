// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.flick.tv.phone.DiscoverAndSmartSpaceStore
import app.flick.tv.phone.DiscoverConfig
import app.flick.tv.ui.components.ConfigureFeaturePromptDialog
import app.flick.tv.ui.components.FEATURE_DISABLED_ALPHA
import app.flick.tv.ui.components.FeatureUnavailableBadge
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.FeatureAvailability
import de.faserf.common.news.NewsArticle
import de.faserf.ecosystem.ha.HaLiveEntity

@Composable
internal fun DiscoverUnavailableModuleCard(
    title: String,
    availability: FeatureAvailability,
    german: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = FEATURE_DISABLED_ALPHA),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            FeatureUnavailableBadge(hint = availability.localizedHint(german))
        }
    }
}

@Composable
internal fun DiscoverDashboardOverlays(
    context: Context,
    store: DiscoverAndSmartSpaceStore,
    personalizationStore: NewsPersonalizationStore,
    discoverCfg: DiscoverConfig,
    affinityProfile: NewsAffinityProfile,
    haEntities: List<HaLiveEntity>,
    ecoConfig: FaserfRuntimeConfig?,
    german: Boolean,
    showStudio: Boolean,
    showQuickInterests: Boolean,
    configurePrompt: FeatureAvailability?,
    readerArticle: NewsArticle?,
    onDismissStudio: () -> Unit,
    onDismissQuickInterests: () -> Unit,
    onDismissConfigurePrompt: () -> Unit,
    onConfigureSection: ((String) -> Unit)?,
    onFallbackOpenHome: () -> Unit,
    onHideUnavailable: (() -> Unit)?,
    onMuteSource: (String) -> Unit,
    onDismissReader: () -> Unit,
) {
    if (showStudio) {
        DiscoverStudioSheet(store = store, haEntities = haEntities, german = german, onDismiss = onDismissStudio)
    }
    if (showQuickInterests) {
        DiscoverQuickInterestsSheet(store = store, german = german, onDismiss = onDismissQuickInterests)
    }
    configurePrompt?.let { target ->
        ConfigureFeaturePromptDialog(
            availability = target,
            isGerman = german,
            isTv = false,
            onConfigureNow = { sec -> onConfigureSection?.invoke(sec) ?: onFallbackOpenHome() },
            onToggleHideUnavailable = { onHideUnavailable?.invoke() },
            onDismiss = onDismissConfigurePrompt,
        )
    }
    readerArticle?.let { art ->
        val isBookmarked = discoverCfg.bookmarkedArticles.any { it.url == art.url }
        NewsArticleReaderSheet(
            article = art,
            isBookmarked = isBookmarked,
            german = german,
            ecoConfig = ecoConfig,
            isLiked = art.url in affinityProfile.likedUrls,
            isDisliked = art.url in affinityProfile.dislikedUrls,
            onToggleLike = {
                val ok = personalizationStore.toggleLike(art)
                Toast.makeText(context, if (ok) (if (german) "Mehr davon" else "More like this") else (if (german) "Entfernt" else "Removed"), Toast.LENGTH_SHORT).show()
            },
            onToggleDislike = {
                val ok = personalizationStore.toggleDislike(art)
                Toast.makeText(context, if (ok) (if (german) "Weniger davon" else "Less like this") else (if (german) "Entfernt" else "Removed"), Toast.LENGTH_SHORT).show()
            },
            onToggleBookmark = {
                store.toggleBookmark(art)
                personalizationStore.recordBookmark(art)
            },
            onMuteSource = { src ->
                onMuteSource(src)
                onDismissReader()
            },
            onDismiss = onDismissReader,
        )
    }
}

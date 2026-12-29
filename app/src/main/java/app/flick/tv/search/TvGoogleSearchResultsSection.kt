// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.flick.tv.apps.AppEntry
import app.flick.tv.home.AppCard
import de.faserf.search.SearchScope
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchState

internal val TV_SEARCH_SCOPES = listOf(
    SearchScope.ALL, SearchScope.APPS, SearchScope.SMART_HOME, SearchScope.MEDIA, SearchScope.MUSIC,
    SearchScope.FILES, SearchScope.SCRUM, SearchScope.HERMES, SearchScope.INTEGRATIONS, SearchScope.STORE, SearchScope.SETTINGS, SearchScope.AI,
)

internal val QUICK_SUGGESTIONS = listOf("YouTube", "Netflix", "Jellyfin", "Spotify", "Settings", "Lights")

internal fun LazyListScope.tvGoogleSearchResultsSection(
    searchState: UniversalSearchState,
    query: String,
    german: Boolean,
    ambientGlow: Color,
    topResultFocus: FocusRequester,
    onExecuteItem: (UniversalSearchItem) -> Unit,
) {
    if (searchState.isAiAnswering || !searchState.aiInlineAnswer.isNullOrBlank()) {
        item(key = "tv_ai_answer") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0x287C3AED))
                    .border(1.dp, Color(0x66A78BFA), RoundedCornerShape(20.dp))
                    .padding(18.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(38.dp).clip(CircleShape).background(Color(0x38A78BFA)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.AutoAwesome, null, tint = Color(0xFFC4B5FD), modifier = Modifier.size(20.dp))
                }
                if (searchState.isAiAnswering && searchState.aiInlineAnswer.isNullOrBlank()) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color(0xFFC4B5FD), strokeWidth = 2.dp)
                } else {
                    Text(searchState.aiInlineAnswer.orEmpty(), fontSize = 14.5.sp, lineHeight = 20.sp, color = Color.White)
                }
            }
        }
    }

    searchState.topHit?.let { top ->
        item(key = "tv_top_hit") {
            SectionTitle(if (german) "Top-Treffer" else "Top Match", null)
            Spacer(Modifier.height(10.dp))
            TvSearchHeroMatchCard(
                item = top,
                actionLabel = if (german) "Öffnen" else "Open",
                onClick = { onExecuteItem(top) },
                modifier = Modifier.focusRequester(topResultFocus),
            )
        }
    }

    if (searchState.isLoadingLive && searchState.sections.isEmpty()) {
        item(key = "tv_loading") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), color = ambientGlow, strokeWidth = 2.dp)
                Text(if (german) "Suche läuft..." else "Searching...", style = MaterialTheme.typography.bodyMedium, color = Color(0xCBD5E1FF))
            }
        }
    } else if (!searchState.isLoadingLive && searchState.isEmpty) {
        item(key = "tv_empty") { TvSearchEmptyCard(german, query, ambientGlow) }
    }

    items(searchState.sections, key = { it.scope.name }) { section ->
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionTitle(section.title, section.totalAvailableCount)
            if (section.scope == SearchScope.MEDIA || section.scope == SearchScope.MUSIC) {
                de.faserf.search.UniversalSearchMediaRail(
                    items = section.items,
                    isSquareArtwork = section.scope == SearchScope.MUSIC,
                    onSelect = { onExecuteItem(it) },
                    artworkContent = { mediaItem, imgMod ->
                        coil.compose.AsyncImage(
                            model = mediaItem.imageUrl,
                            contentDescription = mediaItem.title,
                            contentScale = ContentScale.Crop,
                            modifier = imgMod,
                        )
                    },
                )
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(section.items, key = { it.id }) { item ->
                        val appEntry = item.payload as? AppEntry
                        if (section.scope == SearchScope.APPS && appEntry != null) {
                            AppCard(
                                app = appEntry,
                                compact = false,
                                tileWidth = 148.dp,
                                showFocusedLabel = true,
                                onClick = { onExecuteItem(item) },
                                onLongClick = null,
                            )
                        } else {
                            TvSearchResultCard(item = item, onClick = { onExecuteItem(item) })
                        }
                    }
                }
            }
        }
    }
}

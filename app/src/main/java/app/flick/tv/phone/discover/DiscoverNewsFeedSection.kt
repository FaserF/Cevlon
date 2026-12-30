// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.news.DirectPublisherRssCatalog
import de.faserf.common.news.GoogleNewsRssEngine
import de.faserf.common.news.NewsArticle
import de.faserf.common.news.NewsTopic
import de.faserf.widgetui.FaserfWidgetSurface
import de.faserf.widgetui.WidgetStyleResolver

internal const val NEWS_FILTER_FOR_YOU = "FOR_YOU"
internal const val NEWS_FILTER_ALL = "ALL"
internal const val NEWS_FILTER_SAVED = "SAVED"

/**
 * Editorial magazine news feed powered by Direct Publisher RSS feeds:
 * - Full-bleed 16:9 Hero Story Card with scrim, favicon, read time & personalization rationale
 * - Crisp 88dp thumbnail Magazine Cards (tasteful topic gradient only when image missing)
 * - Decluttered footer: source + age + Bookmark, Share, and `⋮` overflow (More/Less/Mute)
 */
@Composable
internal fun DiscoverNewsFeedSection(
    articles: List<NewsArticle>,
    bookmarkedArticles: List<NewsArticle>,
    topics: List<NewsTopic>,
    customQueries: List<String>,
    selectedFilter: String,
    isLoading: Boolean,
    german: Boolean,
    compact: Boolean,
    onSelectFilter: (String) -> Unit,
    onOpenArticle: (NewsArticle) -> Unit,
    onToggleBookmark: (NewsArticle) -> Unit,
    onShareArticle: (NewsArticle) -> Unit,
    onMuteSource: (String) -> Unit,
    modifier: Modifier = Modifier,
    likedUrls: Set<String> = emptySet(),
    dislikedUrls: Set<String> = emptySet(),
    onToggleLike: ((NewsArticle) -> Unit)? = null,
    onToggleDislike: ((NewsArticle) -> Unit)? = null,
    onOpenInterests: (() -> Unit)? = null,
    ecoConfig: FaserfRuntimeConfig? = null,
) {
    val cs = MaterialTheme.colorScheme
    val bookmarkedUrls = remember(bookmarkedArticles) { bookmarkedArticles.map { it.url }.toSet() }
    val filtered = remember(articles, bookmarkedArticles, selectedFilter) {
        when (selectedFilter) {
            NEWS_FILTER_FOR_YOU, NEWS_FILTER_ALL -> articles
            NEWS_FILTER_SAVED -> bookmarkedArticles
            else -> articles.filter { it.topicId.equals(selectedFilter, ignoreCase = true) }
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Rounded.Newspaper, null, tint = cs.primary, modifier = Modifier.size(18.dp))
            Text(
                text = if (german) "Deine Stories & Feeds" else "Your Stories & Feeds",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )
            if (isLoading) {
                Text(
                    text = if (german) "· Aktualisiere…" else "· Updating…",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.primary,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(selected = selectedFilter == NEWS_FILTER_FOR_YOU, onClick = { onSelectFilter(NEWS_FILTER_FOR_YOU) }, label = { Text(if (german) "Für dich" else "For You") })
            FilterChip(selected = selectedFilter == NEWS_FILTER_ALL, onClick = { onSelectFilter(NEWS_FILTER_ALL) }, label = { Text(if (german) "Alle" else "All") })
            topics.forEach { t ->
                FilterChip(selected = selectedFilter.equals(t.id, true), onClick = { onSelectFilter(t.id) }, label = { Text(t.displayLabel(german)) })
            }
            if (bookmarkedArticles.isNotEmpty()) {
                FilterChip(selected = selectedFilter == NEWS_FILTER_SAVED, onClick = { onSelectFilter(NEWS_FILTER_SAVED) }, label = { Text("${if (german) "Merkliste" else "Saved"} (${bookmarkedArticles.size})") })
            }
            if (onOpenInterests != null) {
                AssistChip(onClick = onOpenInterests, leadingIcon = { Icon(Icons.Rounded.Tune, null, modifier = Modifier.size(16.dp)) }, label = { Text(if (german) "Interessen" else "Interests") })
            }
        }

        if (filtered.isEmpty()) {
            FaserfWidgetSurface(modifier = Modifier.fillMaxWidth()) { _, _ ->
                Text(
                    text = if (isLoading) (if (german) "Lade direkte Feeds…" else "Loading direct feeds…")
                    else (if (german) "Noch keine Stories in dieser Auswahl." else "No stories in this filter yet."),
                    color = cs.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            return@Column
        }

        val hero = filtered.first()
        EditorialHeroStoryCard(
            article = hero,
            isBookmarked = hero.url in bookmarkedUrls,
            isLiked = hero.url in likedUrls,
            german = german,
            onOpen = { onOpenArticle(hero) },
            onToggleBookmark = { onToggleBookmark(hero) },
            onShare = { onShareArticle(hero) },
            onToggleLike = onToggleLike?.let { cb -> { cb(hero) } },
            onToggleDislike = onToggleDislike?.let { cb -> { cb(hero) } },
            onMute = { onMuteSource(hero.sourceName) },
            ecoConfig = ecoConfig,
        )

        filtered.drop(1).take(if (compact) 6 else 12).forEach { art ->
            MagazineStoryCard(
                article = art,
                isBookmarked = art.url in bookmarkedUrls,
                german = german,
                onOpen = { onOpenArticle(art) },
                onToggleBookmark = { onToggleBookmark(art) },
                onShare = { onShareArticle(art) },
                onToggleLike = onToggleLike?.let { cb -> { cb(art) } },
                onToggleDislike = onToggleDislike?.let { cb -> { cb(art) } },
                onMute = { onMuteSource(art.sourceName) },
                ecoConfig = ecoConfig,
            )
        }
    }
}

@Composable
private fun EditorialHeroStoryCard(
    article: NewsArticle,
    isBookmarked: Boolean,
    isLiked: Boolean,
    german: Boolean,
    onOpen: () -> Unit,
    onToggleBookmark: () -> Unit,
    onShare: () -> Unit,
    onToggleLike: (() -> Unit)?,
    onToggleDislike: (() -> Unit)?,
    onMute: () -> Unit,
    ecoConfig: FaserfRuntimeConfig? = null,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val topicAccent = remember(article.topicId) {
        WidgetStyleResolver.parseHexColor(DirectPublisherRssCatalog.topicAccentHex(article.topicId), Color(0xFF38BDF8))
    }
    var imageFailed by remember(article.imageUrl) { mutableStateOf(false) }
    val showImage = article.imageUrl.isNotBlank() && !imageFailed
    val badgeText = when {
        article.isBreaking -> if (german) "EILMELDUNG" else "BREAKING"
        article.reasonLabel.isNotBlank() -> article.reasonLabel
        else -> NewsTopic.fromId(article.topicId)?.displayLabel(german).orEmpty()
    }

    FaserfWidgetSurface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
        healthAccent = topicAccent,
        isHero = true,
    ) { _, accent ->
        if (showImage) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Brush.linearGradient(listOf(accent.copy(alpha = 0.28f), Color(0xFF0F172A)))),
            ) {
                AsyncImage(
                    model = ImageRequest.Builder(ctx).data(article.imageUrl).crossfade(true).build(),
                    contentDescription = article.title,
                    contentScale = ContentScale.Crop,
                    onError = { imageFailed = true },
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xAA0B1020), Color(0xE60B1020)))),
                )
                if (badgeText.isNotBlank()) {
                    Text(
                        text = badgeText,
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (article.isBreaking) Color(0xFFDC2626) else cs.primaryContainer.copy(alpha = 0.92f))
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }
                Text(
                    text = article.title,
                    color = Color.White,
                    fontSize = 17.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomStart).padding(12.dp),
                )
            }
        } else {
            // Typographic editorial card when imageUrl is missing or fails to load (no empty 16:9 box).
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (badgeText.isNotBlank()) {
                    Text(
                        text = badgeText,
                        color = if (article.isBreaking) Color(0xFFFCA5A5) else cs.onSecondaryContainer,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (article.isBreaking) Color(0xFF7F1D1D).copy(alpha = 0.72f) else cs.secondaryContainer.copy(alpha = 0.80f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                Text(
                    text = article.title,
                    color = cs.onSurface,
                    fontSize = 17.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (article.summary.isNotBlank()) {
            Text(article.summary, color = cs.onSurfaceVariant, fontSize = 12.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        HeroAutoSummaryPreview(article = article, german = german, ecoConfig = ecoConfig)
        StoryMetaFooter(
            article = article,
            isBookmarked = isBookmarked,
            isLiked = isLiked,
            german = german,
            onToggleBookmark = onToggleBookmark,
            onShare = onShare,
            onToggleLike = onToggleLike,
            onToggleDislike = onToggleDislike,
            onMute = onMute,
        )
    }
}

@Composable
private fun MagazineStoryCard(
    article: NewsArticle,
    isBookmarked: Boolean,
    german: Boolean,
    onOpen: () -> Unit,
    onToggleBookmark: () -> Unit,
    onShare: () -> Unit,
    onToggleLike: (() -> Unit)?,
    onToggleDislike: (() -> Unit)?,
    onMute: () -> Unit,
    ecoConfig: FaserfRuntimeConfig? = null,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val topicAccent = remember(article.topicId) {
        WidgetStyleResolver.parseHexColor(DirectPublisherRssCatalog.topicAccentHex(article.topicId), Color(0xFF38BDF8))
    }
    var imageFailed by remember(article.imageUrl) { mutableStateOf(false) }
    val showImage = article.imageUrl.isNotBlank() && !imageFailed

    FaserfWidgetSurface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
        healthAccent = topicAccent,
    ) { _, accent ->
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (article.isBreaking || article.reasonLabel.isNotBlank()) {
                    Text(
                        text = if (article.isBreaking) (if (german) "EILMELDUNG" else "BREAKING") else article.reasonLabel,
                        color = if (article.isBreaking) Color(0xFFFCA5A5) else cs.primary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
                Text(article.title, color = cs.onSurface, fontSize = 14.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (!showImage && article.summary.isNotBlank()) {
                    Text(article.summary, color = cs.onSurfaceVariant, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (showImage) {
                Box(
                    modifier = Modifier
                        .size(86.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(cs.surfaceContainerHighest.copy(alpha = 0.7f)),
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncImage(
                        model = ImageRequest.Builder(ctx).data(article.imageUrl).crossfade(true).build(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        onError = { imageFailed = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        MagazineInlineTldrRow(article = article, german = german, ecoConfig = ecoConfig)
        StoryMetaFooter(
            article = article,
            isBookmarked = isBookmarked,
            isLiked = false,
            german = german,
            onToggleBookmark = onToggleBookmark,
            onShare = onShare,
            onToggleLike = onToggleLike,
            onToggleDislike = onToggleDislike,
            onMute = onMute,
        )
    }
}

@Composable
private fun StoryMetaFooter(
    article: NewsArticle,
    isBookmarked: Boolean,
    isLiked: Boolean,
    german: Boolean,
    onToggleBookmark: () -> Unit,
    onShare: () -> Unit,
    onToggleLike: (() -> Unit)?,
    onToggleDislike: (() -> Unit)?,
    onMute: () -> Unit,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }
    val rel = remember(article.publishedAtMs, german) { GoogleNewsRssEngine.formatRelativeTime(article.publishedAtMs, german) }
    val favUrl = article.faviconUrl.ifBlank { DirectPublisherRssCatalog.faviconUrlFor(article.url) }
    var faviconFailed by remember(favUrl) { mutableStateOf(false) }
    val monogram = remember(article.sourceName) {
        article.sourceName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "N"
    }
    val readLabel = if (article.readMinutes > 0) " · ${article.readMinutes} min" else ""

    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (favUrl.isNotBlank() && !faviconFailed) {
            AsyncImage(
                model = ImageRequest.Builder(ctx).data(favUrl).crossfade(true).build(),
                contentDescription = null,
                onError = { faviconFailed = true },
                modifier = Modifier.size(16.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)),
            )
        } else {
            Box(
                modifier = Modifier.size(16.dp).clip(CircleShape).background(cs.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(monogram, color = cs.onSecondaryContainer, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        Text(
            text = "${article.sourceName}${if (rel.isNotBlank()) " · $rel" else ""}$readLabel",
            color = cs.onSurfaceVariant,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onToggleBookmark, modifier = Modifier.size(32.dp)) {
            Icon(if (isBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, null, tint = if (isBookmarked) cs.primary else cs.onSurfaceVariant, modifier = Modifier.size(17.dp))
        }
        IconButton(onClick = onShare, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Rounded.Share, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
        }
        Box {
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.MoreVert, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(17.dp))
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                if (onToggleLike != null) {
                    DropdownMenuItem(
                        text = { Text(if (german) "Mehr davon" else "More like this") },
                        leadingIcon = { Icon(Icons.Rounded.ThumbUp, null, tint = if (isLiked) cs.primary else cs.onSurfaceVariant) },
                        onClick = { menuOpen = false; onToggleLike() },
                    )
                }
                if (onToggleDislike != null) {
                    DropdownMenuItem(
                        text = { Text(if (german) "Weniger davon" else "Less like this") },
                        leadingIcon = { Icon(Icons.Rounded.ThumbDown, null) },
                        onClick = { menuOpen = false; onToggleDislike() },
                    )
                }
                DropdownMenuItem(
                    text = { Text(if (german) "${article.sourceName} ausblenden" else "Mute ${article.sourceName}") },
                    leadingIcon = { Icon(Icons.Rounded.VisibilityOff, null) },
                    onClick = { menuOpen = false; onMute() },
                )
            }
        }
    }
}

package org.iptvnator.androidtv.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.CatalogueSort
import org.iptvnator.androidtv.core.model.FavoriteItem
import org.iptvnator.androidtv.core.model.HistoryItem
import org.iptvnator.androidtv.core.model.PlaybackProgress
import org.iptvnator.androidtv.core.storage.LibraryRepository
import org.iptvnator.androidtv.ui.components.PosterCard
import org.iptvnator.androidtv.ui.components.TvLoadingIndicator
import org.iptvnator.androidtv.ui.components.TvStatusMessage
import org.iptvnator.androidtv.ui.components.formatDurationMs
import org.iptvnator.androidtv.ui.components.kindLabel
import org.iptvnator.androidtv.ui.components.redactErrorMessage
import org.iptvnator.androidtv.ui.components.toCatalogueItem

@Composable
fun HomeScreen(
    sourceId: String,
    sourceTitle: String,
    repository: LibraryRepository,
    favorites: List<FavoriteItem>,
    history: List<HistoryItem>,
    progressMap: Map<String, PlaybackProgress>,
    onPlayLive: (item: CatalogueItem, channelList: List<CatalogueItem>, index: Int) -> Unit,
    onOpenDetail: (CatalogueItem) -> Unit,
    onBrowseLive: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isLoading by remember(sourceId) { mutableStateOf(true) }
    var errorMessage by remember(sourceId) { mutableStateOf<String?>(null) }
    var retryToken by remember { mutableIntStateOf(0) }
    var liveItems by remember(sourceId) { mutableStateOf<List<CatalogueItem>>(emptyList()) }
    var movieItems by remember(sourceId) { mutableStateOf<List<CatalogueItem>>(emptyList()) }
    var seriesItems by remember(sourceId) { mutableStateOf<List<CatalogueItem>>(emptyList()) }
    var heroOverride by remember(sourceId) { mutableStateOf<HeroBannerData?>(null) }

    val favoriteKeys = remember(favorites, sourceId) {
        favorites.filter { it.sourceId == sourceId }.map { it.compositeKey }.toSet()
    }
    val sourceFavorites = remember(favorites, sourceId) {
        favorites.filter { it.sourceId == sourceId }.take(16)
    }
    val continueWatching = remember(progressMap, sourceId) {
        progressMap.values
            .filter { it.sourceId == sourceId && it.positionMs >= 5_000L && !it.isFinished }
            .sortedByDescending { it.updatedAtMs }
            .take(16)
    }
    val sourceHistory = remember(history, sourceId) {
        history.filter { it.sourceId == sourceId }.take(16)
    }

    LaunchedEffect(sourceId, retryToken) {
        if (sourceId.isBlank()) {
            isLoading = false
            return@LaunchedEffect
        }
        isLoading = true
        errorMessage = null
        coroutineScope {
            val liveDeferred = async { repository.loadCatalogPage(sourceId, CatalogueKind.LIVE, CatalogueSort.PROVIDER, 0, 16) }
            val movieDeferred = async { repository.loadCatalogPage(sourceId, CatalogueKind.MOVIE, CatalogueSort.RECENT, 0, 16) }
            val seriesDeferred = async { repository.loadCatalogPage(sourceId, CatalogueKind.SERIES, CatalogueSort.RECENT, 0, 16) }
            val favSync = async { repository.loadFavorites(sourceId) }
            val histSync = async { repository.loadHistory(sourceId) }
            val progSync = async { repository.loadContinueWatching(sourceId) }

            val liveRes = liveDeferred.await()
            val movieRes = movieDeferred.await()
            val seriesRes = seriesDeferred.await()
            favSync.await(); histSync.await(); progSync.await()

            liveItems = liveRes.getOrNull()?.items.orEmpty()
            movieItems = movieRes.getOrNull()?.items.orEmpty()
            seriesItems = seriesRes.getOrNull()?.items.orEmpty()

            if (liveRes.isFailure && movieRes.isFailure && seriesRes.isFailure) {
                val err = liveRes.exceptionOrNull() ?: movieRes.exceptionOrNull() ?: seriesRes.exceptionOrNull()
                errorMessage = redactErrorMessage(err?.message)
            }
        }
        isLoading = false
    }

    val defaultHero = remember(sourceTitle, liveItems, movieItems, continueWatching) {
        val leadProgress = continueWatching.firstOrNull()
        val leadMovie = movieItems.firstOrNull()
        val leadLive = liveItems.firstOrNull()
        when {
            leadProgress != null -> HeroBannerData(
                title = leadProgress.name.ifBlank { leadProgress.itemId },
                badge = "Continue Watching",
                metadata = "${kindLabel(leadProgress.kind)} · ${formatDurationMs(leadProgress.positionMs)} watched",
                imageUrl = leadProgress.imageUrl,
                progressFraction = leadProgress.fraction,
                item = leadProgress.toCatalogueItem()
            )
            leadMovie != null -> HeroBannerData(
                title = leadMovie.name,
                badge = "Featured Movie",
                metadata = if (leadMovie.rating.isNotBlank() && leadMovie.rating != "0") "Rating ${leadMovie.rating}" else sourceTitle,
                imageUrl = leadMovie.imageUrl,
                item = leadMovie
            )
            leadLive != null -> HeroBannerData(leadLive.name, "Live TV", sourceTitle, leadLive.imageUrl, item = leadLive)
            else -> HeroBannerData(sourceTitle.ifBlank { "IPTVnator TV" }, "Home", "Select a channel, movie, or series to begin")
        }
    }

    if (sourceId.isBlank()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            TvStatusMessage("No source selected", "Open Settings to choose a playlist or source from your server.")
        }
        return
    }
    if (isLoading && liveItems.isEmpty() && movieItems.isEmpty() && seriesItems.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            TvLoadingIndicator("Loading home shelves…")
        }
        return
    }
    if (errorMessage != null && liveItems.isEmpty() && movieItems.isEmpty() && seriesItems.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            TvStatusMessage("Could not load catalog", errorMessage.orEmpty(), retryLabel = "Retry", onRetry = { retryToken++ })
        }
        return
    }

    val activeHero = heroOverride ?: defaultHero
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item(key = "hero") {
            HomeHeroBanner(
                data = activeHero,
                onPrimaryAction = {
                    val target = activeHero.item
                    if (target == null) onBrowseLive()
                    else if (target.kind == CatalogueKind.LIVE) {
                        val idx = liveItems.indexOfFirst { it.id == target.id }.coerceAtLeast(0)
                        onPlayLive(target, liveItems.ifEmpty { listOf(target) }, idx)
                    } else onOpenDetail(target)
                },
                onBrowseLive = onBrowseLive
            )
        }
        if (continueWatching.isNotEmpty()) {
            item(key = "continue") { ContinueWatchingShelf(continueWatching, { heroOverride = it }, onOpenDetail) }
        }
        if (sourceFavorites.isNotEmpty()) {
            item(key = "favorites") { FavoritesShelf(sourceFavorites, { heroOverride = it }, onPlayLive, onOpenDetail) }
        }
        if (liveItems.isNotEmpty()) {
            item(key = "live") {
                HomeShelf("Live TV", liveItems.size) {
                    itemsIndexed(liveItems, key = { idx, ch -> "live_${idx}_${ch.id}" }) { idx, ch ->
                        PosterCard(
                            title = ch.name, imageUrl = ch.imageUrl, kind = CatalogueKind.LIVE, badge = "LIVE",
                            isFavorite = "$sourceId:live:${ch.id}" in favoriteKeys,
                            cardWidth = 196.dp, aspectRatio = 16f / 9f,
                            onFocusChanged = { if (it) heroOverride = HeroBannerData(ch.name, "Live TV", sourceTitle, ch.imageUrl, item = ch) },
                            onClick = { onPlayLive(ch, liveItems, idx) }
                        )
                    }
                }
            }
        }
        if (movieItems.isNotEmpty()) {
            item(key = "movies") {
                HomeShelf("Recent Movies", movieItems.size) {
                    itemsIndexed(movieItems, key = { idx, m -> "mov_${idx}_${m.id}" }) { _, m ->
                        val meta = if (m.rating.isNotBlank() && m.rating != "0") "Rating ${m.rating}" else sourceTitle
                        PosterCard(
                            title = m.name, imageUrl = m.imageUrl, kind = CatalogueKind.MOVIE, rating = m.rating,
                            isFavorite = "$sourceId:movie:${m.id}" in favoriteKeys,
                            onFocusChanged = { if (it) heroOverride = HeroBannerData(m.name, "Movie", meta, m.imageUrl, item = m) },
                            onClick = { onOpenDetail(m) }
                        )
                    }
                }
            }
        }
        if (seriesItems.isNotEmpty()) {
            item(key = "series") {
                HomeShelf("Recent Series", seriesItems.size) {
                    itemsIndexed(seriesItems, key = { idx, s -> "ser_${idx}_${s.id}" }) { _, s ->
                        val meta = if (s.rating.isNotBlank() && s.rating != "0") "Rating ${s.rating}" else sourceTitle
                        PosterCard(
                            title = s.name, imageUrl = s.imageUrl, kind = CatalogueKind.SERIES, rating = s.rating,
                            isFavorite = "$sourceId:series:${s.id}" in favoriteKeys,
                            onFocusChanged = { if (it) heroOverride = HeroBannerData(s.name, "Series", meta, s.imageUrl, item = s) },
                            onClick = { onOpenDetail(s) }
                        )
                    }
                }
            }
        }
        if (sourceHistory.isNotEmpty()) {
            item(key = "history") { HistoryShelf(sourceHistory, { heroOverride = it }, onPlayLive, onOpenDetail) }
        }
    }
}

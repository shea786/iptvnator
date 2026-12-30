package org.iptvnator.androidtv.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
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
import org.iptvnator.androidtv.ui.state.TvAppViewModel

@Composable
fun HomeScreen(
    sourceId: String,
    sourceTitle: String,
    repository: LibraryRepository,
    favorites: List<FavoriteItem>,
    history: List<HistoryItem>,
    progressMap: Map<String, PlaybackProgress>,
    viewModel: TvAppViewModel,
    focusRestoreToken: Int,
    onPlayLive: (item: CatalogueItem, channelList: List<CatalogueItem>, index: Int) -> Unit,
    onOpenDetail: (CatalogueItem) -> Unit,
    onBrowseLive: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.homeState.collectAsState()
    val mainListState = rememberSavedListState(sourceId, TvAppViewModel.KEY_HOME, viewModel)
    val cwState = rememberSavedListState(sourceId, TvAppViewModel.KEY_HOME_SHELF_CW, viewModel)
    val favState = rememberSavedListState(sourceId, TvAppViewModel.KEY_HOME_SHELF_FAV, viewModel)
    val liveState = rememberSavedListState(sourceId, TvAppViewModel.KEY_HOME_SHELF_LIVE, viewModel)
    val movieState = rememberSavedListState(sourceId, TvAppViewModel.KEY_HOME_SHELF_MOVIE, viewModel)
    val seriesState = rememberSavedListState(sourceId, TvAppViewModel.KEY_HOME_SHELF_SERIES, viewModel)
    val histState = rememberSavedListState(sourceId, TvAppViewModel.KEY_HOME_SHELF_HIST, viewModel)
    val heroPrimaryFocus = remember { FocusRequester() }
    val restoreItemFocus = remember { FocusRequester() }
    var lastHandledToken by remember { mutableIntStateOf(0) }
    var initialFocused by remember(sourceId) { mutableStateOf(false) }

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
    val hasContent = state.liveItems.isNotEmpty() || state.movieItems.isNotEmpty() || state.seriesItems.isNotEmpty()

    PersistScrollPosition(mainListState, TvAppViewModel.KEY_HOME, viewModel, hasContent)
    PersistScrollPosition(cwState, TvAppViewModel.KEY_HOME_SHELF_CW, viewModel, continueWatching.isNotEmpty())
    PersistScrollPosition(favState, TvAppViewModel.KEY_HOME_SHELF_FAV, viewModel, sourceFavorites.isNotEmpty())
    PersistScrollPosition(liveState, TvAppViewModel.KEY_HOME_SHELF_LIVE, viewModel, state.liveItems.isNotEmpty())
    PersistScrollPosition(movieState, TvAppViewModel.KEY_HOME_SHELF_MOVIE, viewModel, state.movieItems.isNotEmpty())
    PersistScrollPosition(seriesState, TvAppViewModel.KEY_HOME_SHELF_SERIES, viewModel, state.seriesItems.isNotEmpty())
    PersistScrollPosition(histState, TvAppViewModel.KEY_HOME_SHELF_HIST, viewModel, sourceHistory.isNotEmpty())

    LaunchedEffect(sourceId, state.reloadKey) {
        if (sourceId.isBlank()) {
            viewModel.updateHome { it.copy(isLoading = false) }
            return@LaunchedEffect
        }
        if (state.isLoadedFor(sourceId)) return@LaunchedEffect
        viewModel.updateHome { it.copy(isLoading = true, errorMessage = null) }
        coroutineScope {
            val liveDef = async { repository.loadCatalogPage(sourceId, CatalogueKind.LIVE, CatalogueSort.PROVIDER, 0, 16) }
            val movieDef = async { repository.loadCatalogPage(sourceId, CatalogueKind.MOVIE, CatalogueSort.RECENT, 0, 16) }
            val seriesDef = async { repository.loadCatalogPage(sourceId, CatalogueKind.SERIES, CatalogueSort.RECENT, 0, 16) }
            val liveRes = liveDef.await()
            val movieRes = movieDef.await()
            val seriesRes = seriesDef.await()
            val err = if (liveRes.isFailure && movieRes.isFailure && seriesRes.isFailure) {
                redactErrorMessage((liveRes.exceptionOrNull() ?: movieRes.exceptionOrNull() ?: seriesRes.exceptionOrNull())?.message)
            } else null
            viewModel.updateHome { prev ->
                prev.copy(
                    loadedSourceId = sourceId,
                    loadedReloadKey = prev.reloadKey,
                    hasLoaded = err == null,
                    isLoading = false,
                    errorMessage = err,
                    liveItems = liveRes.getOrNull()?.items.orEmpty(),
                    movieItems = movieRes.getOrNull()?.items.orEmpty(),
                    seriesItems = seriesRes.getOrNull()?.items.orEmpty()
                )
            }
        }
    }

    val savedFocusKey = viewModel.getLastFocusedKey(TvAppViewModel.KEY_HOME)
    LaunchedEffect(focusRestoreToken, state.isLoading, hasContent, state.errorMessage) {
        if (focusRestoreToken > lastHandledToken && !state.isLoading && (state.isLoadedFor(sourceId) || state.errorMessage != null)) {
            if (hasContent && savedFocusKey != null && savedFocusKey != "hero") {
                val target = locateHomeFocusTarget(
                    savedFocusKey, continueWatching, sourceFavorites,
                    state.liveItems, state.movieItems, state.seriesItems, sourceHistory
                )
                if (target != null) {
                    val (verticalIdx, shelfKey, horizontalIdx) = target
                    if (mainListState.layoutInfo.visibleItemsInfo.none { it.index == verticalIdx }) {
                        mainListState.scrollToItem(verticalIdx)
                    }
                    val shelfState = when (shelfKey) {
                        TvAppViewModel.KEY_HOME_SHELF_CW -> cwState
                        TvAppViewModel.KEY_HOME_SHELF_FAV -> favState
                        TvAppViewModel.KEY_HOME_SHELF_LIVE -> liveState
                        TvAppViewModel.KEY_HOME_SHELF_MOVIE -> movieState
                        TvAppViewModel.KEY_HOME_SHELF_SERIES -> seriesState
                        else -> histState
                    }
                    if (shelfState.layoutInfo.visibleItemsInfo.none { it.index == horizontalIdx }) {
                        shelfState.scrollToItem((horizontalIdx - 1).coerceAtLeast(0))
                    }
                    withFrameNanos { }; withFrameNanos { }
                    if (runCatching { restoreItemFocus.requestFocus() }.isFailure) {
                        runCatching { heroPrimaryFocus.requestFocus() }
                    }
                } else {
                    withFrameNanos { }; withFrameNanos { }
                    runCatching { heroPrimaryFocus.requestFocus() }
                }
            } else {
                withFrameNanos { }; withFrameNanos { }
                runCatching { heroPrimaryFocus.requestFocus() }
            }
            lastHandledToken = focusRestoreToken
            initialFocused = true
        } else if (focusRestoreToken == 0 && !initialFocused && !state.isLoading && hasContent) {
            withFrameNanos { }; withFrameNanos { }
            runCatching { heroPrimaryFocus.requestFocus() }
            initialFocused = true
        }
    }

    val defaultHero = remember(sourceTitle, state.liveItems, state.movieItems, continueWatching) {
        val leadProgress = continueWatching.firstOrNull()
        val leadMovie = state.movieItems.firstOrNull()
        val leadLive = state.liveItems.firstOrNull()
        when {
            leadProgress != null -> HeroBannerData(
                title = leadProgress.name.ifBlank { leadProgress.itemId },
                badge = "Continue Watching",
                metadata = "${kindLabel(leadProgress.kind)} · ${formatDurationMs(leadProgress.positionMs)} watched",
                imageUrl = leadProgress.imageUrl, progressFraction = leadProgress.fraction, item = leadProgress.toCatalogueItem()
            )
            leadMovie != null -> HeroBannerData(
                title = leadMovie.name, badge = "Featured Movie",
                metadata = if (leadMovie.rating.isNotBlank() && leadMovie.rating != "0") "Rating ${leadMovie.rating}" else sourceTitle,
                imageUrl = leadMovie.imageUrl, item = leadMovie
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
    if (state.isLoading && !hasContent) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { TvLoadingIndicator("Loading home shelves…") }
        return
    }
    if (state.errorMessage != null && !hasContent) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            TvStatusMessage("Could not load catalog", state.errorMessage.orEmpty(), retryLabel = "Retry",
                onRetry = { viewModel.updateHome { it.copy(reloadKey = it.reloadKey + 1) } })
        }
        return
    }

    val activeHero = state.heroOverride ?: defaultHero
    val onFocusKey: (String) -> Unit = { key -> viewModel.saveLastFocusedKey(TvAppViewModel.KEY_HOME, key) }
    val onFocusHero: (HeroBannerData) -> Unit = { data -> viewModel.updateHome { it.copy(heroOverride = data) } }

    LazyColumn(
        state = mainListState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item(key = "hero") {
            HomeHeroBanner(
                data = activeHero,
                primaryButtonModifier = Modifier.focusRequester(heroPrimaryFocus),
                onPrimaryFocusChanged = { if (it) onFocusKey("hero") },
                onPrimaryAction = {
                    onFocusKey("hero")
                    val target = activeHero.item
                    if (target == null) onBrowseLive()
                    else if (target.kind == CatalogueKind.LIVE) {
                        val idx = state.liveItems.indexOfFirst { it.id == target.id }.coerceAtLeast(0)
                        onPlayLive(target, state.liveItems.ifEmpty { listOf(target) }, idx)
                    } else onOpenDetail(target)
                },
                onBrowseLive = onBrowseLive
            )
        }
        if (continueWatching.isNotEmpty()) {
            item(key = "continue") { ContinueWatchingShelf(continueWatching, cwState, savedFocusKey, restoreItemFocus, onFocusKey, onFocusHero, onOpenDetail) }
        }
        if (sourceFavorites.isNotEmpty()) {
            item(key = "favorites") { FavoritesShelf(sourceFavorites, favState, savedFocusKey, restoreItemFocus, onFocusKey, onFocusHero, onPlayLive, onOpenDetail) }
        }
        if (state.liveItems.isNotEmpty()) {
            item(key = "live") {
                HomeShelf("Live TV", state.liveItems.size, listState = liveState) {
                    itemsIndexed(state.liveItems, key = { idx, ch -> "live_${idx}_${ch.id}" }) { idx, ch ->
                        val key = "live:${ch.id}"
                        PosterCard(
                            title = ch.name, imageUrl = ch.imageUrl, kind = CatalogueKind.LIVE, badge = "LIVE",
                            isFavorite = "$sourceId:live:${ch.id}" in favoriteKeys, cardWidth = 196.dp, aspectRatio = 16f / 9f,
                            modifier = if (savedFocusKey == key) Modifier.focusRequester(restoreItemFocus) else Modifier,
                            onFocusChanged = { if (it) { onFocusKey(key); onFocusHero(HeroBannerData(ch.name, "Live TV", sourceTitle, ch.imageUrl, item = ch)) } },
                            onClick = { onFocusKey(key); onPlayLive(ch, state.liveItems, idx) }
                        )
                    }
                }
            }
        }
        if (state.movieItems.isNotEmpty()) {
            item(key = "movies") {
                HomeShelf("Recent Movies", state.movieItems.size, listState = movieState) {
                    itemsIndexed(state.movieItems, key = { idx, m -> "mov_${idx}_${m.id}" }) { _, m ->
                        val key = "movie:${m.id}"
                        val meta = if (m.rating.isNotBlank() && m.rating != "0") "Rating ${m.rating}" else sourceTitle
                        PosterCard(
                            title = m.name, imageUrl = m.imageUrl, kind = CatalogueKind.MOVIE, rating = m.rating,
                            isFavorite = "$sourceId:movie:${m.id}" in favoriteKeys,
                            modifier = if (savedFocusKey == key) Modifier.focusRequester(restoreItemFocus) else Modifier,
                            onFocusChanged = { if (it) { onFocusKey(key); onFocusHero(HeroBannerData(m.name, "Movie", meta, m.imageUrl, item = m)) } },
                            onClick = { onFocusKey(key); onOpenDetail(m) }
                        )
                    }
                }
            }
        }
        if (state.seriesItems.isNotEmpty()) {
            item(key = "series") {
                HomeShelf("Recent Series", state.seriesItems.size, listState = seriesState) {
                    itemsIndexed(state.seriesItems, key = { idx, s -> "ser_${idx}_${s.id}" }) { _, s ->
                        val key = "series:${s.id}"
                        val meta = if (s.rating.isNotBlank() && s.rating != "0") "Rating ${s.rating}" else sourceTitle
                        PosterCard(
                            title = s.name, imageUrl = s.imageUrl, kind = CatalogueKind.SERIES, rating = s.rating,
                            isFavorite = "$sourceId:series:${s.id}" in favoriteKeys,
                            modifier = if (savedFocusKey == key) Modifier.focusRequester(restoreItemFocus) else Modifier,
                            onFocusChanged = { if (it) { onFocusKey(key); onFocusHero(HeroBannerData(s.name, "Series", meta, s.imageUrl, item = s)) } },
                            onClick = { onFocusKey(key); onOpenDetail(s) }
                        )
                    }
                }
            }
        }
        if (sourceHistory.isNotEmpty()) {
            item(key = "history") { HistoryShelf(sourceHistory, histState, savedFocusKey, restoreItemFocus, onFocusKey, onFocusHero, onPlayLive, onOpenDetail) }
        }
    }
}

@Composable
private fun rememberSavedListState(sourceId: String, key: String, viewModel: TvAppViewModel): LazyListState {
    val saved = remember(sourceId, key) { viewModel.getScrollPosition(key) }
    return rememberLazyListState(saved.index, saved.offset)
}

@Composable
private fun PersistScrollPosition(state: LazyListState, key: String, viewModel: TvAppViewModel, enabled: Boolean) {
    LaunchedEffect(state, key, enabled) {
        snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (idx, off) -> if (enabled) viewModel.saveScrollPosition(key, idx, off) }
    }
}

private fun locateHomeFocusTarget(
    savedKey: String,
    cw: List<PlaybackProgress>,
    favs: List<FavoriteItem>,
    live: List<CatalogueItem>,
    movies: List<CatalogueItem>,
    series: List<CatalogueItem>,
    hist: List<HistoryItem>
): Triple<Int, String, Int>? {
    var vIdx = 1
    if (cw.isNotEmpty()) {
        val hIdx = cw.indexOfFirst { "cw:${it.compositeKey}" == savedKey }
        if (hIdx >= 0) return Triple(vIdx, TvAppViewModel.KEY_HOME_SHELF_CW, hIdx)
        vIdx++
    }
    if (favs.isNotEmpty()) {
        val hIdx = favs.indexOfFirst { "fav:${it.compositeKey}" == savedKey }
        if (hIdx >= 0) return Triple(vIdx, TvAppViewModel.KEY_HOME_SHELF_FAV, hIdx)
        vIdx++
    }
    if (live.isNotEmpty()) {
        val hIdx = live.indexOfFirst { "live:${it.id}" == savedKey }
        if (hIdx >= 0) return Triple(vIdx, TvAppViewModel.KEY_HOME_SHELF_LIVE, hIdx)
        vIdx++
    }
    if (movies.isNotEmpty()) {
        val hIdx = movies.indexOfFirst { "movie:${it.id}" == savedKey }
        if (hIdx >= 0) return Triple(vIdx, TvAppViewModel.KEY_HOME_SHELF_MOVIE, hIdx)
        vIdx++
    }
    if (series.isNotEmpty()) {
        val hIdx = series.indexOfFirst { "series:${it.id}" == savedKey }
        if (hIdx >= 0) return Triple(vIdx, TvAppViewModel.KEY_HOME_SHELF_SERIES, hIdx)
        vIdx++
    }
    if (hist.isNotEmpty()) {
        val hIdx = hist.indexOfFirst { "hist:${it.compositeKey}" == savedKey }
        if (hIdx >= 0) return Triple(vIdx, TvAppViewModel.KEY_HOME_SHELF_HIST, hIdx)
    }
    return null
}

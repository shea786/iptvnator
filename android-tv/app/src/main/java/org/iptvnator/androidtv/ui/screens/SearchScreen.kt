package org.iptvnator.androidtv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.CatalogueSort
import org.iptvnator.androidtv.core.model.FavoriteItem
import org.iptvnator.androidtv.core.storage.LibraryRepository
import org.iptvnator.androidtv.ui.components.PosterCard
import org.iptvnator.androidtv.ui.components.TvActionButton
import org.iptvnator.androidtv.ui.components.TvChip
import org.iptvnator.androidtv.ui.components.TvFocusableCard
import org.iptvnator.androidtv.ui.components.TvLoadingIndicator
import org.iptvnator.androidtv.ui.components.TvSectionHeader
import org.iptvnator.androidtv.ui.components.TvStatusMessage
import org.iptvnator.androidtv.ui.components.TvTextInputDialog
import org.iptvnator.androidtv.ui.components.redactErrorMessage
import org.iptvnator.androidtv.ui.state.SearchScope
import org.iptvnator.androidtv.ui.state.TvAppViewModel
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

@Composable
fun SearchScreen(
    sourceId: String,
    repository: LibraryRepository,
    favorites: List<FavoriteItem>,
    viewModel: TvAppViewModel,
    focusRestoreToken: Int,
    onPlayLive: (item: CatalogueItem, channelList: List<CatalogueItem>, index: Int) -> Unit,
    onOpenDetail: (CatalogueItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTvPalette.current
    val state by viewModel.searchState.collectAsState()
    val savedScroll = remember(sourceId) { viewModel.getScrollPosition(TvAppViewModel.KEY_SEARCH) }
    val listState = rememberLazyListState(savedScroll.index, savedScroll.offset)
    var showInputDialog by remember { mutableStateOf(false) }
    var lastHandledToken by remember { mutableIntStateOf(0) }
    val searchInputFocus = remember { FocusRequester() }
    val restoreResultFocus = remember { FocusRequester() }

    val favoriteKeys = remember(favorites, sourceId) {
        favorites.filter { it.sourceId == sourceId }.map { it.compositeKey }.toSet()
    }
    val hasAnyResults = state.liveResults.isNotEmpty() || state.movieResults.isNotEmpty() || state.seriesResults.isNotEmpty()

    LaunchedEffect(listState, hasAnyResults) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (idx, off) ->
                if (hasAnyResults) {
                    viewModel.saveScrollPosition(TvAppViewModel.KEY_SEARCH, idx, off)
                }
            }
    }

    LaunchedEffect(sourceId, state.submittedQuery, state.scopeFilter, state.searchTrigger) {
        val q = state.submittedQuery.trim()
        if (sourceId.isBlank() || q.isEmpty()) {
            viewModel.updateSearch {
                it.copy(
                    hasSearched = false, isSearching = false, errorMessage = null,
                    liveResults = emptyList(), movieResults = emptyList(), seriesResults = emptyList()
                )
            }
            return@LaunchedEffect
        }
        if (state.isLoadedFor(sourceId)) return@LaunchedEffect
        viewModel.updateSearch { it.copy(isSearching = true, errorMessage = null) }
        coroutineScope {
            val liveDef = if (state.scopeFilter == SearchScope.ALL || state.scopeFilter == SearchScope.LIVE) {
                async { repository.loadCatalogPage(sourceId, CatalogueKind.LIVE, CatalogueSort.TITLE, 0, 24, query = q) }
            } else null
            val movDef = if (state.scopeFilter == SearchScope.ALL || state.scopeFilter == SearchScope.MOVIES) {
                async { repository.loadCatalogPage(sourceId, CatalogueKind.MOVIE, CatalogueSort.TITLE, 0, 24, query = q) }
            } else null
            val serDef = if (state.scopeFilter == SearchScope.ALL || state.scopeFilter == SearchScope.SERIES) {
                async { repository.loadCatalogPage(sourceId, CatalogueKind.SERIES, CatalogueSort.TITLE, 0, 24, query = q) }
            } else null

            val liveRes = liveDef?.await()
            val movRes = movDef?.await()
            val serRes = serDef?.await()

            val live = liveRes?.getOrNull()?.items.orEmpty()
            val movies = movRes?.getOrNull()?.items.orEmpty()
            val series = serRes?.getOrNull()?.items.orEmpty()
            val firstErr = liveRes?.exceptionOrNull() ?: movRes?.exceptionOrNull() ?: serRes?.exceptionOrNull()
            val errMsg = if (live.isEmpty() && movies.isEmpty() && series.isEmpty() && firstErr != null) {
                redactErrorMessage(firstErr.message)
            } else null

            viewModel.updateSearch { prev ->
                prev.copy(
                    loadedSourceId = sourceId,
                    loadedQuery = q,
                    loadedScope = prev.scopeFilter,
                    loadedTrigger = prev.searchTrigger,
                    hasSearched = true,
                    isSearching = false,
                    errorMessage = errMsg,
                    liveResults = live,
                    movieResults = movies,
                    seriesResults = series
                )
            }
            listState.scrollToItem(0)
        }
    }

    val savedFocusKey = viewModel.getLastFocusedKey(TvAppViewModel.KEY_SEARCH)
    val restoreRowIndex = remember(state.liveResults, state.movieResults, state.seriesResults, savedFocusKey) {
        if (savedFocusKey == null || savedFocusKey == "input") -1
        else findSearchRowIndex(state.liveResults, state.movieResults, state.seriesResults, savedFocusKey)
    }

    LaunchedEffect(focusRestoreToken, state.isSearching) {
        if (focusRestoreToken > lastHandledToken && !state.isSearching) {
            if (restoreRowIndex >= 0 && hasAnyResults) {
                val visible = listState.layoutInfo.visibleItemsInfo.any { it.index == restoreRowIndex }
                if (!visible) listState.scrollToItem((restoreRowIndex - 1).coerceAtLeast(0))
                withFrameNanos { }; withFrameNanos { }
                if (runCatching { restoreResultFocus.requestFocus() }.isFailure) {
                    runCatching { searchInputFocus.requestFocus() }
                }
            } else {
                withFrameNanos { }; withFrameNanos { }
                runCatching { searchInputFocus.requestFocus() }
            }
            lastHandledToken = focusRestoreToken
        }
    }

    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        TvSectionHeader(title = "Search")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TvFocusableCard(
                onClick = {
                    viewModel.saveLastFocusedKey(TvAppViewModel.KEY_SEARCH, "input")
                    showInputDialog = true
                },
                focusedScale = 1.02f,
                onFocusChanged = { if (it) viewModel.saveLastFocusedKey(TvAppViewModel.KEY_SEARCH, "input") },
                modifier = Modifier.weight(1f).focusRequester(searchInputFocus)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = palette.accent, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (state.query.isBlank()) "Press OK to enter a search query…" else state.query,
                        fontSize = 15.sp,
                        color = if (state.query.isBlank()) palette.textMuted else palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            TvActionButton(
                label = "Search",
                icon = Icons.Rounded.Search,
                primary = true,
                onClick = {
                    if (state.query.isBlank()) showInputDialog = true
                    else {
                        viewModel.clearScrollPosition(TvAppViewModel.KEY_SEARCH)
                        viewModel.clearLastFocusedKey(TvAppViewModel.KEY_SEARCH)
                        viewModel.updateSearch { it.copy(submittedQuery = it.query, searchTrigger = it.searchTrigger + 1) }
                    }
                }
            )
            if (state.query.isNotBlank() || state.submittedQuery.isNotBlank()) {
                TvActionButton(
                    label = "Clear",
                    icon = Icons.Rounded.Close,
                    onClick = {
                        viewModel.clearScrollPosition(TvAppViewModel.KEY_SEARCH)
                        viewModel.clearLastFocusedKey(TvAppViewModel.KEY_SEARCH)
                        viewModel.updateSearch { it.copy(query = "", submittedQuery = "") }
                    }
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SearchScope.entries.forEach { scope ->
                TvChip(
                    label = scope.label,
                    selected = state.scopeFilter == scope,
                    onClick = {
                        if (state.scopeFilter != scope) {
                            viewModel.clearScrollPosition(TvAppViewModel.KEY_SEARCH)
                            viewModel.clearLastFocusedKey(TvAppViewModel.KEY_SEARCH)
                            viewModel.updateSearch { it.copy(scopeFilter = scope) }
                        }
                    }
                )
            }
        }

        when {
            state.submittedQuery.isBlank() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TvStatusMessage("Search your catalog", "Find live channels, movies, and series from your server.")
            }
            state.isSearching -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TvLoadingIndicator("Searching for \"${state.submittedQuery}\"…")
            }
            state.errorMessage != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TvStatusMessage(
                    "Search failed", state.errorMessage.orEmpty(), retryLabel = "Retry",
                    onRetry = { viewModel.updateSearch { it.copy(searchTrigger = it.searchTrigger + 1) } }
                )
            }
            !hasAnyResults -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TvStatusMessage("No results", "No matches found for \"${state.submittedQuery}\".")
            }
            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                if (state.liveResults.isNotEmpty()) {
                    item(key = "hdr_live") { TvSectionHeader("Live Channels", count = state.liveResults.size) }
                    itemsIndexed(state.liveResults.chunked(3), key = { rIdx, _ -> "live_row_$rIdx" }) { rIdx, row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEachIndexed { cIdx, ch ->
                                val idx = rIdx * 3 + cIdx
                                val key = "live:${ch.id}"
                                TvFocusableCard(
                                    onClick = { viewModel.saveLastFocusedKey(TvAppViewModel.KEY_SEARCH, key); onPlayLive(ch, state.liveResults, idx) },
                                    focusedScale = 1.03f,
                                    onFocusChanged = { if (it) viewModel.saveLastFocusedKey(TvAppViewModel.KEY_SEARCH, key) },
                                    modifier = Modifier.weight(1f).then(if (savedFocusKey == key) Modifier.focusRequester(restoreResultFocus) else Modifier)
                                ) {
                                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(48.dp, 34.dp).clip(RoundedCornerShape(6.dp)).background(palette.surfaceElevated), contentAlignment = Alignment.Center) {
                                            if (ch.imageUrl.isNotBlank()) AsyncImage(ch.imageUrl, ch.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(3.dp))
                                            else Icon(Icons.Rounded.LiveTv, null, tint = palette.textMuted, modifier = Modifier.size(18.dp))
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Text(ch.name, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                if (state.movieResults.isNotEmpty()) {
                    item(key = "hdr_mov") { TvSectionHeader("Movies", count = state.movieResults.size) }
                    itemsIndexed(state.movieResults.chunked(5), key = { rIdx, _ -> "mov_row_$rIdx" }) { _, row ->
                        PosterGridRow(row, CatalogueKind.MOVIE, sourceId, favoriteKeys, savedFocusKey, restoreResultFocus,
                            onFocusKey = { viewModel.saveLastFocusedKey(TvAppViewModel.KEY_SEARCH, it) }, onOpenDetail = onOpenDetail)
                    }
                }
                if (state.seriesResults.isNotEmpty()) {
                    item(key = "hdr_ser") { TvSectionHeader("Series", count = state.seriesResults.size) }
                    itemsIndexed(state.seriesResults.chunked(5), key = { rIdx, _ -> "ser_row_$rIdx" }) { _, row ->
                        PosterGridRow(row, CatalogueKind.SERIES, sourceId, favoriteKeys, savedFocusKey, restoreResultFocus,
                            onFocusKey = { viewModel.saveLastFocusedKey(TvAppViewModel.KEY_SEARCH, it) }, onOpenDetail = onOpenDetail)
                    }
                }
            }
        }
    }

    if (showInputDialog) {
        TvTextInputDialog(
            title = "Search Catalog", initialValue = state.query, placeholder = "Channel, movie, or series name", confirmLabel = "Search",
            onConfirm = {
                viewModel.clearScrollPosition(TvAppViewModel.KEY_SEARCH)
                viewModel.clearLastFocusedKey(TvAppViewModel.KEY_SEARCH)
                viewModel.updateSearch { prev -> prev.copy(query = it, submittedQuery = it, searchTrigger = prev.searchTrigger + 1) }
                showInputDialog = false
            },
            onDismiss = { showInputDialog = false }
        )
    }
}

private fun findSearchRowIndex(
    liveResults: List<CatalogueItem>,
    movieResults: List<CatalogueItem>,
    seriesResults: List<CatalogueItem>,
    savedKey: String
): Int {
    var cursor = 0
    if (liveResults.isNotEmpty()) {
        cursor += 1
        val liveIdx = liveResults.indexOfFirst { "live:${it.id}" == savedKey }
        if (liveIdx >= 0) return cursor + (liveIdx / 3)
        cursor += (liveResults.size + 2) / 3
    }
    if (movieResults.isNotEmpty()) {
        cursor += 1
        val movIdx = movieResults.indexOfFirst { "movie:${it.id}" == savedKey }
        if (movIdx >= 0) return cursor + (movIdx / 5)
        cursor += (movieResults.size + 4) / 5
    }
    if (seriesResults.isNotEmpty()) {
        cursor += 1
        val serIdx = seriesResults.indexOfFirst { "series:${it.id}" == savedKey }
        if (serIdx >= 0) return cursor + (serIdx / 5)
    }
    return -1
}

@Composable
private fun PosterGridRow(
    row: List<CatalogueItem>,
    kind: CatalogueKind,
    sourceId: String,
    favoriteKeys: Set<String>,
    savedFocusKey: String?,
    restoreFocus: FocusRequester,
    onFocusKey: (String) -> Unit,
    onOpenDetail: (CatalogueItem) -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        row.forEach { item ->
            val key = "${kind.apiValue}:${item.id}"
            PosterCard(
                title = item.name, imageUrl = item.imageUrl, kind = kind, rating = item.rating,
                isFavorite = "$sourceId:${kind.apiValue}:${item.id}" in favoriteKeys,
                cardWidth = Dp.Unspecified,
                modifier = Modifier.weight(1f).then(if (savedFocusKey == key) Modifier.focusRequester(restoreFocus) else Modifier),
                onFocusChanged = { if (it) onFocusKey(key) },
                onClick = { onFocusKey(key); onOpenDetail(item) }
            )
        }
        repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
    }
}

package org.iptvnator.androidtv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.CatalogueSort
import org.iptvnator.androidtv.core.model.FavoriteItem
import org.iptvnator.androidtv.core.storage.LibraryRepository
import org.iptvnator.androidtv.ui.components.TvLoadingIndicator
import org.iptvnator.androidtv.ui.components.TvSectionHeader
import org.iptvnator.androidtv.ui.components.TvStatusMessage
import org.iptvnator.androidtv.ui.components.redactErrorMessage
import org.iptvnator.androidtv.ui.components.toCatalogueItem
import org.iptvnator.androidtv.ui.state.LIVE_ALL_ID
import org.iptvnator.androidtv.ui.state.LIVE_FAVORITES_ID
import org.iptvnator.androidtv.ui.state.TvAppViewModel
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

private const val LIVE_PAGE_SIZE = 40

@Composable
fun LiveTvScreen(
    sourceId: String,
    repository: LibraryRepository,
    favorites: List<FavoriteItem>,
    viewModel: TvAppViewModel,
    focusRestoreToken: Int,
    onPlayChannel: (item: CatalogueItem, channelList: List<CatalogueItem>, index: Int) -> Unit,
    onOpenInVlc: (CatalogueItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTvPalette.current
    val scope = rememberCoroutineScope()
    val state by viewModel.liveState.collectAsState()

    val savedCatScroll = remember(sourceId) { viewModel.getScrollPosition(TvAppViewModel.KEY_LIVE_CATS) }
    val savedChannelScroll = remember(sourceId) { viewModel.getScrollPosition(TvAppViewModel.KEY_LIVE_CHANNELS) }
    val categoryListState = rememberLazyListState(savedCatScroll.index, savedCatScroll.offset)
    val channelListState = rememberLazyListState(savedChannelScroll.index, savedChannelScroll.offset)
    val channelRestoreFocus = remember { FocusRequester() }
    val categoryRestoreFocus = remember { FocusRequester() }
    var lastHandledToken by remember { mutableIntStateOf(0) }

    val favoriteIds = remember(favorites, sourceId) {
        favorites.filter { it.sourceId == sourceId && it.kind == CatalogueKind.LIVE }.map { it.itemId }.toSet()
    }
    val favoriteChannels = remember(favorites, sourceId) {
        favorites.filter { it.sourceId == sourceId && it.kind == CatalogueKind.LIVE }.map { it.toCatalogueItem() }
    }
    val highlightedChannel = remember(state.channels, state.highlightedChannelId) {
        state.channels.firstOrNull { it.id == state.highlightedChannelId } ?: state.channels.firstOrNull()
    }

    LaunchedEffect(categoryListState) {
        snapshotFlow { categoryListState.firstVisibleItemIndex to categoryListState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (idx, off) -> viewModel.saveScrollPosition(TvAppViewModel.KEY_LIVE_CATS, idx, off) }
    }
    LaunchedEffect(channelListState, state.channels.isNotEmpty()) {
        snapshotFlow { channelListState.firstVisibleItemIndex to channelListState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (idx, off) ->
                if (state.channels.isNotEmpty()) {
                    viewModel.saveScrollPosition(TvAppViewModel.KEY_LIVE_CHANNELS, idx, off)
                }
            }
    }

    LaunchedEffect(sourceId, state.selectedCategoryId, state.reloadKey) {
        if (sourceId.isBlank()) {
            viewModel.updateLive { it.copy(isLoading = false) }
            return@LaunchedEffect
        }
        if (state.isLoadedFor(sourceId)) return@LaunchedEffect

        if (state.selectedCategoryId == LIVE_FAVORITES_ID) {
            val nextHighlight = state.highlightedChannelId?.takeIf { id -> favoriteChannels.any { it.id == id } }
                ?: favoriteChannels.firstOrNull()?.id
            viewModel.updateLive {
                it.copy(
                    loadedSourceId = sourceId, loadedCategoryId = LIVE_FAVORITES_ID,
                    loadedReloadKey = it.reloadKey, hasLoaded = true,
                    channels = favoriteChannels, currentPage = 0, hasMore = false,
                    isLoading = false, isLoadingMore = false, errorMessage = null,
                    highlightedChannelId = nextHighlight
                )
            }
            channelListState.scrollToItem(0)
            return@LaunchedEffect
        }

        viewModel.updateLive { it.copy(isLoading = true, isLoadingMore = false, errorMessage = null) }
        val catParam = if (state.selectedCategoryId == LIVE_ALL_ID) "" else state.selectedCategoryId
        repository.loadCatalogPage(sourceId, CatalogueKind.LIVE, CatalogueSort.PROVIDER, 0, LIVE_PAGE_SIZE, categoryId = catParam)
            .onSuccess { page ->
                viewModel.updateLive { prev ->
                    val nextHighlight = prev.highlightedChannelId?.takeIf { id -> page.items.any { it.id == id } }
                        ?: page.items.firstOrNull()?.id
                    prev.copy(
                        loadedSourceId = sourceId, loadedCategoryId = prev.selectedCategoryId,
                        loadedReloadKey = prev.reloadKey, hasLoaded = true,
                        categories = if (prev.categories.isEmpty() || page.categories.isNotEmpty()) page.categories else prev.categories,
                        channels = page.items, currentPage = 0, hasMore = page.hasMore,
                        isLoading = false, isLoadingMore = false, errorMessage = null,
                        highlightedChannelId = nextHighlight
                    )
                }
                channelListState.scrollToItem(0)
            }
            .onFailure { err ->
                viewModel.updateLive {
                    it.copy(isLoading = false, isLoadingMore = false, errorMessage = redactErrorMessage(err.message))
                }
            }
    }

    LaunchedEffect(state.selectedCategoryId, favoriteChannels) {
        if (state.selectedCategoryId == LIVE_FAVORITES_ID && state.hasLoaded) {
            viewModel.updateLive { prev ->
                val nextHighlight = prev.highlightedChannelId?.takeIf { id -> favoriteChannels.any { it.id == id } }
                    ?: favoriteChannels.firstOrNull()?.id
                prev.copy(channels = favoriteChannels, highlightedChannelId = nextHighlight)
            }
        }
    }

    val shouldLoadMore by remember(sourceId, state.selectedCategoryId, state.reloadKey, state.hasMore, state.isLoading, state.isLoadingMore, state.channels.size) {
        derivedStateOf {
            val lastVisible = channelListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            state.hasMore && !state.isLoading && !state.isLoadingMore && lastVisible >= state.channels.size - 8 && state.channels.isNotEmpty()
        }
    }

    LaunchedEffect(sourceId, state.selectedCategoryId, state.reloadKey, shouldLoadMore, state.channels.size) {
        if (!shouldLoadMore || state.selectedCategoryId == LIVE_FAVORITES_ID) return@LaunchedEffect
        viewModel.updateLive { it.copy(isLoadingMore = true) }
        val nextPage = state.currentPage + 1
        val catParam = if (state.selectedCategoryId == LIVE_ALL_ID) "" else state.selectedCategoryId
        repository.loadCatalogPage(sourceId, CatalogueKind.LIVE, CatalogueSort.PROVIDER, nextPage, LIVE_PAGE_SIZE, categoryId = catParam)
            .onSuccess { page ->
                viewModel.updateLive { prev ->
                    prev.copy(channels = prev.channels + page.items, currentPage = nextPage, hasMore = page.hasMore, isLoadingMore = false)
                }
            }
            .onFailure { viewModel.updateLive { it.copy(isLoadingMore = false) } }
    }

    LaunchedEffect(sourceId, highlightedChannel?.id) {
        val target = highlightedChannel
        if (sourceId.isBlank() || target == null) {
            viewModel.updateLive { it.copy(epgChannelId = "", epgEntries = emptyList(), isLoadingEpg = false) }
            return@LaunchedEffect
        }
        if (state.epgChannelId == target.id && !state.isLoadingEpg) return@LaunchedEffect
        viewModel.updateLive { it.copy(epgEntries = emptyList(), isLoadingEpg = false) }
        delay(300L)
        viewModel.updateLive { it.copy(isLoadingEpg = true) }
        val entries = repository.loadShortEpg(sourceId, target.id).getOrDefault(emptyList())
        viewModel.updateLive { prev ->
            if (prev.highlightedChannelId == target.id || (prev.highlightedChannelId == null && target == prev.channels.firstOrNull())) {
                prev.copy(epgChannelId = target.id, epgEntries = entries, isLoadingEpg = false)
            } else {
                prev
            }
        }
    }

    val restoreTargetId = state.highlightedChannelId ?: viewModel.getLastFocusedKey(TvAppViewModel.KEY_LIVE_CHANNEL)
    val restoreChannelIdx = remember(state.channels, restoreTargetId) {
        state.channels.indexOfFirst { it.id == restoreTargetId }.takeIf { it >= 0 }
            ?: if (state.channels.isNotEmpty()) 0 else -1
    }

    LaunchedEffect(focusRestoreToken, state.isLoading, state.hasLoaded, state.errorMessage) {
        if (focusRestoreToken > lastHandledToken && !state.isLoading && (state.isLoadedFor(sourceId) || state.errorMessage != null)) {
            if (restoreChannelIdx >= 0 && state.channels.isNotEmpty()) {
                val visible = channelListState.layoutInfo.visibleItemsInfo.any { it.index == restoreChannelIdx }
                if (!visible) channelListState.scrollToItem((restoreChannelIdx - 2).coerceAtLeast(0))
                withFrameNanos { }
                withFrameNanos { }
                if (runCatching { channelRestoreFocus.requestFocus() }.isSuccess) {
                    lastHandledToken = focusRestoreToken
                } else {
                    runCatching { categoryRestoreFocus.requestFocus() }
                    lastHandledToken = focusRestoreToken
                }
            } else {
                withFrameNanos { }
                withFrameNanos { }
                runCatching { categoryRestoreFocus.requestFocus() }
                lastHandledToken = focusRestoreToken
            }
        }
    }

    fun selectCategory(catId: String) {
        if (state.selectedCategoryId == catId) return
        viewModel.clearScrollPosition(TvAppViewModel.KEY_LIVE_CHANNELS)
        viewModel.clearLastFocusedKey(TvAppViewModel.KEY_LIVE_CHANNEL)
        viewModel.updateLive { it.copy(selectedCategoryId = catId, highlightedChannelId = null, errorMessage = null) }
    }

    Row(
        modifier = modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(
            modifier = Modifier.weight(0.22f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(palette.surface).padding(10.dp)
        ) {
            TvSectionHeader(title = "Live TV", modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp))
            LazyColumn(
                state = categoryListState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 6.dp, horizontal = 2.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item(key = LIVE_ALL_ID) {
                    LiveCategoryRow(
                        label = "All Channels",
                        selected = state.selectedCategoryId == LIVE_ALL_ID,
                        modifier = if (state.selectedCategoryId == LIVE_ALL_ID) Modifier.focusRequester(categoryRestoreFocus) else Modifier,
                        onClick = { selectCategory(LIVE_ALL_ID) }
                    )
                }
                item(key = LIVE_FAVORITES_ID) {
                    LiveCategoryRow(
                        label = "Favorites (${favoriteChannels.size})",
                        selected = state.selectedCategoryId == LIVE_FAVORITES_ID,
                        modifier = if (state.selectedCategoryId == LIVE_FAVORITES_ID) Modifier.focusRequester(categoryRestoreFocus) else Modifier,
                        onClick = { selectCategory(LIVE_FAVORITES_ID) }
                    )
                }
                itemsIndexed(state.categories, key = { idx, c -> "${idx}_${c.id}" }) { _, cat ->
                    LiveCategoryRow(
                        label = cat.name,
                        selected = state.selectedCategoryId == cat.id,
                        modifier = if (state.selectedCategoryId == cat.id) Modifier.focusRequester(categoryRestoreFocus) else Modifier,
                        onClick = { selectCategory(cat.id) }
                    )
                }
            }
        }

        Column(modifier = Modifier.weight(0.44f).fillMaxHeight()) {
            when {
                state.isLoading && state.channels.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    TvLoadingIndicator("Loading channels…")
                }
                state.errorMessage != null && state.channels.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    TvStatusMessage(
                        "Could not load channels", state.errorMessage.orEmpty(), retryLabel = "Retry",
                        onRetry = {
                            viewModel.clearScrollPosition(TvAppViewModel.KEY_LIVE_CHANNELS)
                            viewModel.updateLive { it.copy(reloadKey = it.reloadKey + 1) }
                        }
                    )
                }
                state.channels.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    TvStatusMessage(
                        title = if (state.selectedCategoryId == LIVE_FAVORITES_ID) "No favorite channels" else "No channels found",
                        detail = if (state.selectedCategoryId == LIVE_FAVORITES_ID) "Star a live channel to pin it here." else "Choose another category on the left."
                    )
                }
                else -> LazyColumn(
                    state = channelListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 6.dp, horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(state.channels, key = { idx, ch -> "${idx}_${ch.id}" }) { idx, ch ->
                        LiveChannelRow(
                            number = idx + 1, channel = ch, isSelected = highlightedChannel?.id == ch.id,
                            isFavorite = ch.id in favoriteIds,
                            modifier = if (idx == restoreChannelIdx) Modifier.focusRequester(channelRestoreFocus) else Modifier,
                            onFocusChanged = { focused ->
                                if (focused) {
                                    viewModel.updateLive { it.copy(highlightedChannelId = ch.id) }
                                    viewModel.saveLastFocusedKey(TvAppViewModel.KEY_LIVE_CHANNEL, ch.id)
                                }
                            },
                            onClick = {
                                viewModel.updateLive { it.copy(highlightedChannelId = ch.id) }
                                viewModel.saveLastFocusedKey(TvAppViewModel.KEY_LIVE_CHANNEL, ch.id)
                                onPlayChannel(ch, state.channels, idx)
                            }
                        )
                    }
                    if (state.isLoadingMore) {
                        item(key = "loading_more") {
                            Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                                Text("Loading more channels…", fontSize = 14.sp, color = palette.textMuted)
                            }
                        }
                    }
                }
            }
        }

        val current = highlightedChannel
        LiveTvPreviewPanel(
            channel = current,
            isFavorite = current != null && current.id in favoriteIds,
            epgEntries = if (current != null && state.epgChannelId == current.id) state.epgEntries else emptyList(),
            isLoadingEpg = state.isLoadingEpg,
            onWatchFullscreen = {
                if (current != null) {
                    val idx = state.channels.indexOfFirst { it.id == current.id }.coerceAtLeast(0)
                    onPlayChannel(current, state.channels.ifEmpty { listOf(current) }, idx)
                }
            },
            onToggleFavorite = { if (current != null) scope.launch { repository.toggleFavorite(sourceId, current) } },
            onOpenInVlc = { if (current != null) onOpenInVlc(current) },
            modifier = Modifier.weight(0.34f)
        )
    }
}

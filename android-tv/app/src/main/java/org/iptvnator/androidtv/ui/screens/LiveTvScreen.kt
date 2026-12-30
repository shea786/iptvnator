package org.iptvnator.androidtv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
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
import org.iptvnator.androidtv.ui.navigation.TvDestination
import org.iptvnator.androidtv.ui.state.LIVE_ALL_ID
import org.iptvnator.androidtv.ui.state.LIVE_FAVORITES_ID
import org.iptvnator.androidtv.ui.state.TvAppViewModel
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

private const val LIVE_PAGE_SIZE = 40

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LiveTvScreen(
    sourceId: String,
    connectedInstanceId: String,
    repository: LibraryRepository,
    favorites: List<FavoriteItem>,
    viewModel: TvAppViewModel,
    focusRestoreToken: Int,
    onPlayChannel: (item: CatalogueItem, channelList: List<CatalogueItem>, index: Int) -> Unit,
    onOpenInVlc: (CatalogueItem) -> Unit,
    modifier: Modifier = Modifier,
    isConnecting: Boolean = false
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
    val watchFullscreenFocus = remember { FocusRequester() }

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
    LaunchedEffect(channelListState, state.channels.isNotEmpty(), state.isLoading) {
        snapshotFlow { channelListState.firstVisibleItemIndex to channelListState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (idx, off) ->
                if (state.channels.isNotEmpty() && !state.isLoading) {
                    viewModel.saveScrollPosition(TvAppViewModel.KEY_LIVE_CHANNELS, idx, off)
                }
            }
    }

    LaunchedEffect(connectedInstanceId, sourceId, state.selectedCategoryId, state.reloadKey) {
        val reqGen = viewModel.contextGeneration
        val reqSourceId = sourceId
        val reqCategoryId = state.selectedCategoryId
        val reqReloadKey = state.reloadKey
        if (reqSourceId.isBlank()) {
            viewModel.updateLive { it.copy(isLoading = false) }
            return@LaunchedEffect
        }
        if (viewModel.liveState.value.isLoadedFor(reqSourceId)) return@LaunchedEffect

        if (reqCategoryId == LIVE_FAVORITES_ID) {
            var applied = false
            viewModel.updateLive { prev ->
                if (viewModel.contextGeneration != reqGen ||
                    prev.selectedCategoryId != reqCategoryId ||
                    prev.reloadKey != reqReloadKey
                ) {
                    applied = false
                    prev
                } else {
                    applied = true
                    val nextHighlight = prev.highlightedChannelId?.takeIf { id -> favoriteChannels.any { it.id == id } }
                        ?: favoriteChannels.firstOrNull()?.id
                    prev.copy(
                        loadedSourceId = reqSourceId,
                        loadedCategoryId = LIVE_FAVORITES_ID,
                        loadedReloadKey = reqReloadKey,
                        hasLoaded = true,
                        channels = favoriteChannels,
                        currentPage = 0,
                        hasMore = false,
                        isLoading = false,
                        isLoadingMore = false,
                        errorMessage = null,
                        highlightedChannelId = nextHighlight
                    )
                }
            }
            if (applied) channelListState.scrollToItem(0)
            return@LaunchedEffect
        }

        if (connectedInstanceId.isBlank()) {
            viewModel.updateLive { it.copy(isLoading = false) }
            return@LaunchedEffect
        }

        viewModel.updateLive { prev ->
            if (viewModel.contextGeneration != reqGen ||
                prev.selectedCategoryId != reqCategoryId ||
                prev.reloadKey != reqReloadKey
            ) {
                prev
            } else {
                prev.copy(isLoading = true, isLoadingMore = false, errorMessage = null)
            }
        }
        val catParam = if (reqCategoryId == LIVE_ALL_ID) "" else reqCategoryId
        try {
            repository.loadCatalogPage(reqSourceId, CatalogueKind.LIVE, CatalogueSort.PROVIDER, 0, LIVE_PAGE_SIZE, categoryId = catParam)
                .onSuccess { page ->
                    var applied = false
                    viewModel.updateLive { prev ->
                        if (viewModel.contextGeneration != reqGen ||
                            prev.selectedCategoryId != reqCategoryId ||
                            prev.reloadKey != reqReloadKey
                        ) {
                            applied = false
                            prev
                        } else {
                            applied = true
                            val nextHighlight = prev.highlightedChannelId?.takeIf { id -> page.items.any { it.id == id } }
                                ?: page.items.firstOrNull()?.id
                            prev.copy(
                                loadedSourceId = reqSourceId,
                                loadedCategoryId = reqCategoryId,
                                loadedReloadKey = reqReloadKey,
                                hasLoaded = true,
                                categories = if (prev.categories.isEmpty() || page.categories.isNotEmpty()) page.categories else prev.categories,
                                channels = page.items,
                                currentPage = 0,
                                hasMore = page.hasMore,
                                isLoading = false,
                                isLoadingMore = false,
                                errorMessage = null,
                                highlightedChannelId = nextHighlight
                            )
                        }
                    }
                    if (applied) channelListState.scrollToItem(0)
                }
                .onFailure { err ->
                    viewModel.updateLive { prev ->
                        if (viewModel.contextGeneration != reqGen ||
                            prev.selectedCategoryId != reqCategoryId ||
                            prev.reloadKey != reqReloadKey
                        ) {
                            prev
                        } else {
                            prev.copy(
                                isLoading = false,
                                isLoadingMore = false,
                                errorMessage = redactErrorMessage(err.message)
                            )
                        }
                    }
                }
        } finally {
            viewModel.updateLive { prev ->
                if (viewModel.contextGeneration == reqGen &&
                    prev.selectedCategoryId == reqCategoryId &&
                    prev.reloadKey == reqReloadKey &&
                    prev.isLoading
                ) {
                    prev.copy(isLoading = false)
                } else {
                    prev
                }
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

    LaunchedEffect(connectedInstanceId, sourceId, state.selectedCategoryId, state.reloadKey) {
        val reqGen = viewModel.contextGeneration
        val reqSourceId = sourceId
        val reqCategoryId = state.selectedCategoryId
        val reqReloadKey = state.reloadKey
        if (connectedInstanceId.isBlank() || reqSourceId.isBlank() || reqCategoryId == LIVE_FAVORITES_ID) {
            return@LaunchedEffect
        }
        snapshotFlow {
            channelListState.layoutInfo.visibleItemsInfo.lastOrNull { it.key != "loading_more" }?.index ?: -1
        }
            .distinctUntilChanged()
            .conflate()
            .collect { lastVisible ->
                val current = viewModel.liveState.value
                if (!current.hasMore ||
                    current.isLoading ||
                    current.isLoadingMore ||
                    current.channels.isEmpty() ||
                    viewModel.contextGeneration != reqGen ||
                    current.loadedSourceId != reqSourceId ||
                    current.selectedCategoryId != reqCategoryId ||
                    current.reloadKey != reqReloadKey ||
                    lastVisible < current.channels.size - 8
                ) {
                    return@collect
                }
                val reqPage = current.currentPage + 1
                var started = false
                viewModel.updateLive { prev ->
                    if (viewModel.contextGeneration != reqGen ||
                        prev.loadedSourceId != reqSourceId ||
                        prev.selectedCategoryId != reqCategoryId ||
                        prev.reloadKey != reqReloadKey ||
                        prev.currentPage != reqPage - 1 ||
                        prev.isLoadingMore
                    ) {
                        started = false
                        prev
                    } else {
                        started = true
                        prev.copy(isLoadingMore = true)
                    }
                }
                if (!started) return@collect
                val catParam = if (reqCategoryId == LIVE_ALL_ID) "" else reqCategoryId
                try {
                    repository.loadCatalogPage(
                        reqSourceId,
                        CatalogueKind.LIVE,
                        CatalogueSort.PROVIDER,
                        reqPage,
                        LIVE_PAGE_SIZE,
                        categoryId = catParam
                    ).onSuccess { page ->
                        viewModel.updateLive { prev ->
                            if (viewModel.contextGeneration != reqGen ||
                                prev.loadedSourceId != reqSourceId ||
                                prev.selectedCategoryId != reqCategoryId ||
                                prev.reloadKey != reqReloadKey ||
                                prev.currentPage != reqPage - 1
                            ) {
                                prev
                            } else {
                                prev.copy(
                                    channels = prev.channels + page.items,
                                    currentPage = reqPage,
                                    hasMore = page.hasMore,
                                    isLoadingMore = false
                                )
                            }
                        }
                    }
                } finally {
                    viewModel.updateLive { prev ->
                        if (viewModel.contextGeneration == reqGen &&
                            prev.loadedSourceId == reqSourceId &&
                            prev.selectedCategoryId == reqCategoryId &&
                            prev.reloadKey == reqReloadKey &&
                            prev.isLoadingMore
                        ) {
                            prev.copy(isLoadingMore = false)
                        } else {
                            prev
                        }
                    }
                }
            }
    }

    LaunchedEffect(connectedInstanceId, sourceId, highlightedChannel?.id) {
        val reqGen = viewModel.contextGeneration
        val reqSourceId = sourceId
        val reqChannelId = highlightedChannel?.id
        if (connectedInstanceId.isBlank() || reqSourceId.isBlank() || reqChannelId == null) {
            viewModel.updateLive { it.copy(epgChannelId = "", epgEntries = emptyList(), isLoadingEpg = false) }
            return@LaunchedEffect
        }
        val live = viewModel.liveState.value
        if (live.epgChannelId == reqChannelId && !live.isLoadingEpg) return@LaunchedEffect
        viewModel.updateLive {
            if (viewModel.contextGeneration == reqGen) {
                it.copy(epgChannelId = "", epgEntries = emptyList(), isLoadingEpg = false)
            } else {
                it
            }
        }
        delay(300L)
        viewModel.updateLive {
            if (viewModel.contextGeneration == reqGen) it.copy(isLoadingEpg = true) else it
        }
        try {
            val entries = repository.loadShortEpg(reqSourceId, reqChannelId).getOrDefault(emptyList())
            viewModel.updateLive { prev ->
                if (viewModel.contextGeneration == reqGen &&
                    (prev.highlightedChannelId == reqChannelId ||
                        (prev.highlightedChannelId == null && prev.channels.firstOrNull()?.id == reqChannelId))
                ) {
                    prev.copy(epgChannelId = reqChannelId, epgEntries = entries, isLoadingEpg = false)
                } else {
                    prev
                }
            }
        } finally {
            viewModel.updateLive { prev ->
                if (viewModel.contextGeneration == reqGen && prev.isLoadingEpg) {
                    prev.copy(isLoadingEpg = false)
                } else {
                    prev
                }
            }
        }
    }

    val restoreCategoryIdx = remember(state.selectedCategoryId, state.categories) {
        when (state.selectedCategoryId) {
            LIVE_ALL_ID -> 0
            LIVE_FAVORITES_ID -> 1
            else -> {
                val idx = state.categories.indexOfFirst { it.id == state.selectedCategoryId }
                if (idx >= 0) 2 + idx else 0
            }
        }
    }
    val restoreTargetId = state.highlightedChannelId ?: viewModel.getLastFocusedKey(TvAppViewModel.KEY_LIVE_CHANNEL)
    val restoreChannelIdx = remember(state.channels, restoreTargetId) {
        state.channels.indexOfFirst { it.id == restoreTargetId }.takeIf { it >= 0 }
            ?: if (state.channels.isNotEmpty()) 0 else -1
    }

    LaunchedEffect(focusRestoreToken, isConnecting, state.isLoading, state.hasLoaded, state.errorMessage, connectedInstanceId) {
        if (isConnecting || state.isLoading) return@LaunchedEffect
        val ready = state.isLoadedFor(sourceId) ||
            state.errorMessage != null ||
            sourceId.isBlank() ||
            connectedInstanceId.isBlank()
        if (!ready || !viewModel.hasPendingFocusRestore(TvDestination.LIVE)) return@LaunchedEffect

        suspend fun focusSelectedCategory() {
            val catVisible = categoryListState.layoutInfo.visibleItemsInfo.any { it.index == restoreCategoryIdx }
            if (!catVisible) {
                categoryListState.scrollToItem((restoreCategoryIdx - 2).coerceAtLeast(0))
            }
            withFrameNanos { }
            withFrameNanos { }
            runCatching { categoryRestoreFocus.requestFocus() }
        }

        if (restoreChannelIdx >= 0 && state.channels.isNotEmpty()) {
            val visible = channelListState.layoutInfo.visibleItemsInfo.any { it.index == restoreChannelIdx }
            if (!visible) channelListState.scrollToItem((restoreChannelIdx - 2).coerceAtLeast(0))
            withFrameNanos { }
            withFrameNanos { }
            if (runCatching { channelRestoreFocus.requestFocus() }.isFailure) {
                focusSelectedCategory()
            }
        } else {
            focusSelectedCategory()
        }
        viewModel.consumeFocusRestore(TvDestination.LIVE)
    }

    fun selectCategory(catId: String) {
        if (state.selectedCategoryId == catId) return
        viewModel.clearScrollPosition(TvAppViewModel.KEY_LIVE_CHANNELS)
        viewModel.clearLastFocusedKey(TvAppViewModel.KEY_LIVE_CHANNEL)
        viewModel.updateLive {
            it.copy(
                selectedCategoryId = catId,
                channels = emptyList(),
                currentPage = 0,
                hasMore = false,
                isLoading = true,
                isLoadingMore = false,
                errorMessage = null,
                highlightedChannelId = null,
                epgChannelId = "",
                epgEntries = emptyList(),
                isLoadingEpg = false
            )
        }
    }

    Row(
        modifier = modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(
            modifier = Modifier
                .weight(0.22f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(14.dp))
                .background(palette.surface)
                .padding(10.dp)
        ) {
            TvSectionHeader(title = "Live TV", modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp))
            LazyColumn(
                state = categoryListState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 6.dp, horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item(key = LIVE_ALL_ID) {
                    LiveCategoryRow(
                        label = "All Channels",
                        selected = state.selectedCategoryId == LIVE_ALL_ID,
                        modifier = if (restoreCategoryIdx == 0) Modifier.focusRequester(categoryRestoreFocus) else Modifier,
                        onClick = { selectCategory(LIVE_ALL_ID) }
                    )
                }
                item(key = LIVE_FAVORITES_ID) {
                    LiveCategoryRow(
                        label = "Favorites (${favoriteChannels.size})",
                        selected = state.selectedCategoryId == LIVE_FAVORITES_ID,
                        modifier = if (restoreCategoryIdx == 1) Modifier.focusRequester(categoryRestoreFocus) else Modifier,
                        onClick = { selectCategory(LIVE_FAVORITES_ID) }
                    )
                }
                itemsIndexed(state.categories, key = { idx, c -> "${idx}_${c.id}" }) { idx, cat ->
                    LiveCategoryRow(
                        label = cat.name,
                        selected = state.selectedCategoryId == cat.id,
                        modifier = if (restoreCategoryIdx == 2 + idx) Modifier.focusRequester(categoryRestoreFocus) else Modifier,
                        onClick = { selectCategory(cat.id) }
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(0.44f)
                .fillMaxHeight()
                .focusProperties {
                    enter = {
                        if (restoreChannelIdx >= 0 &&
                            channelListState.layoutInfo.visibleItemsInfo.any { it.index == restoreChannelIdx }
                        ) {
                            channelRestoreFocus
                        } else {
                            FocusRequester.Default
                        }
                    }
                }
                .focusGroup()
        ) {
            when {
                isConnecting && state.channels.isEmpty() && state.selectedCategoryId != LIVE_FAVORITES_ID ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        TvLoadingIndicator("Connecting to server…")
                    }
                state.isLoading && state.channels.isEmpty() ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        TvLoadingIndicator("Loading channels…")
                    }
                state.errorMessage != null && state.channels.isEmpty() ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        TvStatusMessage(
                            "Could not load channels",
                            state.errorMessage.orEmpty(),
                            retryLabel = "Retry",
                            onRetry = {
                                viewModel.clearScrollPosition(TvAppViewModel.KEY_LIVE_CHANNELS)
                                viewModel.clearLastFocusedKey(TvAppViewModel.KEY_LIVE_CHANNEL)
                                viewModel.updateLive {
                                    it.copy(
                                        channels = emptyList(),
                                        currentPage = 0,
                                        hasMore = false,
                                        isLoading = true,
                                        isLoadingMore = false,
                                        errorMessage = null,
                                        reloadKey = it.reloadKey + 1
                                    )
                                }
                            }
                        )
                    }
                state.channels.isEmpty() ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        TvStatusMessage(
                            title = if (state.selectedCategoryId == LIVE_FAVORITES_ID) "No favorite channels" else "No channels found",
                            detail = if (state.selectedCategoryId == LIVE_FAVORITES_ID) "Star a live channel to pin it here." else "Choose another category on the left."
                        )
                    }
                else -> LazyColumn(
                    state = channelListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 6.dp, horizontal = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(state.channels, key = { idx, ch -> "${idx}_${ch.id}" }) { idx, ch ->
                        LiveChannelRow(
                            number = idx + 1,
                            channel = ch,
                            isSelected = highlightedChannel?.id == ch.id,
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
            watchFullscreenFocus = watchFullscreenFocus,
            modifier = Modifier.weight(0.34f)
        )
    }
}

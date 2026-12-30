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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.iptvnator.androidtv.core.model.CatalogueCategory
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.CatalogueSort
import org.iptvnator.androidtv.core.model.EpgEntry
import org.iptvnator.androidtv.core.model.FavoriteItem
import org.iptvnator.androidtv.core.storage.LibraryRepository
import org.iptvnator.androidtv.ui.components.TvLoadingIndicator
import org.iptvnator.androidtv.ui.components.TvSectionHeader
import org.iptvnator.androidtv.ui.components.TvStatusMessage
import org.iptvnator.androidtv.ui.components.redactErrorMessage
import org.iptvnator.androidtv.ui.components.toCatalogueItem
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

private const val LIVE_ALL_ID = "__all__"
private const val LIVE_FAVORITES_ID = "__favorites__"
private const val LIVE_PAGE_SIZE = 40

@Composable
fun LiveTvScreen(
    sourceId: String,
    repository: LibraryRepository,
    favorites: List<FavoriteItem>,
    onPlayChannel: (item: CatalogueItem, channelList: List<CatalogueItem>, index: Int) -> Unit,
    onOpenInVlc: (CatalogueItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTvPalette.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var categories by remember(sourceId) { mutableStateOf<List<CatalogueCategory>>(emptyList()) }
    var selectedCategoryId by remember(sourceId) { mutableStateOf(LIVE_ALL_ID) }
    var channels by remember(sourceId) { mutableStateOf<List<CatalogueItem>>(emptyList()) }
    var currentPage by remember(sourceId) { mutableIntStateOf(0) }
    var hasMore by remember(sourceId) { mutableStateOf(false) }
    var isLoading by remember(sourceId) { mutableStateOf(true) }
    var isLoadingMore by remember(sourceId) { mutableStateOf(false) }
    var errorMessage by remember(sourceId) { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }

    var highlightedChannel by remember(sourceId) { mutableStateOf<CatalogueItem?>(null) }
    var epgEntries by remember(sourceId) { mutableStateOf<List<EpgEntry>>(emptyList()) }
    var isLoadingEpg by remember(sourceId) { mutableStateOf(false) }

    val favoriteIds = remember(favorites, sourceId) {
        favorites.filter { it.sourceId == sourceId && it.kind == CatalogueKind.LIVE }.map { it.itemId }.toSet()
    }
    val favoriteChannels = remember(favorites, sourceId) {
        favorites.filter { it.sourceId == sourceId && it.kind == CatalogueKind.LIVE }.map { it.toCatalogueItem() }
    }

    LaunchedEffect(sourceId, selectedCategoryId, reloadKey) {
        if (sourceId.isBlank()) {
            isLoading = false
            return@LaunchedEffect
        }
        if (selectedCategoryId == LIVE_FAVORITES_ID) {
            channels = favoriteChannels
            hasMore = false
            isLoading = false
            errorMessage = null
            highlightedChannel = favoriteChannels.firstOrNull()
            return@LaunchedEffect
        }
        isLoading = true
        isLoadingMore = false
        errorMessage = null
        val catParam = if (selectedCategoryId == LIVE_ALL_ID) "" else selectedCategoryId
        repository.loadCatalogPage(sourceId, CatalogueKind.LIVE, CatalogueSort.PROVIDER, 0, LIVE_PAGE_SIZE, categoryId = catParam)
            .onSuccess { page ->
                if (categories.isEmpty() || page.categories.isNotEmpty()) categories = page.categories
                channels = page.items
                currentPage = 0
                hasMore = page.hasMore
                highlightedChannel = page.items.firstOrNull()
                listState.scrollToItem(0)
            }
            .onFailure { err -> errorMessage = redactErrorMessage(err.message) }
        isLoading = false
    }

    LaunchedEffect(selectedCategoryId, favoriteChannels) {
        if (selectedCategoryId == LIVE_FAVORITES_ID) {
            channels = favoriteChannels
            if (highlightedChannel != null && favoriteChannels.none { it.id == highlightedChannel?.id }) {
                highlightedChannel = favoriteChannels.firstOrNull()
            }
        }
    }

    val shouldLoadMore by remember(sourceId, selectedCategoryId, reloadKey) {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            hasMore && !isLoading && !isLoadingMore && lastVisible >= channels.size - 8 && channels.isNotEmpty()
        }
    }

    LaunchedEffect(sourceId, selectedCategoryId, reloadKey, shouldLoadMore, channels.size) {
        if (!shouldLoadMore || selectedCategoryId == LIVE_FAVORITES_ID) return@LaunchedEffect
        isLoadingMore = true
        val nextPage = currentPage + 1
        val catParam = if (selectedCategoryId == LIVE_ALL_ID) "" else selectedCategoryId
        repository.loadCatalogPage(sourceId, CatalogueKind.LIVE, CatalogueSort.PROVIDER, nextPage, LIVE_PAGE_SIZE, categoryId = catParam)
            .onSuccess { page ->
                channels = channels + page.items
                currentPage = nextPage
                hasMore = page.hasMore
            }
        isLoadingMore = false
    }

    LaunchedEffect(sourceId, highlightedChannel?.id) {
        val target = highlightedChannel
        if (sourceId.isBlank() || target == null) {
            epgEntries = emptyList()
            isLoadingEpg = false
            return@LaunchedEffect
        }
        epgEntries = emptyList()
        delay(300L)
        isLoadingEpg = true
        epgEntries = repository.loadShortEpg(sourceId, target.id).getOrDefault(emptyList())
        isLoadingEpg = false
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
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 6.dp, horizontal = 2.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item(key = LIVE_ALL_ID) {
                    LiveCategoryRow("All Channels", selectedCategoryId == LIVE_ALL_ID) { selectedCategoryId = LIVE_ALL_ID }
                }
                item(key = LIVE_FAVORITES_ID) {
                    LiveCategoryRow("Favorites (${favoriteChannels.size})", selectedCategoryId == LIVE_FAVORITES_ID) { selectedCategoryId = LIVE_FAVORITES_ID }
                }
                itemsIndexed(categories, key = { idx, c -> "${idx}_${c.id}" }) { _, cat ->
                    LiveCategoryRow(cat.name, selectedCategoryId == cat.id) { selectedCategoryId = cat.id }
                }
            }
        }

        Column(modifier = Modifier.weight(0.44f).fillMaxHeight()) {
            when {
                isLoading && channels.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    TvLoadingIndicator("Loading channels…")
                }
                errorMessage != null && channels.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    TvStatusMessage("Could not load channels", errorMessage.orEmpty(), retryLabel = "Retry", onRetry = { reloadKey++ })
                }
                channels.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    TvStatusMessage(
                        title = if (selectedCategoryId == LIVE_FAVORITES_ID) "No favorite channels" else "No channels found",
                        detail = if (selectedCategoryId == LIVE_FAVORITES_ID) "Star a live channel to pin it here." else "Choose another category on the left."
                    )
                }
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 6.dp, horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(channels, key = { idx, ch -> "${idx}_${ch.id}" }) { idx, ch ->
                        LiveChannelRow(
                            number = idx + 1, channel = ch, isSelected = highlightedChannel?.id == ch.id,
                            isFavorite = ch.id in favoriteIds,
                            onFocusChanged = { focused -> if (focused) highlightedChannel = ch },
                            onClick = { onPlayChannel(ch, channels, idx) }
                        )
                    }
                    if (isLoadingMore) {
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
            epgEntries = epgEntries,
            isLoadingEpg = isLoadingEpg,
            onWatchFullscreen = {
                if (current != null) {
                    val idx = channels.indexOfFirst { it.id == current.id }.coerceAtLeast(0)
                    onPlayChannel(current, channels.ifEmpty { listOf(current) }, idx)
                }
            },
            onToggleFavorite = { if (current != null) scope.launch { repository.toggleFavorite(sourceId, current) } },
            onOpenInVlc = { if (current != null) onOpenInVlc(current) },
            modifier = Modifier.weight(0.34f)
        )
    }
}

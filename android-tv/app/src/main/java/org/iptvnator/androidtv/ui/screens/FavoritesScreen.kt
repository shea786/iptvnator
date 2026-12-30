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
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Tv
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
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import kotlinx.coroutines.flow.distinctUntilChanged
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.FavoriteItem
import org.iptvnator.androidtv.ui.components.TvActionButton
import org.iptvnator.androidtv.ui.components.TvBadge
import org.iptvnator.androidtv.ui.components.TvChip
import org.iptvnator.androidtv.ui.components.TvFocusableCard
import org.iptvnator.androidtv.ui.components.TvSectionHeader
import org.iptvnator.androidtv.ui.components.TvStatusMessage
import org.iptvnator.androidtv.ui.components.kindLabel
import org.iptvnator.androidtv.ui.components.toCatalogueItem
import org.iptvnator.androidtv.ui.navigation.TvDestination
import org.iptvnator.androidtv.ui.state.FavoriteFilter
import org.iptvnator.androidtv.ui.state.TvAppViewModel
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun FavoritesScreen(
    sourceId: String,
    favorites: List<FavoriteItem>,
    viewModel: TvAppViewModel,
    focusRestoreToken: Int,
    onPlayLive: (item: CatalogueItem, channelList: List<CatalogueItem>, index: Int) -> Unit,
    onOpenDetail: (CatalogueItem) -> Unit,
    onRemoveFavorite: (CatalogueItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.favoritesState.collectAsState()
    val savedScroll = remember(sourceId) { viewModel.getScrollPosition(TvAppViewModel.KEY_FAVORITES) }
    val listState = rememberLazyListState(savedScroll.index, savedScroll.offset)
    val allFilterFocus = remember { FocusRequester() }
    val firstItemFocus = remember { FocusRequester() }
    val restoreItemFocus = remember { FocusRequester() }
    var focusedKeyState by remember(sourceId, state.filter) {
        mutableStateOf(viewModel.getLastFocusedKey(TvAppViewModel.KEY_FAVORITES))
    }
    var lastFilter by remember { mutableStateOf(state.filter) }
    var pendingRemoveFocus by remember { mutableStateOf(false) }

    val sourceItems = remember(favorites, sourceId) {
        favorites.filter { it.sourceId == sourceId }
    }
    val liveCount = remember(sourceItems) { sourceItems.count { it.kind == CatalogueKind.LIVE } }
    val movieCount = remember(sourceItems) { sourceItems.count { it.kind == CatalogueKind.MOVIE } }
    val seriesCount = remember(sourceItems) { sourceItems.count { it.kind == CatalogueKind.SERIES } }
    val liveChannelList = remember(sourceItems) {
        sourceItems.filter { it.kind == CatalogueKind.LIVE }.map { it.toCatalogueItem() }
    }
    val filtered = remember(sourceItems, state.filter) {
        when (state.filter) {
            FavoriteFilter.ALL -> sourceItems
            FavoriteFilter.LIVE -> sourceItems.filter { it.kind == CatalogueKind.LIVE }
            FavoriteFilter.MOVIES -> sourceItems.filter { it.kind == CatalogueKind.MOVIE }
            FavoriteFilter.SERIES -> sourceItems.filter { it.kind == CatalogueKind.SERIES }
        }
    }
    val rows = remember(filtered) { filtered.chunked(2) }
    var prevFilteredSize by remember { mutableIntStateOf(filtered.size) }

    LaunchedEffect(listState, filtered.isNotEmpty()) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (idx, off) ->
                if (filtered.isNotEmpty()) {
                    viewModel.saveScrollPosition(TvAppViewModel.KEY_FAVORITES, idx, off)
                }
            }
    }

    LaunchedEffect(state.filter) {
        if (state.filter != lastFilter) {
            lastFilter = state.filter
            listState.scrollToItem(0)
        }
    }

    val restoreIdx = remember(filtered, focusedKeyState) {
        filtered.indexOfFirst { "${it.kind.apiValue}:${it.itemId}" == focusedKeyState }.takeIf { it >= 0 }
            ?: if (filtered.isNotEmpty()) 0 else -1
    }

    LaunchedEffect(focusRestoreToken, filtered.size) {
        if (viewModel.hasPendingFocusRestore(TvDestination.FAVORITES)) {
            if (restoreIdx >= 0 && filtered.isNotEmpty()) {
                val rowIdx = restoreIdx / 2
                val visible = listState.layoutInfo.visibleItemsInfo.any { it.index == rowIdx }
                if (!visible) listState.scrollToItem((rowIdx - 1).coerceAtLeast(0))
                withFrameNanos { }
                withFrameNanos { }
                if (runCatching { restoreItemFocus.requestFocus() }.isFailure) {
                    runCatching { allFilterFocus.requestFocus() }
                }
            } else {
                withFrameNanos { }
                withFrameNanos { }
                runCatching { allFilterFocus.requestFocus() }
            }
            viewModel.consumeFocusRestore(TvDestination.FAVORITES)
        }
    }

    LaunchedEffect(filtered.size) {
        if (filtered.size < prevFilteredSize && pendingRemoveFocus) {
            pendingRemoveFocus = false
            if (filtered.isEmpty()) {
                withFrameNanos { }
                withFrameNanos { }
                runCatching { allFilterFocus.requestFocus() }
            } else {
                val rowIdx = restoreIdx / 2
                val visible = listState.layoutInfo.visibleItemsInfo.any { it.index == rowIdx }
                if (!visible) listState.scrollToItem((rowIdx - 1).coerceAtLeast(0))
                withFrameNanos { }
                withFrameNanos { }
                if (runCatching { restoreItemFocus.requestFocus() }.isFailure) {
                    runCatching { allFilterFocus.requestFocus() }
                }
            }
        }
        prevFilteredSize = filtered.size
    }

    fun selectFilter(filter: FavoriteFilter) {
        if (state.filter == filter) return
        viewModel.clearScrollPosition(TvAppViewModel.KEY_FAVORITES)
        viewModel.clearLastFocusedKey(TvAppViewModel.KEY_FAVORITES)
        focusedKeyState = null
        viewModel.updateFavorites { it.copy(filter = filter) }
    }

    val chipDownModifier = Modifier.focusProperties {
        down = when {
            filtered.isEmpty() -> FocusRequester.Default
            restoreIdx >= 0 && listState.layoutInfo.visibleItemsInfo.any { it.index == restoreIdx / 2 } -> restoreItemFocus
            listState.layoutInfo.visibleItemsInfo.any { it.index == 0 } -> firstItemFocus
            else -> FocusRequester.Default
        }
    }

    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        TvSectionHeader(title = "Favorites", count = sourceItems.size)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TvChip(
                "All (${sourceItems.size})",
                state.filter == FavoriteFilter.ALL,
                onClick = { selectFilter(FavoriteFilter.ALL) },
                modifier = chipDownModifier.focusRequester(allFilterFocus)
            )
            TvChip(
                "Live ($liveCount)",
                state.filter == FavoriteFilter.LIVE,
                onClick = { selectFilter(FavoriteFilter.LIVE) },
                modifier = chipDownModifier
            )
            TvChip(
                "Movies ($movieCount)",
                state.filter == FavoriteFilter.MOVIES,
                onClick = { selectFilter(FavoriteFilter.MOVIES) },
                modifier = chipDownModifier
            )
            TvChip(
                "Series ($seriesCount)",
                state.filter == FavoriteFilter.SERIES,
                onClick = { selectFilter(FavoriteFilter.SERIES) },
                modifier = chipDownModifier
            )
        }

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TvStatusMessage(
                    title = "No favorites saved",
                    detail = "Select Favorite on any live channel, movie, or series to see it here."
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 8.dp, horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                itemsIndexed(items = rows, key = { rowIdx, _ -> "fav_row_$rowIdx" }) { rowIdx, row ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        row.forEachIndexed { colIdx, fav ->
                            val itemIdx = rowIdx * 2 + colIdx
                            val item = fav.toCatalogueItem()
                            val key = "${item.kind.apiValue}:${item.id}"
                            FavoriteTile(
                                item = item,
                                cardModifier = Modifier
                                    .then(if (itemIdx == 0) Modifier.focusRequester(firstItemFocus) else Modifier)
                                    .then(if (itemIdx == restoreIdx) Modifier.focusRequester(restoreItemFocus) else Modifier),
                                onCardFocusChanged = { focused ->
                                    if (focused) {
                                        focusedKeyState = key
                                        viewModel.saveLastFocusedKey(TvAppViewModel.KEY_FAVORITES, key)
                                    }
                                },
                                onOpen = {
                                    focusedKeyState = key
                                    viewModel.saveLastFocusedKey(TvAppViewModel.KEY_FAVORITES, key)
                                    if (item.kind == CatalogueKind.LIVE) {
                                        val idx = liveChannelList.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
                                        onPlayLive(item, liveChannelList.ifEmpty { listOf(item) }, idx)
                                    } else {
                                        onOpenDetail(item)
                                    }
                                },
                                onRemove = {
                                    val nextItem = filtered.getOrNull(itemIdx + 1) ?: filtered.getOrNull(itemIdx - 1)
                                    val nextKey = nextItem?.let { "${it.kind.apiValue}:${it.itemId}" }
                                    focusedKeyState = nextKey
                                    if (nextKey != null) {
                                        viewModel.saveLastFocusedKey(TvAppViewModel.KEY_FAVORITES, nextKey)
                                    } else {
                                        viewModel.clearLastFocusedKey(TvAppViewModel.KEY_FAVORITES)
                                    }
                                    pendingRemoveFocus = true
                                    onRemoveFavorite(item)
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (row.size == 1) Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoriteTile(
    item: CatalogueItem,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    cardModifier: Modifier = Modifier,
    onCardFocusChanged: ((Boolean) -> Unit)? = null
) {
    val palette = LocalTvPalette.current
    val fallbackIcon = when (item.kind) {
        CatalogueKind.LIVE -> Icons.Rounded.LiveTv
        CatalogueKind.MOVIE -> Icons.Rounded.Movie
        CatalogueKind.SERIES -> Icons.Rounded.Tv
    }
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TvFocusableCard(
            onClick = onOpen, focusedScale = 1.02f, onFocusChanged = onCardFocusChanged,
            modifier = cardModifier.weight(1f)
        ) {
            Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(width = 64.dp, height = 56.dp).clip(RoundedCornerShape(8.dp)).background(palette.surfaceElevated),
                    contentAlignment = Alignment.Center
                ) {
                    if (item.imageUrl.isNotBlank()) {
                        AsyncImage(
                            model = item.imageUrl, contentDescription = item.name,
                            contentScale = if (item.kind == CatalogueKind.LIVE) ContentScale.Fit else ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().then(if (item.kind == CatalogueKind.LIVE) Modifier.padding(4.dp) else Modifier)
                        )
                    } else {
                        Icon(imageVector = fallbackIcon, contentDescription = null, tint = palette.textMuted.copy(alpha = 0.6f), modifier = Modifier.size(24.dp))
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(text = item.name, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TvBadge(text = kindLabel(item.kind), background = palette.surfaceElevated, contentColor = palette.textSecondary)
                }
            }
        }
        TvActionButton(label = "Remove", icon = Icons.Rounded.DeleteOutline, danger = true, onClick = onRemove)
    }
}

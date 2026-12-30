package org.iptvnator.androidtv.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.FavoriteItem
import org.iptvnator.androidtv.core.model.HistoryItem
import org.iptvnator.androidtv.core.model.PlaybackProgress
import org.iptvnator.androidtv.ui.components.PosterCard
import org.iptvnator.androidtv.ui.components.TvSectionHeader
import org.iptvnator.androidtv.ui.components.formatDurationMs
import org.iptvnator.androidtv.ui.components.kindLabel
import org.iptvnator.androidtv.ui.components.toCatalogueItem

@Composable
internal fun HomeShelf(
    title: String,
    count: Int,
    listState: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TvSectionHeader(title = title, count = count)
        LazyRow(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            content = content
        )
    }
}

@Composable
internal fun ContinueWatchingShelf(
    items: List<PlaybackProgress>,
    listState: LazyListState,
    savedFocusKey: String?,
    restoreFocus: FocusRequester,
    onFocusKey: (String) -> Unit,
    onFocusHero: (HeroBannerData) -> Unit,
    onOpenDetail: (CatalogueItem) -> Unit
) {
    HomeShelf(title = "Continue Watching", count = items.size, listState = listState) {
        itemsIndexed(items, key = { idx, p -> "cw_${idx}_${p.compositeKey}" }) { _, p ->
            val item = p.toCatalogueItem()
            val key = "cw:${p.compositeKey}"
            PosterCard(
                title = item.name,
                imageUrl = item.imageUrl,
                kind = item.kind,
                subtitle = "${formatDurationMs(p.positionMs)} watched",
                progressFraction = p.fraction,
                cardWidth = 148.dp,
                modifier = if (savedFocusKey == key) Modifier.focusRequester(restoreFocus) else Modifier,
                onFocusChanged = { focused ->
                    if (focused) {
                        onFocusKey(key)
                        onFocusHero(
                            HeroBannerData(
                                title = item.name,
                                badge = "Continue Watching",
                                metadata = "${kindLabel(item.kind)} · ${formatDurationMs(p.positionMs)}",
                                imageUrl = item.imageUrl,
                                progressFraction = p.fraction,
                                item = item
                            )
                        )
                    }
                },
                onClick = { onFocusKey(key); onOpenDetail(item) }
            )
        }
    }
}

@Composable
internal fun FavoritesShelf(
    items: List<FavoriteItem>,
    listState: LazyListState,
    savedFocusKey: String?,
    restoreFocus: FocusRequester,
    onFocusKey: (String) -> Unit,
    onFocusHero: (HeroBannerData) -> Unit,
    onPlayLive: (item: CatalogueItem, channelList: List<CatalogueItem>, index: Int) -> Unit,
    onOpenDetail: (CatalogueItem) -> Unit
) {
    HomeShelf(title = "Favorites", count = items.size, listState = listState) {
        itemsIndexed(items, key = { idx, f -> "fav_${idx}_${f.compositeKey}" }) { _, f ->
            val item = f.toCatalogueItem()
            val isLive = item.kind == CatalogueKind.LIVE
            val key = "fav:${f.compositeKey}"
            PosterCard(
                title = item.name,
                imageUrl = item.imageUrl,
                kind = item.kind,
                badge = kindLabel(item.kind),
                isFavorite = true,
                cardWidth = if (isLive) 196.dp else 142.dp,
                aspectRatio = if (isLive) 16f / 9f else 2f / 3f,
                modifier = if (savedFocusKey == key) Modifier.focusRequester(restoreFocus) else Modifier,
                onFocusChanged = { focused ->
                    if (focused) {
                        onFocusKey(key)
                        onFocusHero(HeroBannerData(item.name, "Favorite", kindLabel(item.kind), item.imageUrl, item = item))
                    }
                },
                onClick = {
                    onFocusKey(key)
                    if (isLive) onPlayLive(item, listOf(item), 0) else onOpenDetail(item)
                }
            )
        }
    }
}

@Composable
internal fun HistoryShelf(
    items: List<HistoryItem>,
    listState: LazyListState,
    savedFocusKey: String?,
    restoreFocus: FocusRequester,
    onFocusKey: (String) -> Unit,
    onFocusHero: (HeroBannerData) -> Unit,
    onPlayLive: (item: CatalogueItem, channelList: List<CatalogueItem>, index: Int) -> Unit,
    onOpenDetail: (CatalogueItem) -> Unit
) {
    HomeShelf(title = "Recently Viewed", count = items.size, listState = listState) {
        itemsIndexed(items, key = { idx, h -> "hist_${idx}_${h.compositeKey}" }) { _, h ->
            val item = h.toCatalogueItem()
            val isLive = item.kind == CatalogueKind.LIVE
            val key = "hist:${h.compositeKey}"
            PosterCard(
                title = item.name,
                imageUrl = item.imageUrl,
                kind = item.kind,
                subtitle = kindLabel(item.kind),
                cardWidth = if (isLive) 196.dp else 142.dp,
                aspectRatio = if (isLive) 16f / 9f else 2f / 3f,
                modifier = if (savedFocusKey == key) Modifier.focusRequester(restoreFocus) else Modifier,
                onFocusChanged = { focused ->
                    if (focused) {
                        onFocusKey(key)
                        onFocusHero(HeroBannerData(item.name, "Recently Viewed", kindLabel(item.kind), item.imageUrl, item = item))
                    }
                },
                onClick = {
                    onFocusKey(key)
                    if (isLive) onPlayLive(item, listOf(item), 0) else onOpenDetail(item)
                }
            )
        }
    }
}

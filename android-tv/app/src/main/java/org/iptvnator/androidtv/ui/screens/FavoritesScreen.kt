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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil.compose.AsyncImage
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
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

private enum class FavoriteFilter(val label: String) {
    ALL("All"), LIVE("Live"), MOVIES("Movies"), SERIES("Series")
}

@Composable
fun FavoritesScreen(
    sourceId: String,
    favorites: List<FavoriteItem>,
    onPlayLive: (item: CatalogueItem, channelList: List<CatalogueItem>, index: Int) -> Unit,
    onOpenDetail: (CatalogueItem) -> Unit,
    onRemoveFavorite: (CatalogueItem) -> Unit,
    modifier: Modifier = Modifier
) {
    var filter by remember { mutableStateOf(FavoriteFilter.ALL) }
    val sourceItems = remember(favorites, sourceId) {
        favorites.filter { it.sourceId == sourceId }
    }
    val liveCount = remember(sourceItems) { sourceItems.count { it.kind == CatalogueKind.LIVE } }
    val movieCount = remember(sourceItems) { sourceItems.count { it.kind == CatalogueKind.MOVIE } }
    val seriesCount = remember(sourceItems) { sourceItems.count { it.kind == CatalogueKind.SERIES } }
    val liveChannelList = remember(sourceItems) {
        sourceItems.filter { it.kind == CatalogueKind.LIVE }.map { it.toCatalogueItem() }
    }

    val filtered = remember(sourceItems, filter) {
        when (filter) {
            FavoriteFilter.ALL -> sourceItems
            FavoriteFilter.LIVE -> sourceItems.filter { it.kind == CatalogueKind.LIVE }
            FavoriteFilter.MOVIES -> sourceItems.filter { it.kind == CatalogueKind.MOVIE }
            FavoriteFilter.SERIES -> sourceItems.filter { it.kind == CatalogueKind.SERIES }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        TvSectionHeader(title = "Favorites", count = sourceItems.size)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TvChip("All (${sourceItems.size})", filter == FavoriteFilter.ALL, onClick = { filter = FavoriteFilter.ALL })
            TvChip("Live ($liveCount)", filter == FavoriteFilter.LIVE, onClick = { filter = FavoriteFilter.LIVE })
            TvChip("Movies ($movieCount)", filter == FavoriteFilter.MOVIES, onClick = { filter = FavoriteFilter.MOVIES })
            TvChip("Series ($seriesCount)", filter == FavoriteFilter.SERIES, onClick = { filter = FavoriteFilter.SERIES })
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
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                itemsIndexed(
                    items = filtered.chunked(2),
                    key = { rowIdx, _ -> "fav_row_$rowIdx" }
                ) { _, row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        row.forEach { fav ->
                            val item = fav.toCatalogueItem()
                            FavoriteTile(
                                item = item,
                                onOpen = {
                                    if (item.kind == CatalogueKind.LIVE) {
                                        val idx = liveChannelList.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
                                        onPlayLive(item, liveChannelList.ifEmpty { listOf(item) }, idx)
                                    } else {
                                        onOpenDetail(item)
                                    }
                                },
                                onRemove = { onRemoveFavorite(item) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (row.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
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
    modifier: Modifier = Modifier
) {
    val palette = LocalTvPalette.current
    val fallbackIcon = when (item.kind) {
        CatalogueKind.LIVE -> Icons.Rounded.LiveTv
        CatalogueKind.MOVIE -> Icons.Rounded.Movie
        CatalogueKind.SERIES -> Icons.Rounded.Tv
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TvFocusableCard(
            onClick = onOpen,
            focusedScale = 1.02f,
            modifier = Modifier.weight(1f)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 64.dp, height = 56.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.surfaceElevated),
                    contentAlignment = Alignment.Center
                ) {
                    if (item.imageUrl.isNotBlank()) {
                        AsyncImage(
                            model = item.imageUrl,
                            contentDescription = item.name,
                            contentScale = if (item.kind == CatalogueKind.LIVE) ContentScale.Fit else ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .then(if (item.kind == CatalogueKind.LIVE) Modifier.padding(4.dp) else Modifier)
                        )
                    } else {
                        Icon(
                            imageVector = fallbackIcon,
                            contentDescription = null,
                            tint = palette.textMuted.copy(alpha = 0.6f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = item.name,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TvBadge(
                        text = kindLabel(item.kind),
                        background = palette.surfaceElevated,
                        contentColor = palette.textSecondary
                    )
                }
            }
        }
        TvActionButton(
            label = "Remove",
            icon = Icons.Rounded.DeleteOutline,
            danger = true,
            onClick = onRemove
        )
    }
}

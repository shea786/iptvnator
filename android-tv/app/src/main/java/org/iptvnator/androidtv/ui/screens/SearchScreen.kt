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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

private enum class SearchScope(val label: String) {
    ALL("All"), LIVE("Live"), MOVIES("Movies"), SERIES("Series")
}

@Composable
fun SearchScreen(
    sourceId: String,
    repository: LibraryRepository,
    favorites: List<FavoriteItem>,
    onPlayLive: (item: CatalogueItem, channelList: List<CatalogueItem>, index: Int) -> Unit,
    onOpenDetail: (CatalogueItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTvPalette.current
    var query by remember(sourceId) { mutableStateOf("") }
    var submittedQuery by remember(sourceId) { mutableStateOf("") }
    var scopeFilter by remember(sourceId) { mutableStateOf(SearchScope.ALL) }
    var showInputDialog by remember { mutableStateOf(false) }
    var searchTrigger by remember { mutableIntStateOf(0) }

    var isSearching by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var liveResults by remember(sourceId) { mutableStateOf<List<CatalogueItem>>(emptyList()) }
    var movieResults by remember(sourceId) { mutableStateOf<List<CatalogueItem>>(emptyList()) }
    var seriesResults by remember(sourceId) { mutableStateOf<List<CatalogueItem>>(emptyList()) }

    val favoriteKeys = remember(favorites, sourceId) {
        favorites.filter { it.sourceId == sourceId }.map { it.compositeKey }.toSet()
    }

    LaunchedEffect(sourceId, submittedQuery, scopeFilter, searchTrigger) {
        val q = submittedQuery.trim()
        if (sourceId.isBlank() || q.isEmpty()) {
            liveResults = emptyList()
            movieResults = emptyList()
            seriesResults = emptyList()
            errorMessage = null
            isSearching = false
            return@LaunchedEffect
        }
        isSearching = true
        errorMessage = null
        coroutineScope {
            val liveDef = if (scopeFilter == SearchScope.ALL || scopeFilter == SearchScope.LIVE) {
                async { repository.loadCatalogPage(sourceId, CatalogueKind.LIVE, CatalogueSort.TITLE, 0, 24, query = q) }
            } else null
            val movDef = if (scopeFilter == SearchScope.ALL || scopeFilter == SearchScope.MOVIES) {
                async { repository.loadCatalogPage(sourceId, CatalogueKind.MOVIE, CatalogueSort.TITLE, 0, 24, query = q) }
            } else null
            val serDef = if (scopeFilter == SearchScope.ALL || scopeFilter == SearchScope.SERIES) {
                async { repository.loadCatalogPage(sourceId, CatalogueKind.SERIES, CatalogueSort.TITLE, 0, 24, query = q) }
            } else null

            val liveRes = liveDef?.await()
            val movRes = movDef?.await()
            val serRes = serDef?.await()

            liveResults = liveRes?.getOrNull()?.items.orEmpty()
            movieResults = movRes?.getOrNull()?.items.orEmpty()
            seriesResults = serRes?.getOrNull()?.items.orEmpty()

            val firstErr = liveRes?.exceptionOrNull() ?: movRes?.exceptionOrNull() ?: serRes?.exceptionOrNull()
            if (liveResults.isEmpty() && movieResults.isEmpty() && seriesResults.isEmpty() && firstErr != null) {
                errorMessage = redactErrorMessage(firstErr.message)
            }
        }
        isSearching = false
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
                onClick = { showInputDialog = true },
                focusedScale = 1.02f,
                modifier = Modifier.weight(1f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = palette.accent, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (query.isBlank()) "Press OK to enter a search query…" else query,
                        fontSize = 15.sp,
                        color = if (query.isBlank()) palette.textMuted else palette.textPrimary,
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
                    if (query.isBlank()) showInputDialog = true
                    else {
                        submittedQuery = query
                        searchTrigger++
                    }
                }
            )
            if (query.isNotBlank() || submittedQuery.isNotBlank()) {
                TvActionButton(
                    label = "Clear",
                    icon = Icons.Rounded.Close,
                    onClick = {
                        query = ""
                        submittedQuery = ""
                    }
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SearchScope.entries.forEach { scope ->
                TvChip(label = scope.label, selected = scopeFilter == scope, onClick = { scopeFilter = scope })
            }
        }

        when {
            submittedQuery.isBlank() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TvStatusMessage("Search your catalog", "Find live channels, movies, and series from your server.")
            }
            isSearching -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TvLoadingIndicator("Searching for \"$submittedQuery\"…")
            }
            errorMessage != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TvStatusMessage("Search failed", errorMessage.orEmpty(), retryLabel = "Retry", onRetry = { searchTrigger++ })
            }
            liveResults.isEmpty() && movieResults.isEmpty() && seriesResults.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TvStatusMessage("No results", "No matches found for \"$submittedQuery\".")
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                if (liveResults.isNotEmpty()) {
                    item(key = "hdr_live") { TvSectionHeader("Live Channels", count = liveResults.size) }
                    itemsIndexed(liveResults.chunked(3), key = { rIdx, _ -> "live_row_$rIdx" }) { rIdx, row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEachIndexed { cIdx, ch ->
                                val idx = rIdx * 3 + cIdx
                                TvFocusableCard(onClick = { onPlayLive(ch, liveResults, idx) }, focusedScale = 1.03f, modifier = Modifier.weight(1f)) {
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
                if (movieResults.isNotEmpty()) {
                    item(key = "hdr_mov") { TvSectionHeader("Movies", count = movieResults.size) }
                    itemsIndexed(movieResults.chunked(5), key = { rIdx, _ -> "mov_row_$rIdx" }) { _, row ->
                        PosterGridRow(row, CatalogueKind.MOVIE, sourceId, favoriteKeys, onOpenDetail)
                    }
                }
                if (seriesResults.isNotEmpty()) {
                    item(key = "hdr_ser") { TvSectionHeader("Series", count = seriesResults.size) }
                    itemsIndexed(seriesResults.chunked(5), key = { rIdx, _ -> "ser_row_$rIdx" }) { _, row ->
                        PosterGridRow(row, CatalogueKind.SERIES, sourceId, favoriteKeys, onOpenDetail)
                    }
                }
            }
        }
    }

    if (showInputDialog) {
        TvTextInputDialog(
            title = "Search Catalog",
            initialValue = query,
            placeholder = "Channel, movie, or series name",
            confirmLabel = "Search",
            onConfirm = {
                query = it
                submittedQuery = it
                searchTrigger++
                showInputDialog = false
            },
            onDismiss = { showInputDialog = false }
        )
    }
}

@Composable
private fun PosterGridRow(
    row: List<CatalogueItem>,
    kind: CatalogueKind,
    sourceId: String,
    favoriteKeys: Set<String>,
    onOpenDetail: (CatalogueItem) -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        row.forEach { item ->
            PosterCard(
                title = item.name,
                imageUrl = item.imageUrl,
                kind = kind,
                rating = item.rating,
                isFavorite = "$sourceId:${kind.apiValue}:${item.id}" in favoriteKeys,
                cardWidth = Dp.Unspecified,
                modifier = Modifier.weight(1f),
                onClick = { onOpenDetail(item) }
            )
        }
        repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
    }
}

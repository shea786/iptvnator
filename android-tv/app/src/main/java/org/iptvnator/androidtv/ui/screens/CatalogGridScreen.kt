package org.iptvnator.androidtv.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Category
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import org.iptvnator.androidtv.core.model.CatalogueCategory
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.CatalogueSort
import org.iptvnator.androidtv.core.model.FavoriteItem
import org.iptvnator.androidtv.core.storage.LibraryRepository
import org.iptvnator.androidtv.ui.components.PosterCard
import org.iptvnator.androidtv.ui.components.TvActionButton
import org.iptvnator.androidtv.ui.components.TvCategoryPickerDialog
import org.iptvnator.androidtv.ui.components.TvChip
import org.iptvnator.androidtv.ui.components.TvLoadingIndicator
import org.iptvnator.androidtv.ui.components.TvSectionHeader
import org.iptvnator.androidtv.ui.components.TvStatusMessage
import org.iptvnator.androidtv.ui.components.redactErrorMessage
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

private const val CATALOG_PAGE_SIZE = 40

@Composable
fun CatalogGridScreen(
    sourceId: String,
    kind: CatalogueKind,
    repository: LibraryRepository,
    favorites: List<FavoriteItem>,
    onOpenDetail: (CatalogueItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTvPalette.current
    val gridState = rememberLazyGridState()
    var sort by remember(sourceId, kind) { mutableStateOf(CatalogueSort.RECENT) }
    var selectedCategoryId by remember(sourceId, kind) { mutableStateOf("") }
    var categories by remember(sourceId, kind) { mutableStateOf<List<CatalogueCategory>>(emptyList()) }
    var items by remember(sourceId, kind) { mutableStateOf<List<CatalogueItem>>(emptyList()) }
    var totalCount by remember(sourceId, kind) { mutableIntStateOf(0) }
    var currentPage by remember(sourceId, kind) { mutableIntStateOf(0) }
    var hasMore by remember(sourceId, kind) { mutableStateOf(false) }
    var isLoading by remember(sourceId, kind) { mutableStateOf(true) }
    var isLoadingMore by remember(sourceId, kind) { mutableStateOf(false) }
    var errorMessage by remember(sourceId, kind) { mutableStateOf<String?>(null) }
    var showCategoryPicker by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }

    val favoriteIds = remember(favorites, sourceId, kind) {
        favorites.filter { it.sourceId == sourceId && it.kind == kind }.map { it.itemId }.toSet()
    }
    val selectedCategoryName = remember(categories, selectedCategoryId) {
        if (selectedCategoryId.isBlank()) "All"
        else categories.firstOrNull { it.id == selectedCategoryId }?.name ?: "Selected"
    }
    val screenTitle = if (kind == CatalogueKind.MOVIE) "Movies" else "Series"

    LaunchedEffect(sourceId, kind, sort, selectedCategoryId, reloadKey) {
        if (sourceId.isBlank()) {
            isLoading = false
            return@LaunchedEffect
        }
        isLoading = true
        isLoadingMore = false
        errorMessage = null
        repository.loadCatalogPage(
            sourceId = sourceId,
            kind = kind,
            sort = sort,
            page = 0,
            limit = CATALOG_PAGE_SIZE,
            categoryId = selectedCategoryId
        ).onSuccess { page ->
            if (categories.isEmpty() || page.categories.isNotEmpty()) {
                categories = page.categories
            }
            items = page.items
            totalCount = page.total.coerceAtLeast(page.items.size)
            currentPage = 0
            hasMore = page.hasMore
            gridState.scrollToItem(0)
        }.onFailure { err ->
            errorMessage = redactErrorMessage(err.message)
        }
        isLoading = false
    }

    val shouldLoadMore by remember(sourceId, kind, sort, selectedCategoryId, reloadKey) {
        derivedStateOf {
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            hasMore && !isLoading && !isLoadingMore && lastVisible >= items.size - 10 && items.isNotEmpty()
        }
    }

    LaunchedEffect(sourceId, kind, sort, selectedCategoryId, reloadKey, shouldLoadMore, items.size) {
        if (!shouldLoadMore) return@LaunchedEffect
        isLoadingMore = true
        val nextPage = currentPage + 1
        repository.loadCatalogPage(
            sourceId = sourceId,
            kind = kind,
            sort = sort,
            page = nextPage,
            limit = CATALOG_PAGE_SIZE,
            categoryId = selectedCategoryId
        ).onSuccess { page ->
            items = items + page.items
            totalCount = page.total.coerceAtLeast(items.size)
            currentPage = nextPage
            hasMore = page.hasMore
        }
        isLoadingMore = false
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TvSectionHeader(title = screenTitle, count = totalCount.takeIf { it > 0 })
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TvActionButton(
                    label = "Category: $selectedCategoryName",
                    icon = Icons.Rounded.Category,
                    onClick = { showCategoryPicker = true }
                )
                CatalogueSort.entries.forEach { option ->
                    val shortLabel = when (option) {
                        CatalogueSort.RECENT -> "Recent"
                        CatalogueSort.TITLE -> "Title"
                        CatalogueSort.PROVIDER -> "Provider"
                    }
                    TvChip(
                        label = shortLabel,
                        selected = sort == option,
                        onClick = { sort = option }
                    )
                }
            }
        }

        when {
            isLoading && items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TvLoadingIndicator(label = "Loading ${screenTitle.lowercase()}…")
            }
            errorMessage != null && items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TvStatusMessage(
                    title = "Could not load ${screenTitle.lowercase()}",
                    detail = errorMessage.orEmpty(),
                    retryLabel = "Retry",
                    onRetry = { reloadKey++ }
                )
            }
            items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TvStatusMessage(
                    title = "No ${screenTitle.lowercase()} found",
                    detail = "Try choosing another category or sort order."
                )
            }
            else -> LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(5),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                itemsIndexed(items, key = { idx, item -> "${idx}_${item.id}" }) { _, item ->
                    PosterCard(
                        title = item.name,
                        imageUrl = item.imageUrl,
                        kind = kind,
                        rating = item.rating,
                        isFavorite = item.id in favoriteIds,
                        cardWidth = Dp.Unspecified,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onOpenDetail(item) }
                    )
                }
                if (isLoadingMore) {
                    item(key = "loading_more", span = { GridItemSpan(5) }) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Loading more…", fontSize = 14.sp, color = palette.textMuted)
                        }
                    }
                }
            }
        }
    }

    if (showCategoryPicker) {
        TvCategoryPickerDialog(
            title = "$screenTitle Categories",
            categories = categories,
            selectedCategoryId = selectedCategoryId,
            onSelect = { categoryId ->
                selectedCategoryId = categoryId
                showCategoryPicker = false
            },
            onDismiss = { showCategoryPicker = false }
        )
    }
}

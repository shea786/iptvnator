package org.iptvnator.androidtv.ui.screens

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Category
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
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
import org.iptvnator.androidtv.ui.navigation.TvDestination
import org.iptvnator.androidtv.ui.state.TvAppViewModel
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

private const val CATALOG_PAGE_SIZE = 40

@Composable
fun CatalogGridScreen(
    sourceId: String,
    connectedInstanceId: String,
    kind: CatalogueKind,
    repository: LibraryRepository,
    favorites: List<FavoriteItem>,
    viewModel: TvAppViewModel,
    focusRestoreToken: Int,
    onOpenDetail: (CatalogueItem) -> Unit,
    modifier: Modifier = Modifier,
    isConnecting: Boolean = false
) {
    val stateKey = if (kind == CatalogueKind.MOVIE) {
        TvAppViewModel.KEY_CATALOG_MOVIE
    } else {
        TvAppViewModel.KEY_CATALOG_SERIES
    }
    key(stateKey) {
        CatalogGridContent(
            sourceId = sourceId,
            connectedInstanceId = connectedInstanceId,
            kind = kind,
            stateKey = stateKey,
            repository = repository,
            favorites = favorites,
            viewModel = viewModel,
            focusRestoreToken = focusRestoreToken,
            onOpenDetail = onOpenDetail,
            isConnecting = isConnecting,
            modifier = modifier
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun CatalogGridContent(
    sourceId: String,
    connectedInstanceId: String,
    kind: CatalogueKind,
    stateKey: String,
    repository: LibraryRepository,
    favorites: List<FavoriteItem>,
    viewModel: TvAppViewModel,
    focusRestoreToken: Int,
    onOpenDetail: (CatalogueItem) -> Unit,
    isConnecting: Boolean,
    modifier: Modifier = Modifier
) {
    val palette = LocalTvPalette.current
    val destination = if (kind == CatalogueKind.MOVIE) TvDestination.MOVIES else TvDestination.SERIES
    val state by viewModel.catalogStateFor(kind).collectAsState()
    val savedScroll = remember(sourceId, stateKey) { viewModel.getScrollPosition(stateKey) }
    val gridState = rememberLazyGridState(savedScroll.index, savedScroll.offset)
    var showCategoryPicker by remember { mutableStateOf(false) }
    val restoreItemFocus = remember { FocusRequester() }
    val categoryButtonFocus = remember { FocusRequester() }

    val favoriteIds = remember(favorites, sourceId, kind) {
        favorites.filter { it.sourceId == sourceId && it.kind == kind }.map { it.itemId }.toSet()
    }
    val selectedCategoryName = remember(state.categories, state.selectedCategoryId) {
        if (state.selectedCategoryId.isBlank()) "All"
        else state.categories.firstOrNull { it.id == state.selectedCategoryId }?.name ?: "Selected"
    }
    val screenTitle = if (kind == CatalogueKind.MOVIE) "Movies" else "Series"

    LaunchedEffect(gridState, state.items.isNotEmpty(), state.isLoading) {
        snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (idx, off) ->
                if (state.items.isNotEmpty() && !state.isLoading) {
                    viewModel.saveScrollPosition(stateKey, idx, off)
                }
            }
    }

    LaunchedEffect(connectedInstanceId, sourceId, kind, state.sort, state.selectedCategoryId, state.reloadKey) {
        val reqGen = viewModel.contextGeneration
        val reqSourceId = sourceId
        val reqCategoryId = state.selectedCategoryId
        val reqSort = state.sort
        val reqReloadKey = state.reloadKey
        if (connectedInstanceId.isBlank() || reqSourceId.isBlank()) {
            viewModel.updateCatalog(kind) { it.copy(isLoading = false) }
            return@LaunchedEffect
        }
        if (viewModel.catalogStateFor(kind).value.isLoadedFor(reqSourceId)) return@LaunchedEffect
        viewModel.updateCatalog(kind) { prev ->
            if (viewModel.contextGeneration != reqGen ||
                prev.selectedCategoryId != reqCategoryId ||
                prev.sort != reqSort ||
                prev.reloadKey != reqReloadKey
            ) {
                prev
            } else {
                prev.copy(isLoading = true, isLoadingMore = false, errorMessage = null)
            }
        }
        try {
            repository.loadCatalogPage(
                sourceId = reqSourceId,
                kind = kind,
                sort = reqSort,
                page = 0,
                limit = CATALOG_PAGE_SIZE,
                categoryId = reqCategoryId
            ).onSuccess { page ->
                var applied = false
                viewModel.updateCatalog(kind) { prev ->
                    if (viewModel.contextGeneration != reqGen ||
                        prev.selectedCategoryId != reqCategoryId ||
                        prev.sort != reqSort ||
                        prev.reloadKey != reqReloadKey
                    ) {
                        applied = false
                        prev
                    } else {
                        applied = true
                        prev.copy(
                            loadedSourceId = reqSourceId,
                            loadedCategoryId = reqCategoryId,
                            loadedSort = reqSort,
                            loadedReloadKey = reqReloadKey,
                            hasLoaded = true,
                            categories = if (prev.categories.isEmpty() || page.categories.isNotEmpty()) page.categories else prev.categories,
                            items = page.items,
                            totalCount = page.total.coerceAtLeast(page.items.size),
                            currentPage = 0,
                            hasMore = page.hasMore,
                            isLoading = false,
                            isLoadingMore = false,
                            errorMessage = null
                        )
                    }
                }
                if (applied) gridState.scrollToItem(0)
            }.onFailure { err ->
                viewModel.updateCatalog(kind) { prev ->
                    if (viewModel.contextGeneration != reqGen ||
                        prev.selectedCategoryId != reqCategoryId ||
                        prev.sort != reqSort ||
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
            viewModel.updateCatalog(kind) { prev ->
                if (viewModel.contextGeneration == reqGen &&
                    prev.selectedCategoryId == reqCategoryId &&
                    prev.sort == reqSort &&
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

    LaunchedEffect(connectedInstanceId, sourceId, kind, state.sort, state.selectedCategoryId, state.reloadKey) {
        val reqGen = viewModel.contextGeneration
        val reqSourceId = sourceId
        val reqCategoryId = state.selectedCategoryId
        val reqSort = state.sort
        val reqReloadKey = state.reloadKey
        if (connectedInstanceId.isBlank() || reqSourceId.isBlank()) return@LaunchedEffect

        snapshotFlow {
            gridState.layoutInfo.visibleItemsInfo.lastOrNull { it.key != "loading_more" }?.index ?: -1
        }
            .distinctUntilChanged()
            .conflate()
            .collect { lastVisible ->
                val current = viewModel.catalogStateFor(kind).value
                if (!current.hasMore ||
                    current.isLoading ||
                    current.isLoadingMore ||
                    current.items.isEmpty() ||
                    viewModel.contextGeneration != reqGen ||
                    current.loadedSourceId != reqSourceId ||
                    current.selectedCategoryId != reqCategoryId ||
                    current.sort != reqSort ||
                    current.reloadKey != reqReloadKey ||
                    lastVisible < current.items.size - 10
                ) {
                    return@collect
                }
                val reqPage = current.currentPage + 1
                var started = false
                viewModel.updateCatalog(kind) { prev ->
                    if (viewModel.contextGeneration != reqGen ||
                        prev.loadedSourceId != reqSourceId ||
                        prev.selectedCategoryId != reqCategoryId ||
                        prev.sort != reqSort ||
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
                try {
                    repository.loadCatalogPage(
                        sourceId = reqSourceId,
                        kind = kind,
                        sort = reqSort,
                        page = reqPage,
                        limit = CATALOG_PAGE_SIZE,
                        categoryId = reqCategoryId
                    ).onSuccess { page ->
                        viewModel.updateCatalog(kind) { prev ->
                            if (viewModel.contextGeneration != reqGen ||
                                prev.loadedSourceId != reqSourceId ||
                                prev.selectedCategoryId != reqCategoryId ||
                                prev.sort != reqSort ||
                                prev.reloadKey != reqReloadKey ||
                                prev.currentPage != reqPage - 1
                            ) {
                                prev
                            } else {
                                val merged = prev.items + page.items
                                prev.copy(
                                    items = merged,
                                    totalCount = page.total.coerceAtLeast(merged.size),
                                    currentPage = reqPage,
                                    hasMore = page.hasMore,
                                    isLoadingMore = false
                                )
                            }
                        }
                    }
                } finally {
                    viewModel.updateCatalog(kind) { prev ->
                        if (viewModel.contextGeneration == reqGen &&
                            prev.loadedSourceId == reqSourceId &&
                            prev.selectedCategoryId == reqCategoryId &&
                            prev.sort == reqSort &&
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

    val lastFocusedId = viewModel.getLastFocusedKey(stateKey)
    val restoreIdx = remember(state.items, lastFocusedId) {
        state.items.indexOfFirst { it.id == lastFocusedId }.takeIf { it >= 0 }
            ?: if (state.items.isNotEmpty()) 0 else -1
    }

    LaunchedEffect(focusRestoreToken, isConnecting, state.isLoading, state.hasLoaded, state.errorMessage, connectedInstanceId) {
        if (isConnecting || state.isLoading) return@LaunchedEffect
        val ready = state.isLoadedFor(sourceId) ||
            state.errorMessage != null ||
            sourceId.isBlank() ||
            connectedInstanceId.isBlank()
        if (!ready || !viewModel.hasPendingFocusRestore(destination)) return@LaunchedEffect

        if (restoreIdx >= 0 && state.items.isNotEmpty()) {
            val visible = gridState.layoutInfo.visibleItemsInfo.any { it.index == restoreIdx }
            if (!visible) gridState.scrollToItem((restoreIdx - 5).coerceAtLeast(0))
            withFrameNanos { }
            withFrameNanos { }
            if (runCatching { restoreItemFocus.requestFocus() }.isFailure) {
                runCatching { categoryButtonFocus.requestFocus() }
            }
        } else {
            withFrameNanos { }
            withFrameNanos { }
            runCatching { categoryButtonFocus.requestFocus() }
        }
        viewModel.consumeFocusRestore(destination)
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
            TvSectionHeader(title = screenTitle, count = state.totalCount.takeIf { it > 0 })
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TvActionButton(
                    label = "Category: $selectedCategoryName",
                    icon = Icons.Rounded.Category,
                    onClick = { showCategoryPicker = true },
                    modifier = Modifier
                        .widthIn(max = 280.dp)
                        .focusRequester(categoryButtonFocus)
                )
                CatalogueSort.entries.forEach { option ->
                    val shortLabel = when (option) {
                        CatalogueSort.RECENT -> "Recent"
                        CatalogueSort.TITLE -> "Title"
                        CatalogueSort.PROVIDER -> "Provider"
                    }
                    TvChip(
                        label = shortLabel,
                        selected = state.sort == option,
                        onClick = {
                            if (state.sort != option) {
                                viewModel.clearScrollPosition(stateKey)
                                viewModel.clearLastFocusedKey(stateKey)
                                viewModel.updateCatalog(kind) {
                                    it.copy(
                                        sort = option,
                                        items = emptyList(),
                                        totalCount = 0,
                                        currentPage = 0,
                                        hasMore = false,
                                        isLoading = true,
                                        isLoadingMore = false,
                                        errorMessage = null
                                    )
                                }
                            }
                        }
                    )
                }
            }
        }

        when {
            isConnecting && state.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TvLoadingIndicator(label = "Connecting to server…")
            }
            state.isLoading && state.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TvLoadingIndicator(label = "Loading ${screenTitle.lowercase()}…")
            }
            state.errorMessage != null && state.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TvStatusMessage(
                    title = "Could not load ${screenTitle.lowercase()}",
                    detail = state.errorMessage.orEmpty(),
                    retryLabel = "Retry",
                    onRetry = {
                        viewModel.clearScrollPosition(stateKey)
                        viewModel.clearLastFocusedKey(stateKey)
                        viewModel.updateCatalog(kind) {
                            it.copy(
                                items = emptyList(),
                                totalCount = 0,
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
            state.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TvStatusMessage(
                    title = "No ${screenTitle.lowercase()} found",
                    detail = "Try choosing another category or sort order."
                )
            }
            else -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .focusProperties {
                        exit = { direction ->
                            if (direction == FocusDirection.Right) FocusRequester.Cancel
                            else FocusRequester.Default
                        }
                    }
                    .focusGroup()
            ) {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(5),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 8.dp, horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    itemsIndexed(state.items, key = { idx, item -> "${idx}_${item.id}" }) { idx, item ->
                        PosterCard(
                            title = item.name,
                            imageUrl = item.imageUrl,
                            kind = kind,
                            rating = item.rating,
                            isFavorite = item.id in favoriteIds,
                            cardWidth = Dp.Unspecified,
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (idx == restoreIdx) Modifier.focusRequester(restoreItemFocus) else Modifier),
                            onFocusChanged = { focused ->
                                if (focused) viewModel.saveLastFocusedKey(stateKey, item.id)
                            },
                            onClick = {
                                viewModel.saveLastFocusedKey(stateKey, item.id)
                                onOpenDetail(item)
                            }
                        )
                    }
                    if (state.isLoadingMore) {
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
    }

    if (showCategoryPicker) {
        TvCategoryPickerDialog(
            title = "$screenTitle Categories",
            categories = state.categories,
            selectedCategoryId = state.selectedCategoryId,
            onSelect = { categoryId ->
                if (state.selectedCategoryId != categoryId) {
                    viewModel.clearScrollPosition(stateKey)
                    viewModel.clearLastFocusedKey(stateKey)
                    viewModel.updateCatalog(kind) {
                        it.copy(
                            selectedCategoryId = categoryId,
                            items = emptyList(),
                            totalCount = 0,
                            currentPage = 0,
                            hasMore = false,
                            isLoading = true,
                            isLoadingMore = false,
                            errorMessage = null
                        )
                    }
                }
                showCategoryPicker = false
            },
            onDismiss = { showCategoryPicker = false }
        )
    }
}

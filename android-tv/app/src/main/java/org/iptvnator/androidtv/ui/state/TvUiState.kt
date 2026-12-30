package org.iptvnator.androidtv.ui.state

import org.iptvnator.androidtv.core.model.CatalogueCategory
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueSort
import org.iptvnator.androidtv.core.model.EpgEntry
import org.iptvnator.androidtv.core.model.PlaybackTarget
import org.iptvnator.androidtv.core.model.SeriesDetails
import org.iptvnator.androidtv.core.model.VodDetails
import org.iptvnator.androidtv.ui.navigation.TvDestination
import org.iptvnator.androidtv.ui.screens.HeroBannerData

const val LIVE_ALL_ID = "__all__"
const val LIVE_FAVORITES_ID = "__favorites__"

data class ScrollPosition(
    val index: Int = 0,
    val offset: Int = 0
)

enum class SearchScope(val label: String) {
    ALL("All"),
    LIVE("Live"),
    MOVIES("Movies"),
    SERIES("Series")
}

enum class FavoriteFilter(val label: String) {
    ALL("All"),
    LIVE("Live"),
    MOVIES("Movies"),
    SERIES("Series")
}

data class PlaybackSession(
    val target: PlaybackTarget,
    val channelList: List<CatalogueItem> = emptyList(),
    val currentChannelIndex: Int = -1,
    val fromLiveTab: Boolean = false
)

data class DetailSession(
    val sourceId: String,
    val item: CatalogueItem,
    val isLoading: Boolean = true,
    val loaded: Boolean = false,
    val vodDetails: VodDetails? = null,
    val seriesDetails: SeriesDetails? = null,
    val errorMessage: String? = null,
    val selectedSeason: Int = 1
)

data class TvNavState(
    val destination: TvDestination = TvDestination.HOME,
    val detailSession: DetailSession? = null,
    val activePlayback: PlaybackSession? = null,
    val focusRestoreTokens: Map<TvDestination, Int> = emptyMap(),
    val detailFocusRestoreToken: Int = 0
)

data class HomeTabState(
    val loadedSourceId: String = "",
    val loadedReloadKey: Int = -1,
    val hasLoaded: Boolean = false,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val reloadKey: Int = 0,
    val liveItems: List<CatalogueItem> = emptyList(),
    val movieItems: List<CatalogueItem> = emptyList(),
    val seriesItems: List<CatalogueItem> = emptyList(),
    val heroOverride: HeroBannerData? = null
) {
    fun isLoadedFor(sourceId: String): Boolean =
        hasLoaded && loadedSourceId == sourceId && loadedReloadKey == reloadKey
}

data class LiveTabState(
    val loadedSourceId: String = "",
    val loadedCategoryId: String = "",
    val loadedReloadKey: Int = -1,
    val hasLoaded: Boolean = false,
    val categories: List<CatalogueCategory> = emptyList(),
    val selectedCategoryId: String = LIVE_ALL_ID,
    val channels: List<CatalogueItem> = emptyList(),
    val currentPage: Int = 0,
    val hasMore: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
    val reloadKey: Int = 0,
    val highlightedChannelId: String? = null,
    val epgChannelId: String = "",
    val epgEntries: List<EpgEntry> = emptyList(),
    val isLoadingEpg: Boolean = false
) {
    fun isLoadedFor(sourceId: String): Boolean =
        hasLoaded &&
            loadedSourceId == sourceId &&
            loadedCategoryId == selectedCategoryId &&
            loadedReloadKey == reloadKey
}

data class CatalogTabState(
    val loadedSourceId: String = "",
    val loadedCategoryId: String = "",
    val loadedSort: CatalogueSort = CatalogueSort.RECENT,
    val loadedReloadKey: Int = -1,
    val hasLoaded: Boolean = false,
    val sort: CatalogueSort = CatalogueSort.RECENT,
    val selectedCategoryId: String = "",
    val categories: List<CatalogueCategory> = emptyList(),
    val items: List<CatalogueItem> = emptyList(),
    val totalCount: Int = 0,
    val currentPage: Int = 0,
    val hasMore: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
    val reloadKey: Int = 0
) {
    fun isLoadedFor(sourceId: String): Boolean =
        hasLoaded &&
            loadedSourceId == sourceId &&
            loadedCategoryId == selectedCategoryId &&
            loadedSort == sort &&
            loadedReloadKey == reloadKey
}

data class SearchTabState(
    val loadedSourceId: String = "",
    val loadedQuery: String = "",
    val loadedScope: SearchScope = SearchScope.ALL,
    val loadedTrigger: Int = -1,
    val hasSearched: Boolean = false,
    val query: String = "",
    val submittedQuery: String = "",
    val scopeFilter: SearchScope = SearchScope.ALL,
    val searchTrigger: Int = 0,
    val isSearching: Boolean = false,
    val errorMessage: String? = null,
    val liveResults: List<CatalogueItem> = emptyList(),
    val movieResults: List<CatalogueItem> = emptyList(),
    val seriesResults: List<CatalogueItem> = emptyList()
) {
    fun isLoadedFor(sourceId: String): Boolean =
        hasSearched &&
            loadedSourceId == sourceId &&
            loadedQuery == submittedQuery.trim() &&
            loadedScope == scopeFilter &&
            loadedTrigger == searchTrigger
}

data class FavoritesTabState(
    val filter: FavoriteFilter = FavoriteFilter.ALL
)

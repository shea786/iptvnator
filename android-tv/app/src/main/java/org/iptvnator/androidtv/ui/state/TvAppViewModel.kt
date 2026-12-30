package org.iptvnator.androidtv.ui.state

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.PlaybackTarget
import org.iptvnator.androidtv.ui.navigation.TvDestination

class TvAppViewModel : ViewModel() {
    private val _navState = MutableStateFlow(TvNavState())
    val navState: StateFlow<TvNavState> = _navState.asStateFlow()

    private val _homeState = MutableStateFlow(HomeTabState())
    val homeState: StateFlow<HomeTabState> = _homeState.asStateFlow()

    private val _liveState = MutableStateFlow(LiveTabState())
    val liveState: StateFlow<LiveTabState> = _liveState.asStateFlow()

    private val _moviesState = MutableStateFlow(CatalogTabState())
    val moviesState: StateFlow<CatalogTabState> = _moviesState.asStateFlow()

    private val _seriesState = MutableStateFlow(CatalogTabState())
    val seriesState: StateFlow<CatalogTabState> = _seriesState.asStateFlow()

    private val _searchState = MutableStateFlow(SearchTabState())
    val searchState: StateFlow<SearchTabState> = _searchState.asStateFlow()

    private val _favoritesState = MutableStateFlow(FavoritesTabState())
    val favoritesState: StateFlow<FavoritesTabState> = _favoritesState.asStateFlow()

    private val scrollPositions = mutableMapOf<String, ScrollPosition>()
    private val lastFocusedKeys = mutableMapOf<String, String>()
    private val consumedFocusTokens = mutableMapOf<TvDestination, Int>()
    private var consumedDetailFocusToken: Int = 0
    var homeInitialFocused: Boolean = false
        private set
    var attemptedAutoConnect: Boolean = false
        private set
    var lastSyncedKey: String = ""
        private set
    var contextGeneration: Int = 0
        private set
    private var lastInstanceId: String = ""
    private var lastActiveSourceId: String = ""

    fun markHomeInitialFocused() {
        homeInitialFocused = true
    }

    fun hasPendingFocusRestore(destination: TvDestination): Boolean =
        (_navState.value.focusRestoreTokens[destination] ?: 0) > (consumedFocusTokens[destination] ?: 0)

    fun consumeFocusRestore(destination: TvDestination) {
        consumedFocusTokens[destination] = _navState.value.focusRestoreTokens[destination] ?: 0
    }

    fun hasPendingDetailFocusRestore(): Boolean =
        _navState.value.detailFocusRestoreToken > consumedDetailFocusToken

    fun consumeDetailFocusRestore() {
        consumedDetailFocusToken = _navState.value.detailFocusRestoreToken
    }

    fun markAutoConnectAttempted() {
        attemptedAutoConnect = true
    }

    fun setLastSyncedKey(key: String) {
        lastSyncedKey = key
    }

    fun getScrollPosition(key: String): ScrollPosition = scrollPositions[key] ?: ScrollPosition()

    fun saveScrollPosition(key: String, index: Int, offset: Int) {
        scrollPositions[key] = ScrollPosition(index.coerceAtLeast(0), offset.coerceAtLeast(0))
    }

    fun clearScrollPosition(key: String) {
        scrollPositions.remove(key)
    }

    fun getLastFocusedKey(key: String): String? = lastFocusedKeys[key]

    fun saveLastFocusedKey(key: String, value: String) {
        lastFocusedKeys[key] = value
    }

    fun clearLastFocusedKey(key: String) {
        lastFocusedKeys.remove(key)
    }

    fun selectDestination(destination: TvDestination, focusContent: Boolean = true) {
        _navState.update { current ->
            val nextTokens = if (focusContent) {
                incrementToken(current.focusRestoreTokens, destination)
            } else {
                current.focusRestoreTokens
            }
            current.copy(
                destination = destination,
                detailSession = null,
                focusRestoreTokens = nextTokens
            )
        }
        if (!focusContent) {
            consumedFocusTokens[destination] = _navState.value.focusRestoreTokens[destination] ?: 0
            if (destination == TvDestination.HOME) {
                homeInitialFocused = true
            }
        }
    }

    fun openDetail(sourceId: String, item: CatalogueItem) {
        val currentDetail = _navState.value.detailSession
        val detailKey = detailKey(item)
        if (currentDetail == null ||
            currentDetail.sourceId != sourceId ||
            currentDetail.item.id != item.id ||
            currentDetail.item.kind != item.kind
        ) {
            scrollPositions.remove(detailKey)
            lastFocusedKeys.remove(detailKey)
        }
        consumedDetailFocusToken = _navState.value.detailFocusRestoreToken
        _navState.update { current ->
            current.copy(
                detailSession = DetailSession(sourceId = sourceId, item = item)
            )
        }
    }

    fun closeDetail() {
        _navState.update { current ->
            current.copy(
                detailSession = null,
                focusRestoreTokens = incrementToken(current.focusRestoreTokens, current.destination)
            )
        }
    }

    fun updateDetail(transform: (DetailSession) -> DetailSession) {
        _navState.update { current ->
            val detail = current.detailSession ?: return@update current
            current.copy(detailSession = transform(detail))
        }
    }

    fun updateDetailFor(
        sourceId: String,
        kind: CatalogueKind,
        itemId: String,
        transform: (DetailSession) -> DetailSession
    ) {
        _navState.update { current ->
            val detail = current.detailSession ?: return@update current
            if (detail.sourceId != sourceId || detail.item.kind != kind || detail.item.id != itemId) {
                return@update current
            }
            current.copy(detailSession = transform(detail))
        }
    }

    fun startPlayback(
        target: PlaybackTarget,
        channelList: List<CatalogueItem> = emptyList(),
        currentChannelIndex: Int = -1,
        fromLiveTab: Boolean = false
    ) {
        _navState.update { current ->
            current.copy(
                activePlayback = PlaybackSession(
                    target = target,
                    channelList = channelList,
                    currentChannelIndex = currentChannelIndex,
                    fromLiveTab = fromLiveTab
                )
            )
        }
    }

    fun switchPlaybackChannel(item: CatalogueItem, index: Int, nextTarget: PlaybackTarget) {
        val session = _navState.value.activePlayback ?: return
        _navState.update { current ->
            val active = current.activePlayback ?: return@update current
            current.copy(
                activePlayback = active.copy(target = nextTarget, currentChannelIndex = index)
            )
        }
        if (session.fromLiveTab) {
            _liveState.update { it.copy(highlightedChannelId = item.id) }
            lastFocusedKeys[KEY_LIVE_CHANNEL] = item.id
        }
    }

    fun exitPlayback() {
        _navState.update { current ->
            if (current.detailSession != null) {
                current.copy(
                    activePlayback = null,
                    detailFocusRestoreToken = current.detailFocusRestoreToken + 1
                )
            } else {
                current.copy(
                    activePlayback = null,
                    focusRestoreTokens = incrementToken(current.focusRestoreTokens, current.destination)
                )
            }
        }
    }

    fun updateHome(transform: (HomeTabState) -> HomeTabState) {
        _homeState.update(transform)
    }

    fun updateLive(transform: (LiveTabState) -> LiveTabState) {
        _liveState.update(transform)
    }

    fun catalogStateFor(kind: CatalogueKind): StateFlow<CatalogTabState> =
        if (kind == CatalogueKind.MOVIE) _moviesState.asStateFlow() else _seriesState.asStateFlow()

    fun updateCatalog(kind: CatalogueKind, transform: (CatalogTabState) -> CatalogTabState) {
        if (kind == CatalogueKind.MOVIE) {
            _moviesState.update(transform)
        } else {
            _seriesState.update(transform)
        }
    }

    fun updateSearch(transform: (SearchTabState) -> SearchTabState) {
        _searchState.update(transform)
    }

    fun updateFavorites(transform: (FavoritesTabState) -> FavoritesTabState) {
        _favoritesState.update(transform)
    }

    fun onInstanceOrSourceChanged(newInstanceId: String, newSourceId: String) {
        val instanceChanged = newInstanceId.isNotBlank() && lastInstanceId.isNotBlank() && lastInstanceId != newInstanceId
        val sourceChanged = newSourceId.isNotBlank() && lastActiveSourceId.isNotBlank() && lastActiveSourceId != newSourceId
        if (newInstanceId.isNotBlank()) lastInstanceId = newInstanceId
        if (newSourceId.isNotBlank()) lastActiveSourceId = newSourceId
        if (!instanceChanged && !sourceChanged) return
        contextGeneration += 1
        val targetSyncKey = if (newInstanceId.isNotBlank() && newSourceId.isNotBlank()) {
            "$newInstanceId:$newSourceId"
        } else {
            ""
        }
        if (lastSyncedKey != targetSyncKey) {
            lastSyncedKey = ""
        }
        resetSourceScopedState()
        _navState.update { current ->
            current.copy(detailSession = null, activePlayback = null)
        }
    }

    fun onSourceChanged(newSourceId: String) {
        onInstanceOrSourceChanged(lastInstanceId, newSourceId)
    }

    fun onDisconnected() {
        contextGeneration += 1
        lastInstanceId = ""
        lastActiveSourceId = ""
        lastSyncedKey = ""
        attemptedAutoConnect = false
        consumedFocusTokens.clear()
        consumedDetailFocusToken = 0
        homeInitialFocused = false
        resetSourceScopedState()
        _favoritesState.value = FavoritesTabState()
        _navState.value = TvNavState(destination = TvDestination.HOME)
    }

    private fun resetSourceScopedState() {
        _homeState.value = HomeTabState()
        _liveState.value = LiveTabState()
        _moviesState.value = CatalogTabState()
        _seriesState.value = CatalogTabState()
        _searchState.value = SearchTabState()
        scrollPositions.clear()
        lastFocusedKeys.clear()
    }

    private fun incrementToken(
        tokens: Map<TvDestination, Int>,
        destination: TvDestination
    ): Map<TvDestination, Int> = tokens + (destination to ((tokens[destination] ?: 0) + 1))

    companion object {
        const val KEY_HOME = "home"
        const val KEY_HOME_SHELF_CW = "home_shelf_cw"
        const val KEY_HOME_SHELF_FAV = "home_shelf_fav"
        const val KEY_HOME_SHELF_LIVE = "home_shelf_live"
        const val KEY_HOME_SHELF_MOVIE = "home_shelf_movie"
        const val KEY_HOME_SHELF_SERIES = "home_shelf_series"
        const val KEY_HOME_SHELF_HIST = "home_shelf_hist"
        const val KEY_LIVE_CATS = "live_cats"
        const val KEY_LIVE_CHANNELS = "live_channels"
        const val KEY_LIVE_CHANNEL = "live_channel"
        const val KEY_CATALOG_MOVIE = "catalog_movie"
        const val KEY_CATALOG_SERIES = "catalog_series"
        const val KEY_SEARCH = "search"
        const val KEY_FAVORITES = "favorites"
        const val KEY_SETTINGS = "settings"
        const val KEY_DETAIL = "detail"

        fun detailKey(item: CatalogueItem): String = "${KEY_DETAIL}_${item.kind.apiValue}_${item.id}"
    }
}

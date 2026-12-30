package org.iptvnator.androidtv.ui.state

import org.iptvnator.androidtv.core.model.CatalogueCategory
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.CatalogueSort
import org.iptvnator.androidtv.core.model.EpisodeInfo
import org.iptvnator.androidtv.core.model.PlaybackTarget
import org.iptvnator.androidtv.core.model.SeasonInfo
import org.iptvnator.androidtv.core.model.SeriesDetails
import org.iptvnator.androidtv.ui.navigation.TvDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvAppViewModelTest {

    private fun liveItem(id: String, name: String = "Channel $id") =
        CatalogueItem(id = id, name = name, kind = CatalogueKind.LIVE, categoryId = "cat-sports")

    private fun seriesItem(id: String, name: String = "Series $id") =
        CatalogueItem(id = id, name = name, kind = CatalogueKind.SERIES, categoryId = "cat-drama")

    private fun targetFor(item: CatalogueItem, sourceId: String = "src-1") =
        PlaybackTarget(sourceId = sourceId, itemId = item.id, title = item.name, kind = item.kind)

    @Test
    fun liveTabStateAndZapSurvivePlaybackExit() {
        val vm = TvAppViewModel()
        val ch1 = liveItem("101")
        val ch2 = liveItem("102")
        val ch3 = liveItem("103")
        vm.selectDestination(TvDestination.LIVE)
        vm.updateLive {
            it.copy(
                loadedSourceId = "src-1",
                loadedCategoryId = "cat-sports",
                loadedReloadKey = 0,
                hasLoaded = true,
                selectedCategoryId = "cat-sports",
                categories = listOf(CatalogueCategory("cat-sports", "Sports")),
                channels = listOf(ch1, ch2, ch3),
                currentPage = 2,
                highlightedChannelId = ch2.id
            )
        }
        vm.saveScrollPosition(TvAppViewModel.KEY_LIVE_CHANNELS, index = 14, offset = 28)
        vm.saveLastFocusedKey(TvAppViewModel.KEY_LIVE_CHANNEL, ch2.id)

        val beforeExitToken = vm.navState.value.focusRestoreTokens[TvDestination.LIVE] ?: 0
        vm.startPlayback(targetFor(ch2), listOf(ch1, ch2, ch3), currentChannelIndex = 1, fromLiveTab = true)
        vm.switchPlaybackChannel(ch3, index = 2, nextTarget = targetFor(ch3))
        vm.exitPlayback()

        assertNull(vm.navState.value.activePlayback)
        assertEquals(TvDestination.LIVE, vm.navState.value.destination)
        assertEquals("cat-sports", vm.liveState.value.selectedCategoryId)
        assertEquals(2, vm.liveState.value.currentPage)
        assertEquals(3, vm.liveState.value.channels.size)
        assertEquals(ch3.id, vm.liveState.value.highlightedChannelId)
        assertEquals(ch3.id, vm.getLastFocusedKey(TvAppViewModel.KEY_LIVE_CHANNEL))
        assertEquals(ScrollPosition(14, 28), vm.getScrollPosition(TvAppViewModel.KEY_LIVE_CHANNELS))
        assertEquals(beforeExitToken + 1, vm.navState.value.focusRestoreTokens[TvDestination.LIVE])
    }

    @Test
    fun livePlaybackFromHomeDoesNotOverwriteLiveTabState() {
        val vm = TvAppViewModel()
        val liveTabCh = liveItem("201")
        val homeCh = liveItem("999")
        vm.updateLive { it.copy(selectedCategoryId = "cat-news", highlightedChannelId = liveTabCh.id) }
        vm.saveLastFocusedKey(TvAppViewModel.KEY_LIVE_CHANNEL, liveTabCh.id)

        vm.selectDestination(TvDestination.HOME)
        vm.startPlayback(targetFor(homeCh), listOf(homeCh), currentChannelIndex = 0, fromLiveTab = false)
        vm.switchPlaybackChannel(liveItem("888"), index = 0, nextTarget = targetFor(liveItem("888")))
        vm.exitPlayback()

        assertEquals(TvDestination.HOME, vm.navState.value.destination)
        assertEquals("cat-news", vm.liveState.value.selectedCategoryId)
        assertEquals(liveTabCh.id, vm.liveState.value.highlightedChannelId)
        assertEquals(liveTabCh.id, vm.getLastFocusedKey(TvAppViewModel.KEY_LIVE_CHANNEL))
    }

    @Test
    fun catalogGridStateSurvivesDetailAndTabSwitching() {
        val vm = TvAppViewModel()
        val item = seriesItem("s-10")
        vm.selectDestination(TvDestination.SERIES)
        vm.updateCatalog(CatalogueKind.SERIES) {
            it.copy(
                loadedSourceId = "src-1",
                loadedCategoryId = "cat-drama",
                loadedSort = CatalogueSort.TITLE,
                loadedReloadKey = 0,
                hasLoaded = true,
                selectedCategoryId = "cat-drama",
                sort = CatalogueSort.TITLE,
                items = listOf(item),
                totalCount = 120,
                currentPage = 1,
                hasMore = true
            )
        }
        vm.saveScrollPosition(TvAppViewModel.KEY_CATALOG_SERIES, index = 12, offset = 40)
        vm.saveLastFocusedKey(TvAppViewModel.KEY_CATALOG_SERIES, item.id)

        vm.openDetail("src-1", item)
        assertNotNull(vm.navState.value.detailSession)
        val beforeCloseToken = vm.navState.value.focusRestoreTokens[TvDestination.SERIES] ?: 0
        vm.closeDetail()

        assertNull(vm.navState.value.detailSession)
        assertEquals(TvDestination.SERIES, vm.navState.value.destination)
        assertEquals(beforeCloseToken + 1, vm.navState.value.focusRestoreTokens[TvDestination.SERIES])

        vm.selectDestination(TvDestination.MOVIES)
        vm.selectDestination(TvDestination.SERIES)

        val state = vm.catalogStateFor(CatalogueKind.SERIES).value
        assertTrue(state.isLoadedFor("src-1"))
        assertEquals("cat-drama", state.selectedCategoryId)
        assertEquals(CatalogueSort.TITLE, state.sort)
        assertEquals(1, state.currentPage)
        assertEquals(120, state.totalCount)
        assertEquals(item.id, vm.getLastFocusedKey(TvAppViewModel.KEY_CATALOG_SERIES))
        assertEquals(ScrollPosition(12, 40), vm.getScrollPosition(TvAppViewModel.KEY_CATALOG_SERIES))
    }

    @Test
    fun seriesDetailSeasonAndEpisodeFocusSurvivePlaybackExit() {
        val vm = TvAppViewModel()
        val series = seriesItem("s-42")
        val ep = EpisodeInfo(id = "ep-203", seasonNumber = 2, episodeNumber = 3, title = "Episode 3")
        val details = SeriesDetails(
            seriesId = series.id,
            name = series.name,
            seasons = listOf(SeasonInfo(1, "Season 1"), SeasonInfo(2, "Season 2")),
            episodesBySeason = mapOf(2 to listOf(ep))
        )
        val detailKey = TvAppViewModel.detailKey(series)
        vm.selectDestination(TvDestination.SERIES)
        vm.openDetail("src-1", series)
        vm.updateDetail { it.copy(isLoading = false, loaded = true, seriesDetails = details, selectedSeason = 2) }
        vm.saveLastFocusedKey(detailKey, "ep:${ep.id}")
        vm.saveScrollPosition(detailKey, index = 4, offset = 16)

        vm.startPlayback(PlaybackTarget("src-1", ep.id, ep.title, CatalogueKind.SERIES, seriesId = series.id))
        vm.exitPlayback()

        assertNull(vm.navState.value.activePlayback)
        assertNotNull(vm.navState.value.detailSession)
        assertEquals(2, vm.navState.value.detailSession?.selectedSeason)
        assertTrue(vm.navState.value.detailSession?.loaded == true)
        assertEquals(1, vm.navState.value.detailFocusRestoreToken)
        assertEquals("ep:${ep.id}", vm.getLastFocusedKey(detailKey))
        assertEquals(ScrollPosition(4, 16), vm.getScrollPosition(detailKey))

        val beforeCloseSeriesToken = vm.navState.value.focusRestoreTokens[TvDestination.SERIES] ?: 0
        vm.closeDetail()
        assertNull(vm.navState.value.detailSession)
        assertEquals(beforeCloseSeriesToken + 1, vm.navState.value.focusRestoreTokens[TvDestination.SERIES])
    }

    @Test
    fun searchAndFavoritesStateSurviveDetailAndTabSwitch() {
        val vm = TvAppViewModel()
        val found = seriesItem("s-7", "Orbital Desk")
        vm.selectDestination(TvDestination.SEARCH)
        vm.updateSearch {
            it.copy(
                loadedSourceId = "src-1",
                loadedQuery = "Orbital",
                loadedScope = SearchScope.SERIES,
                loadedTrigger = 1,
                hasSearched = true,
                query = "Orbital",
                submittedQuery = "Orbital",
                scopeFilter = SearchScope.SERIES,
                searchTrigger = 1,
                seriesResults = listOf(found)
            )
        }
        vm.saveScrollPosition(TvAppViewModel.KEY_SEARCH, index = 2, offset = 10)
        vm.saveLastFocusedKey(TvAppViewModel.KEY_SEARCH, "series:${found.id}")

        vm.openDetail("src-1", found)
        vm.closeDetail()

        assertTrue(vm.searchState.value.isLoadedFor("src-1"))
        assertEquals("Orbital", vm.searchState.value.query)
        assertEquals(SearchScope.SERIES, vm.searchState.value.scopeFilter)
        assertEquals("series:${found.id}", vm.getLastFocusedKey(TvAppViewModel.KEY_SEARCH))
        assertEquals(ScrollPosition(2, 10), vm.getScrollPosition(TvAppViewModel.KEY_SEARCH))

        vm.selectDestination(TvDestination.FAVORITES)
        vm.updateFavorites { it.copy(filter = FavoriteFilter.SERIES) }
        vm.saveScrollPosition(TvAppViewModel.KEY_FAVORITES, index = 1, offset = 8)
        vm.saveLastFocusedKey(TvAppViewModel.KEY_FAVORITES, "series:${found.id}")

        vm.openDetail("src-1", found)
        vm.closeDetail()

        assertEquals(FavoriteFilter.SERIES, vm.favoritesState.value.filter)
        assertEquals("series:${found.id}", vm.getLastFocusedKey(TvAppViewModel.KEY_FAVORITES))
        assertEquals(ScrollPosition(1, 8), vm.getScrollPosition(TvAppViewModel.KEY_FAVORITES))
    }

    @Test
    fun sourceChangeAndDisconnectResetCachesAppropriately() {
        val vm = TvAppViewModel()
        vm.onSourceChanged("src-1")
        vm.updateHome { it.copy(loadedSourceId = "src-1", loadedReloadKey = 0, hasLoaded = true, liveItems = listOf(liveItem("1"))) }
        vm.updateLive { it.copy(selectedCategoryId = "cat-1", hasLoaded = true, loadedSourceId = "src-1", loadedCategoryId = "cat-1", loadedReloadKey = 0) }
        vm.updateCatalog(CatalogueKind.MOVIE) { it.copy(selectedCategoryId = "cat-m", sort = CatalogueSort.TITLE, hasLoaded = true) }
        vm.updateSearch { it.copy(query = "Test", submittedQuery = "Test", hasSearched = true) }
        vm.saveScrollPosition(TvAppViewModel.KEY_HOME, 3, 12)
        vm.saveLastFocusedKey(TvAppViewModel.KEY_HOME, "live:1")

        // Same source id or initial empty -> src-1 should keep state
        vm.onSourceChanged("src-1")
        assertTrue(vm.homeState.value.isLoadedFor("src-1"))
        assertEquals("cat-1", vm.liveState.value.selectedCategoryId)

        // Switching to a different source resets source-scoped state
        vm.onSourceChanged("src-2")
        assertFalse(vm.homeState.value.hasLoaded)
        assertEquals(LIVE_ALL_ID, vm.liveState.value.selectedCategoryId)
        assertEquals("", vm.catalogStateFor(CatalogueKind.MOVIE).value.selectedCategoryId)
        assertEquals("", vm.searchState.value.query)
        assertEquals(ScrollPosition(0, 0), vm.getScrollPosition(TvAppViewModel.KEY_HOME))
        assertNull(vm.getLastFocusedKey(TvAppViewModel.KEY_HOME))
        assertNull(vm.navState.value.detailSession)
        assertNull(vm.navState.value.activePlayback)

        vm.selectDestination(TvDestination.FAVORITES)
        vm.updateFavorites { it.copy(filter = FavoriteFilter.MOVIES) }
        vm.onDisconnected()
        assertEquals(TvDestination.HOME, vm.navState.value.destination)
        assertEquals(FavoriteFilter.ALL, vm.favoritesState.value.filter)
    }

    @Test
    fun focusRestoreTokensAndHomeInitialFocusWorkProperly() {
        val vm = TvAppViewModel()
        assertFalse(vm.homeInitialFocused)
        assertFalse(vm.hasPendingFocusRestore(TvDestination.LIVE))

        vm.markHomeInitialFocused()
        assertTrue(vm.homeInitialFocused)

        vm.selectDestination(TvDestination.LIVE, focusContent = true)
        assertTrue(vm.hasPendingFocusRestore(TvDestination.LIVE))
        vm.consumeFocusRestore(TvDestination.LIVE)
        assertFalse(vm.hasPendingFocusRestore(TvDestination.LIVE))

        // Returning to HOME with focusContent = false must not leave a pending restore token
        vm.selectDestination(TvDestination.HOME, focusContent = false)
        assertEquals(TvDestination.HOME, vm.navState.value.destination)
        assertFalse(vm.hasPendingFocusRestore(TvDestination.HOME))
        assertTrue(vm.homeInitialFocused)

        // Detail focus restore token increments on playback exit and resets on openDetail/disconnect
        val item = seriesItem("s-99")
        vm.openDetail("src-1", item)
        assertFalse(vm.hasPendingDetailFocusRestore())
        vm.startPlayback(PlaybackTarget("src-1", "ep-1", "Ep 1", CatalogueKind.SERIES, seriesId = item.id))
        vm.exitPlayback()
        assertTrue(vm.hasPendingDetailFocusRestore())
        vm.consumeDetailFocusRestore()
        assertFalse(vm.hasPendingDetailFocusRestore())

        vm.startPlayback(PlaybackTarget("src-1", "ep-2", "Ep 2", CatalogueKind.SERIES, seriesId = item.id))
        vm.exitPlayback()
        assertTrue(vm.hasPendingDetailFocusRestore())
        vm.openDetail("src-1", seriesItem("s-100"))
        assertFalse(vm.hasPendingDetailFocusRestore())

        vm.onDisconnected()
        assertFalse(vm.homeInitialFocused)
        assertFalse(vm.hasPendingFocusRestore(TvDestination.HOME))
        assertFalse(vm.hasPendingDetailFocusRestore())
    }

    @Test
    fun selectDestinationHomeWithoutFocusContentMarksInitialFocusedEvenOnFreshViewModel() {
        val vm = TvAppViewModel()
        assertFalse(vm.homeInitialFocused)
        vm.selectDestination(TvDestination.HOME, focusContent = false)
        assertTrue(vm.homeInitialFocused)
        assertFalse(vm.hasPendingFocusRestore(TvDestination.HOME))
    }

    @Test
    fun updateDetailForOnlyMutatesMatchingSession() {
        val vm = TvAppViewModel()
        val series = seriesItem("s-10", "Original")
        // Null detailSession should be a no-op
        vm.updateDetailFor("src-1", CatalogueKind.SERIES, "s-10") { it.copy(selectedSeason = 4) }
        assertNull(vm.navState.value.detailSession)

        vm.openDetail("src-1", series)
        vm.updateDetailFor("src-2", CatalogueKind.SERIES, "s-10") { it.copy(selectedSeason = 2) }
        vm.updateDetailFor("src-1", CatalogueKind.MOVIE, "s-10") { it.copy(selectedSeason = 3) }
        vm.updateDetailFor("src-1", CatalogueKind.SERIES, "s-999") { it.copy(selectedSeason = 4) }
        assertEquals(1, vm.navState.value.detailSession?.selectedSeason)

        vm.updateDetailFor("src-1", CatalogueKind.SERIES, "s-10") {
            it.copy(isLoading = false, loaded = true, selectedSeason = 5)
        }
        assertEquals(5, vm.navState.value.detailSession?.selectedSeason)
        assertTrue(vm.navState.value.detailSession?.loaded == true)
    }

    @Test
    fun onInstanceOrSourceChangedResetsOnEitherChangeAndTracksSyncState() {
        val vm = TvAppViewModel()
        assertFalse(vm.attemptedAutoConnect)
        vm.markAutoConnectAttempted()
        assertTrue(vm.attemptedAutoConnect)

        vm.onInstanceOrSourceChanged("inst-1", "src-1")
        vm.setLastSyncedKey("inst-1:src-1")
        val initialGen = vm.contextGeneration
        vm.updateHome { it.copy(loadedSourceId = "src-1", loadedReloadKey = 0, hasLoaded = true, liveItems = listOf(liveItem("1"))) }
        vm.updateLive { it.copy(selectedCategoryId = "cat-1", hasLoaded = true, loadedSourceId = "src-1", loadedCategoryId = "cat-1", loadedReloadKey = 0) }
        vm.openDetail("src-1", seriesItem("s-1"))

        // Same instance & source keeps state
        vm.onInstanceOrSourceChanged("inst-1", "src-1")
        assertEquals(initialGen, vm.contextGeneration)
        assertEquals("inst-1:src-1", vm.lastSyncedKey)
        assertTrue(vm.homeState.value.hasLoaded)
        assertNotNull(vm.navState.value.detailSession)

        // Blank instance update does not reset state
        vm.onInstanceOrSourceChanged("", "src-1")
        assertEquals(initialGen, vm.contextGeneration)
        assertTrue(vm.homeState.value.hasLoaded)

        // Instance change with identical sourceId resets caches and bumps generation
        vm.onInstanceOrSourceChanged("inst-2", "src-1")
        assertEquals(initialGen + 1, vm.contextGeneration)
        assertEquals("", vm.lastSyncedKey)
        assertFalse(vm.homeState.value.hasLoaded)
        assertEquals(LIVE_ALL_ID, vm.liveState.value.selectedCategoryId)
        assertNull(vm.navState.value.detailSession)

        // Source change with same instance also resets caches and bumps generation
        vm.setLastSyncedKey("inst-2:src-1")
        vm.updateHome { it.copy(loadedSourceId = "src-1", loadedReloadKey = 0, hasLoaded = true) }
        vm.onInstanceOrSourceChanged("inst-2", "src-2")
        assertEquals(initialGen + 2, vm.contextGeneration)
        assertEquals("", vm.lastSyncedKey)
        assertFalse(vm.homeState.value.hasLoaded)

        vm.setLastSyncedKey("inst-2:src-2")
        vm.onDisconnected()
        assertEquals(initialGen + 3, vm.contextGeneration)
        assertEquals("", vm.lastSyncedKey)
        assertFalse(vm.attemptedAutoConnect)
    }

    @Test
    fun saveScrollPositionClampsNegativeValuesToZero() {
        val vm = TvAppViewModel()
        vm.saveScrollPosition(TvAppViewModel.KEY_CATALOG_MOVIE, index = -5, offset = -120)
        assertEquals(ScrollPosition(0, 0), vm.getScrollPosition(TvAppViewModel.KEY_CATALOG_MOVIE))

        vm.saveScrollPosition(TvAppViewModel.KEY_CATALOG_MOVIE, index = 7, offset = -3)
        assertEquals(ScrollPosition(7, 0), vm.getScrollPosition(TvAppViewModel.KEY_CATALOG_MOVIE))

        vm.saveScrollPosition(TvAppViewModel.KEY_CATALOG_MOVIE, index = -2, offset = 40)
        assertEquals(ScrollPosition(0, 40), vm.getScrollPosition(TvAppViewModel.KEY_CATALOG_MOVIE))
    }

    @Test
    fun isLoadedForNegativeMatrixRejectsMismatchedState() {
        val home = HomeTabState(loadedSourceId = "src-1", loadedReloadKey = 1, hasLoaded = true, reloadKey = 1)
        assertTrue(home.isLoadedFor("src-1"))
        assertFalse(home.isLoadedFor("src-2"))
        assertFalse(home.copy(hasLoaded = false).isLoadedFor("src-1"))
        assertFalse(home.copy(reloadKey = 2).isLoadedFor("src-1"))

        val live = LiveTabState(
            loadedSourceId = "src-1",
            loadedCategoryId = "cat-1",
            loadedReloadKey = 1,
            hasLoaded = true,
            selectedCategoryId = "cat-1",
            reloadKey = 1
        )
        assertTrue(live.isLoadedFor("src-1"))
        assertFalse(live.isLoadedFor("src-2"))
        assertFalse(live.copy(hasLoaded = false).isLoadedFor("src-1"))
        assertFalse(live.copy(selectedCategoryId = "cat-2").isLoadedFor("src-1"))
        assertFalse(live.copy(reloadKey = 2).isLoadedFor("src-1"))

        val catalog = CatalogTabState(
            loadedSourceId = "src-1",
            loadedCategoryId = "cat-m",
            loadedSort = CatalogueSort.TITLE,
            loadedReloadKey = 3,
            hasLoaded = true,
            selectedCategoryId = "cat-m",
            sort = CatalogueSort.TITLE,
            reloadKey = 3
        )
        assertTrue(catalog.isLoadedFor("src-1"))
        assertFalse(catalog.isLoadedFor("src-2"))
        assertFalse(catalog.copy(hasLoaded = false).isLoadedFor("src-1"))
        assertFalse(catalog.copy(selectedCategoryId = "").isLoadedFor("src-1"))
        assertFalse(catalog.copy(sort = CatalogueSort.RECENT).isLoadedFor("src-1"))
        assertFalse(catalog.copy(reloadKey = 4).isLoadedFor("src-1"))

        val search = SearchTabState(
            loadedSourceId = "src-1",
            loadedQuery = "news",
            loadedScope = SearchScope.LIVE,
            loadedTrigger = 2,
            hasSearched = true,
            submittedQuery = "  news  ",
            scopeFilter = SearchScope.LIVE,
            searchTrigger = 2
        )
        assertTrue(search.isLoadedFor("src-1"))
        assertFalse(search.isLoadedFor("src-2"))
        assertFalse(search.copy(hasSearched = false).isLoadedFor("src-1"))
        assertFalse(search.copy(submittedQuery = "sports").isLoadedFor("src-1"))
        assertFalse(search.copy(scopeFilter = SearchScope.ALL).isLoadedFor("src-1"))
        assertFalse(search.copy(searchTrigger = 3).isLoadedFor("src-1"))
    }
}

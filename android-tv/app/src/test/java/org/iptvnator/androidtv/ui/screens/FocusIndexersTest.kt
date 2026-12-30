package org.iptvnator.androidtv.ui.screens

import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.FavoriteItem
import org.iptvnator.androidtv.core.model.HistoryItem
import org.iptvnator.androidtv.core.model.PlaybackProgress
import org.iptvnator.androidtv.ui.state.TvAppViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FocusIndexersTest {

    private fun live(id: String) = CatalogueItem(id = id, name = "L$id", kind = CatalogueKind.LIVE)
    private fun movie(id: String) = CatalogueItem(id = id, name = "M$id", kind = CatalogueKind.MOVIE)
    private fun series(id: String) = CatalogueItem(id = id, name = "S$id", kind = CatalogueKind.SERIES)

    @Test
    fun locateHomeFocusTargetHandlesEmptyShelvesAndUnknownKeys() {
        assertNull(
            locateHomeFocusTarget("live:1", emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        )
        assertNull(
            locateHomeFocusTarget("movie:99", emptyList(), emptyList(), listOf(live("1")), listOf(movie("2")), emptyList(), emptyList())
        )
    }

    @Test
    fun locateHomeFocusTargetIndexesAllSixShelves() {
        val cw = listOf(
            PlaybackProgress("s", "cw1", CatalogueKind.MOVIE),
            PlaybackProgress("s", "cw2", CatalogueKind.MOVIE)
        )
        val favs = listOf(
            FavoriteItem("s", "f1", CatalogueKind.LIVE, "F1"),
            FavoriteItem("s", "f2", CatalogueKind.MOVIE, "F2")
        )
        val liveItems = listOf(live("l1"), live("l2"))
        val movieItems = listOf(movie("m1"), movie("m2"), movie("m3"))
        val seriesItems = listOf(series("sr1"), series("sr2"))
        val hist = listOf(
            HistoryItem("s", "h1", CatalogueKind.SERIES, "H1"),
            HistoryItem("s", "h2", CatalogueKind.LIVE, "H2")
        )

        assertEquals(
            Triple(1, TvAppViewModel.KEY_HOME_SHELF_CW, 1),
            locateHomeFocusTarget("cw:${cw[1].compositeKey}", cw, favs, liveItems, movieItems, seriesItems, hist)
        )
        assertEquals(
            Triple(2, TvAppViewModel.KEY_HOME_SHELF_FAV, 0),
            locateHomeFocusTarget("fav:${favs[0].compositeKey}", cw, favs, liveItems, movieItems, seriesItems, hist)
        )
        assertEquals(
            Triple(3, TvAppViewModel.KEY_HOME_SHELF_LIVE, 1),
            locateHomeFocusTarget("live:l2", cw, favs, liveItems, movieItems, seriesItems, hist)
        )
        assertEquals(
            Triple(4, TvAppViewModel.KEY_HOME_SHELF_MOVIE, 2),
            locateHomeFocusTarget("movie:m3", cw, favs, liveItems, movieItems, seriesItems, hist)
        )
        assertEquals(
            Triple(5, TvAppViewModel.KEY_HOME_SHELF_SERIES, 0),
            locateHomeFocusTarget("series:sr1", cw, favs, liveItems, movieItems, seriesItems, hist)
        )
        assertEquals(
            Triple(6, TvAppViewModel.KEY_HOME_SHELF_HIST, 1),
            locateHomeFocusTarget("hist:${hist[1].compositeKey}", cw, favs, liveItems, movieItems, seriesItems, hist)
        )
    }

    @Test
    fun locateHomeFocusTargetSkipsEmptyShelvesForPartialLayouts() {
        val liveItems = listOf(live("l1"))
        val seriesItems = listOf(series("sr1"), series("sr2"))
        val hist = listOf(HistoryItem("s", "h1", CatalogueKind.MOVIE, "H1"))

        assertEquals(
            Triple(1, TvAppViewModel.KEY_HOME_SHELF_LIVE, 0),
            locateHomeFocusTarget("live:l1", emptyList(), emptyList(), liveItems, emptyList(), seriesItems, hist)
        )
        assertEquals(
            Triple(2, TvAppViewModel.KEY_HOME_SHELF_SERIES, 1),
            locateHomeFocusTarget("series:sr2", emptyList(), emptyList(), liveItems, emptyList(), seriesItems, hist)
        )
        assertEquals(
            Triple(3, TvAppViewModel.KEY_HOME_SHELF_HIST, 0),
            locateHomeFocusTarget("hist:${hist[0].compositeKey}", emptyList(), emptyList(), liveItems, emptyList(), seriesItems, hist)
        )
        assertEquals(
            Triple(1, TvAppViewModel.KEY_HOME_SHELF_HIST, 0),
            locateHomeFocusTarget("hist:${hist[0].compositeKey}", emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), hist)
        )
    }

    @Test
    fun findSearchRowIndexHandlesEmptyAndUnknownKeys() {
        assertEquals(-1, findSearchRowIndex(emptyList(), emptyList(), emptyList(), "live:1"))
        assertEquals(-1, findSearchRowIndex(listOf(live("1")), listOf(movie("2")), listOf(series("3")), "movie:99"))
    }

    @Test
    fun findSearchRowIndexComputesThreeColLiveAndFiveColPosterRows() {
        val liveItems = (0..3).map { live("l$it") } // 1 header + 2 rows (0..2, 3)
        val movieItems = (0..6).map { movie("m$it") } // 1 header + 2 rows (0..4, 5..6)
        val seriesItems = (0..5).map { series("s$it") } // 1 header + 2 rows (0..4, 5)

        // Live header=0, row0=1, row1=2
        assertEquals(1, findSearchRowIndex(liveItems, movieItems, seriesItems, "live:l0"))
        assertEquals(1, findSearchRowIndex(liveItems, movieItems, seriesItems, "live:l2"))
        assertEquals(2, findSearchRowIndex(liveItems, movieItems, seriesItems, "live:l3"))

        // Movie header=3, row0=4, row1=5
        assertEquals(4, findSearchRowIndex(liveItems, movieItems, seriesItems, "movie:m0"))
        assertEquals(4, findSearchRowIndex(liveItems, movieItems, seriesItems, "movie:m4"))
        assertEquals(5, findSearchRowIndex(liveItems, movieItems, seriesItems, "movie:m5"))
        assertEquals(5, findSearchRowIndex(liveItems, movieItems, seriesItems, "movie:m6"))

        // Series header=6, row0=7, row1=8
        assertEquals(7, findSearchRowIndex(liveItems, movieItems, seriesItems, "series:s0"))
        assertEquals(7, findSearchRowIndex(liveItems, movieItems, seriesItems, "series:s4"))
        assertEquals(8, findSearchRowIndex(liveItems, movieItems, seriesItems, "series:s5"))

        // Partial sections (no live, 5 exact movies => 1 row)
        val fiveMovies = (0..4).map { movie("m$it") }
        // Movie header=0, row0=1; Series header=2, row0=3, row1=4
        assertEquals(1, findSearchRowIndex(emptyList(), fiveMovies, seriesItems, "movie:m4"))
        assertEquals(3, findSearchRowIndex(emptyList(), fiveMovies, seriesItems, "series:s0"))
        assertEquals(4, findSearchRowIndex(emptyList(), fiveMovies, seriesItems, "series:s5"))
    }
}

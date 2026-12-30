package org.iptvnator.androidtv.core.network

import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.CatalogueSort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.StringReader

class M3uParserTest {

    @Test
    fun `parse extracts attributes quoted commas extgrp vod and live entries`() {
        val playlist = """
            \uFEFF#EXTM3U
            #EXTINF:-1 tvg-id="news-1" tvg-logo="http://example.invalid/n.png" group-title="News, World",Channel One, HD
            #EXTVLCOPT:network-caching=1000
            http://example.invalid/live/ch1.m3u8
            #EXTINF:-1 tvg-logo="http://example.invalid/m.jpg" group-title="Movies",Demo Film
            http://example.invalid/vod/film.mkv?token=abc
            #EXTINF:-1,No Group Channel
            #EXTGRP:Sports
            http://example.invalid/live/sports.ts
            #EXTINF:-1,Plain Entry
            http://example.invalid/live/plain
        """.trimIndent().replace("\\uFEFF", "\uFEFF")

        val (categories, items) = M3uParser.parse(BufferedReader(StringReader(playlist)), "src-m3u")

        assertEquals(listOf("News, World", "Movies", "Sports", "Uncategorized"), categories.map { it.name })
        assertEquals(4, items.size)

        val live = items[0]
        assertEquals("news-1", live.id)
        assertEquals("Channel One, HD", live.name)
        assertEquals(CatalogueKind.LIVE, live.kind)
        assertEquals("News, World", live.categoryId)
        assertEquals("http://example.invalid/n.png", live.imageUrl)

        val movie = items[1]
        assertEquals(CatalogueKind.MOVIE, movie.kind)
        assertEquals("mkv", movie.containerExtension)
        assertEquals("Movies", movie.categoryId)
        assertTrue(movie.id.isNotBlank())

        assertEquals("Sports", items[2].categoryId)
        assertEquals("Uncategorized", items[3].categoryId)
    }

    @Test
    fun `filterAndPaginate filters by kind category query and sorts`() {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 tvg-id="c2" group-title="News",Zeta News
            http://example.invalid/live/2.m3u8
            #EXTINF:-1 tvg-id="c1" group-title="News",Alpha News
            http://example.invalid/live/1.m3u8
            #EXTINF:-1 tvg-id="m1" group-title="Cinema",Demo Movie
            http://example.invalid/movies/demo.mp4
        """.trimIndent()

        val (categories, items) = M3uParser.parse(BufferedReader(StringReader(playlist)), "src-m3u")
        val page = M3uParser.filterAndPaginate(
            categories = categories,
            items = items,
            kind = CatalogueKind.LIVE,
            sort = CatalogueSort.TITLE,
            page = 0,
            limit = 1,
            query = "news",
            categoryId = "News"
        )

        assertEquals(2, page.total)
        assertTrue(page.hasMore)
        assertEquals(listOf("Alpha News"), page.items.map { it.name })
        assertEquals(listOf("News"), page.categories.map { it.name })
        assertEquals(1L, page.revision)
    }

    @Test
    fun `parse prioritizes path segments so live beats mp4 and detects movie vod and series`() {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 tvg-id="l1",Live MP4
            http://example.invalid/live/demo/pass/1234.mp4
            #EXTINF:-1 tvg-id="m1",Movie Live Creds
            http://example.invalid/movie/live/pass/1234.mp4
            #EXTINF:-1 tvg-id="m2",Vod No Ext
            http://example.invalid/vod/5678
            #EXTINF:-1 tvg-id="s1",Series Ep
            http://example.invalid/series/demo/pass/99.mp4
            #EXTINF:-1 tvg-id="d1",Dash Stream
            http://example.invalid/movie/demo/pass/100.mpd
        """.trimIndent()

        val (_, items) = M3uParser.parse(BufferedReader(StringReader(playlist)), "src-m3u")
        val byId = items.associateBy { it.id }
        assertEquals(CatalogueKind.LIVE, byId["l1"]!!.kind)
        assertEquals(CatalogueKind.MOVIE, byId["m1"]!!.kind)
        assertEquals(CatalogueKind.MOVIE, byId["m2"]!!.kind)
        assertEquals(CatalogueKind.SERIES, byId["s1"]!!.kind)
        assertEquals(CatalogueKind.LIVE, byId["d1"]!!.kind)
    }

    @Test
    fun `parse handles unquoted apostrophes before comma and single quoted attributes`() {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 tvg-id="ap1" tvg-name=Bob's TV group-title=Kids' Corner,Channel One, HD
            http://example.invalid/live/ap1.m3u8
            #EXTINF:-1 tvg-id="sq1" group-title='News, World',World Feed
            http://example.invalid/live/sq1.m3u8
        """.trimIndent()

        val (_, items) = M3uParser.parse(BufferedReader(StringReader(playlist)), "src-m3u")
        assertEquals("Channel One, HD", items[0].name)
        assertEquals("Kids'", items[0].categoryId)
        assertEquals("World Feed", items[1].name)
        assertEquals("News, World", items[1].categoryId)
    }

    @Test
    fun `urlHash computes sha256 hex of exact directUrl independent of itemId`() {
        val url = "http://example.invalid/live/demo/pass/42.m3u8"
        val playlist = "#EXTM3U\n#EXTINF:-1 tvg-id=\"tvg-42\",Demo\n$url\n"
        val (_, items) = M3uParser.parse(BufferedReader(StringReader(playlist)), "src-m3u")
        val item = items.single()
        val hash = M3uParser.urlHash(item.directUrl)
        assertEquals(64, hash.length)
        assertEquals(sha256Hex(url), hash)
        assertTrue(hash != sha256Hex(item.id))
    }
}

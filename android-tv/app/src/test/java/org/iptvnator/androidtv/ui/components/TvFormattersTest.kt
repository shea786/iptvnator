package org.iptvnator.androidtv.ui.components

import java.util.TimeZone
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.FavoriteItem
import org.iptvnator.androidtv.core.model.HistoryItem
import org.iptvnator.androidtv.core.model.PlaybackProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvFormattersTest {

    @Test
    fun favoriteItemToCatalogueItemPreservesDirectUrlAndExtensionFallback() {
        val fav = FavoriteItem(
            sourceId = "src-1",
            itemId = "m3u-10",
            kind = CatalogueKind.MOVIE,
            name = "Sample Stream",
            imageUrl = "https://img.example/poster.jpg",
            containerExtension = "",
            categoryId = "cat-vod",
            directUrl = "https://cdn.example/video.m3u8"
        )
        val item = fav.toCatalogueItem()
        assertEquals("m3u-10", item.id)
        assertEquals("Sample Stream", item.name)
        assertEquals(CatalogueKind.MOVIE, item.kind)
        assertEquals("cat-vod", item.categoryId)
        assertEquals("https://img.example/poster.jpg", item.imageUrl)
        assertEquals("mp4", item.containerExtension)
        assertEquals("https://cdn.example/video.m3u8", item.directUrl)
    }

    @Test
    fun historyItemToCatalogueItemMapsSeriesToSeriesIdAndPreservesDirectUrl() {
        val seriesHist = HistoryItem(
            sourceId = "src-1",
            itemId = "ep-42",
            kind = CatalogueKind.SERIES,
            name = "Show S1E1",
            imageUrl = "https://img.example/show.jpg",
            containerExtension = "",
            seriesId = "series-7",
            directUrl = "https://cdn.example/ep42.mkv"
        )
        val mappedSeries = seriesHist.toCatalogueItem()
        assertEquals("series-7", mappedSeries.id)
        assertEquals("mp4", mappedSeries.containerExtension)
        assertEquals("https://cdn.example/ep42.mkv", mappedSeries.directUrl)

        val fallbackHist = seriesHist.copy(seriesId = "")
        assertEquals("ep-42", fallbackHist.toCatalogueItem().id)

        val liveHist = seriesHist.copy(kind = CatalogueKind.LIVE, itemId = "ch-5", seriesId = "ignored")
        assertEquals("ch-5", liveHist.toCatalogueItem().id)
    }

    @Test
    fun playbackProgressToCatalogueItemMapsSeriesToSeriesIdAndPreservesDirectUrl() {
        val progress = PlaybackProgress(
            sourceId = "src-1",
            itemId = "ep-99",
            kind = CatalogueKind.SERIES,
            name = "",
            imageUrl = "https://img.example/ep99.jpg",
            containerExtension = "mkv",
            seriesId = "series-12",
            positionMs = 120_000L,
            durationMs = 600_000L,
            directUrl = "https://cdn.example/ep99.mkv"
        )
        val item = progress.toCatalogueItem()
        assertEquals("series-12", item.id)
        assertEquals("ep-99", item.name)
        assertEquals("mkv", item.containerExtension)
        assertEquals("https://cdn.example/ep99.mkv", item.directUrl)

        val noSeries = progress.copy(seriesId = "", name = "Episode 99")
        assertEquals("ep-99", noSeries.toCatalogueItem().id)
        assertEquals("Episode 99", noSeries.toCatalogueItem().name)
    }

    @Test
    fun playbackProgressToPlaybackTargetRespectsResumeWatchedAndDirectUrl() {
        val unfinished = PlaybackProgress(
            sourceId = "src-1",
            itemId = "m-1",
            kind = CatalogueKind.MOVIE,
            name = "Movie 1",
            containerExtension = "",
            positionMs = 300_000L,
            durationMs = 1_000_000L,
            directUrl = "https://cdn.example/m1.mp4",
            watched = false
        )
        val resumedTarget = unfinished.toPlaybackTarget(resume = true)
        assertEquals(300_000L, resumedTarget.startPositionMs)
        assertEquals("mp4", resumedTarget.containerExtension)
        assertEquals("https://cdn.example/m1.mp4", resumedTarget.directUrl)

        val restartTarget = unfinished.toPlaybackTarget(resume = false)
        assertEquals(0L, restartTarget.startPositionMs)
        assertEquals("https://cdn.example/m1.mp4", restartTarget.directUrl)

        val watchedFlag = unfinished.copy(watched = true)
        assertTrue(watchedFlag.isFinished)
        assertEquals(0L, watchedFlag.toPlaybackTarget(resume = true).startPositionMs)

        val ninetyPercent = unfinished.copy(positionMs = 900_000L, durationMs = 1_000_000L, watched = false)
        assertTrue(ninetyPercent.isFinished)
        assertEquals(0L, ninetyPercent.toPlaybackTarget(resume = true).startPositionMs)
    }

    @Test
    fun catalogueItemToPlaybackTargetPreservesDirectUrl() {
        val item = CatalogueItem(
            id = "live-1",
            name = "Channel 1",
            kind = CatalogueKind.LIVE,
            containerExtension = "",
            directUrl = "https://cdn.example/live1.m3u8"
        )
        val target = item.toPlaybackTarget("src-9", startPositionMs = 5_000L)
        assertEquals("src-9", target.sourceId)
        assertEquals("live-1", target.itemId)
        assertEquals("mp4", target.containerExtension)
        assertEquals(5_000L, target.startPositionMs)
        assertEquals("https://cdn.example/live1.m3u8", target.directUrl)
    }

    @Test
    fun redactErrorMessageHandlesNullBlankRedactionAndTruncation() {
        val defaultMsg = "Unable to reach the server. Check the URL and network connection."
        assertEquals(defaultMsg, redactErrorMessage(null))
        assertEquals(defaultMsg, redactErrorMessage("   "))

        val withSecret = "Failed calling http://user:pass@host.local:8080/live/alice/secret/123?token=abc123"
        val redacted = redactErrorMessage(withSecret)
        assertFalse(redacted.contains("secret"))
        assertFalse(redacted.contains("abc123"))
        assertFalse(redacted.contains("user:pass"))
        assertTrue(redacted.contains("***"))

        val longMsg = "x".repeat(320)
        assertEquals(260, redactErrorMessage(longMsg).length)
    }

    @Test
    fun formatDurationMsFormatsNegativeZeroMinutesAndHours() {
        assertEquals("00:00", formatDurationMs(-5_000L))
        assertEquals("00:00", formatDurationMs(0L))
        assertEquals("01:05", formatDurationMs(65_000L))
        assertEquals("1:01:01", formatDurationMs(3_661_000L))
    }

    @Test
    fun formatEpochClockHandlesInvalidAndValidUtcTimestamps() {
        assertEquals("--:--", formatEpochClock(0L))
        assertEquals("--:--", formatEpochClock(-100L))

        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            assertEquals("00:00", formatEpochClock(1_700_000_000L - (1_700_000_000L % 86_400L)))
            assertEquals("13:45", formatEpochClock((13L * 3600L) + (45L * 60L)))
        } finally {
            TimeZone.setDefault(original)
        }
    }

    @Test
    fun progressKeyUsesSourceKindApiValueAndItemId() {
        assertEquals("s1:live:10", progressKey("s1", CatalogueKind.LIVE, "10"))
        assertEquals("s1:movie:20", progressKey("s1", CatalogueKind.MOVIE, "20"))
        assertEquals("s1:series:30", progressKey("s1", CatalogueKind.SERIES, "30"))
    }
}

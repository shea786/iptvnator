package org.iptvnator.androidtv.player

import android.content.Intent
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.StreamFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackFallbackTest {

    @Test
    fun nextFallbackFormat_liveTogglesOnceWhenEnabled() {
        assertEquals(
            StreamFormat.TS,
            PlaybackFallback.nextFallbackFormat(
                current = StreamFormat.HLS,
                kind = CatalogueKind.LIVE,
                alreadyTried = false,
                autoFallbackEnabled = true
            )
        )
        assertEquals(
            StreamFormat.HLS,
            PlaybackFallback.nextFallbackFormat(
                current = StreamFormat.TS,
                kind = CatalogueKind.LIVE,
                alreadyTried = false,
                autoFallbackEnabled = true
            )
        )
    }

    @Test
    fun nextFallbackFormat_returnsNullWhenAlreadyTriedOrDisabled() {
        assertNull(
            PlaybackFallback.nextFallbackFormat(
                current = StreamFormat.HLS,
                kind = CatalogueKind.LIVE,
                alreadyTried = true,
                autoFallbackEnabled = true
            )
        )
        assertNull(
            PlaybackFallback.nextFallbackFormat(
                current = StreamFormat.HLS,
                kind = CatalogueKind.LIVE,
                alreadyTried = false,
                autoFallbackEnabled = false
            )
        )
    }

    @Test
    fun nextFallbackFormat_onlyTriggersForLive() {
        assertNull(
            PlaybackFallback.nextFallbackFormat(
                current = StreamFormat.HLS,
                kind = CatalogueKind.MOVIE,
                alreadyTried = false,
                autoFallbackEnabled = true
            )
        )
        assertNull(
            PlaybackFallback.nextFallbackFormat(
                current = StreamFormat.TS,
                kind = CatalogueKind.SERIES,
                alreadyTried = false,
                autoFallbackEnabled = true
            )
        )
    }

    @Test
    fun clampSeekPosition_clampsWithinDuration() {
        assertEquals(0L, PlaybackFallback.clampSeekPosition(-5_000L, 120_000L))
        assertEquals(45_000L, PlaybackFallback.clampSeekPosition(45_000L, 120_000L))
        assertEquals(120_000L, PlaybackFallback.clampSeekPosition(150_000L, 120_000L))
        assertEquals(0L, PlaybackFallback.clampSeekPosition(0L, 120_000L))
        assertEquals(120_000L, PlaybackFallback.clampSeekPosition(120_000L, 120_000L))
        assertEquals(0L, PlaybackFallback.clampSeekPosition(30_000L, 0L))
        assertEquals(0L, PlaybackFallback.clampSeekPosition(30_000L, -100L))
    }

    @Test
    fun formatDurationMs_formatsMinutesAndHours() {
        assertEquals("00:00", PlaybackFallback.formatDurationMs(0L))
        assertEquals("00:00", PlaybackFallback.formatDurationMs(-2_000L))
        assertEquals("00:42", PlaybackFallback.formatDurationMs(42_500L))
        assertEquals("05:09", PlaybackFallback.formatDurationMs(309_000L))
        assertEquals("59:59", PlaybackFallback.formatDurationMs(3_599_000L))
        assertEquals("1:00:00", PlaybackFallback.formatDurationMs(3_600_000L))
        assertEquals("2:03:04", PlaybackFallback.formatDurationMs(7_384_000L))
    }

    @Test
    fun shouldResumePosition_enforcesStartAndEndThresholds() {
        assertFalse(PlaybackFallback.shouldResumePosition(0L, 100_000L))
        assertFalse(PlaybackFallback.shouldResumePosition(4_999L, 100_000L))
        assertTrue(PlaybackFallback.shouldResumePosition(5_000L, 100_000L))
        assertTrue(PlaybackFallback.shouldResumePosition(50_000L, 100_000L))
        assertTrue(PlaybackFallback.shouldResumePosition(94_999L, 100_000L))
        assertFalse(PlaybackFallback.shouldResumePosition(95_000L, 100_000L))
        assertFalse(PlaybackFallback.shouldResumePosition(99_000L, 100_000L))
        assertTrue(PlaybackFallback.shouldResumePosition(12_000L, 0L))
        assertFalse(PlaybackFallback.shouldResumePosition(3_000L, 0L))
    }

    @Test
    fun isHlsUrl_detectsM3u8Variants() {
        assertTrue(PlaybackFallback.isHlsUrl("http://example.com/live/channel.m3u8"))
        assertTrue(PlaybackFallback.isHlsUrl("http://example.com/live/channel.M3U8?token=abc"))
        assertTrue(PlaybackFallback.isHlsUrl("http://example.com/stream?format=m3u8&id=1"))
        assertFalse(PlaybackFallback.isHlsUrl("http://example.com/live/12345.ts"))
        assertFalse(PlaybackFallback.isHlsUrl("http://example.com/movie/12345.mp4"))
    }

    @Test
    fun redactStreamUrl_hidesCredentialsAndPaths() {
        val redacted = PlaybackFallback.redactStreamUrl(
            "http://secretuser:secretpass@iptv.example.com:8080/live/secretuser/secretpass/123.m3u8?token=xyz"
        )
        assertEquals("http://iptv.example.com:8080/<redacted>", redacted)
        assertFalse(redacted.contains("secretuser"))
        assertFalse(redacted.contains("secretpass"))
        assertFalse(redacted.contains("xyz"))
        assertEquals("<redacted>", PlaybackFallback.redactStreamUrl("not a url"))
    }

    @Test
    fun buildVlcIntentSpec_setsExpectedFieldsAndOmitsZeroPosition() {
        val url = "https://example.com/live/test.m3u8"
        val noPos = ExternalVlcLauncher.buildVlcIntentSpec(url, "News HD")
        assertEquals(Intent.ACTION_VIEW, noPos.action)
        assertEquals(url, noPos.url)
        assertEquals("video/*", noPos.mimeType)
        assertEquals("org.videolan.vlc", noPos.packageName)
        assertEquals("News HD", noPos.title)
        assertFalse(noPos.fromStart)
        assertNull(noPos.positionMs)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, noPos.flags)

        val negativePos = ExternalVlcLauncher.buildVlcIntentSpec(url, "News HD", positionMs = -5_000L)
        assertNull(negativePos.positionMs)

        val withPos = ExternalVlcLauncher.buildVlcIntentSpec(url, "Movie", positionMs = 45_000L)
        assertEquals(45_000L, withPos.positionMs)

        // Smoke-check buildVlcIntent under unitTests.isReturnDefaultValues (createChooser returns null on JVM stubs).
        assertNotNull(ExternalVlcLauncher.buildVlcIntent(url, "Movie", 45_000L))
    }
}

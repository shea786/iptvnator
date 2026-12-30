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
        assertNull(
            PlaybackFallback.nextFallbackFormat(
                current = StreamFormat.HLS,
                kind = CatalogueKind.LIVE,
                alreadyTried = false,
                autoFallbackEnabled = true,
                canSwitchFormat = false
            )
        )
    }

    @Test
    fun supportsFormatSwitch_onlyLiveWithoutDirectUrl() {
        assertTrue(PlaybackFallback.supportsFormatSwitch(CatalogueKind.LIVE, ""))
        assertTrue(PlaybackFallback.supportsFormatSwitch(CatalogueKind.LIVE, "   "))
        assertFalse(PlaybackFallback.supportsFormatSwitch(CatalogueKind.LIVE, "http://example.com/live.m3u8"))
        assertFalse(PlaybackFallback.supportsFormatSwitch(CatalogueKind.MOVIE, ""))
        assertFalse(PlaybackFallback.supportsFormatSwitch(CatalogueKind.SERIES, ""))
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
    fun isHlsUrl_detectsM3u8VariantsAndRejectsFalsePositives() {
        assertTrue(PlaybackFallback.isHlsUrl("http://example.com/live/channel.m3u8"))
        assertTrue(PlaybackFallback.isHlsUrl("http://example.com/live/channel.M3U8?token=abc"))
        assertTrue(PlaybackFallback.isHlsUrl("http://example.com/live/channel.m3u8#fragment"))
        assertTrue(PlaybackFallback.isHlsUrl("http://example.com/stream?format=m3u8&id=1"))
        assertTrue(PlaybackFallback.isHlsUrl("http://example.com/stream?output=hls"))
        assertTrue(PlaybackFallback.isHlsUrl("http://example.com/stream?id=1&type=HLS"))
        assertTrue(PlaybackFallback.isHlsUrl("http://example.com/stream?ext=m3u8"))
        assertFalse(PlaybackFallback.isHlsUrl(""))
        assertFalse(PlaybackFallback.isHlsUrl("http://m3u8.cdn.example/1.ts"))
        assertFalse(PlaybackFallback.isHlsUrl("http://example.com/m3u8/1.ts"))
        assertFalse(PlaybackFallback.isHlsUrl("http://example.com/stream?alt=m3u8"))
        assertFalse(PlaybackFallback.isHlsUrl("http://example.com/stream?format=m3u8x"))
        assertFalse(PlaybackFallback.isHlsUrl("http://example.com/stream?format=hls-low"))
        assertFalse(PlaybackFallback.isHlsUrl("http://example.com/live/123.ts#?format=hls"))
        assertFalse(PlaybackFallback.isHlsUrl("http://example.com/live/12345.ts"))
        assertFalse(PlaybackFallback.isHlsUrl("http://example.com/movie/12345.mp4"))
    }

    @Test
    fun isExtensionlessStreamUrl_identifiesExtensionlessEndpoints() {
        assertTrue(PlaybackFallback.isExtensionlessStreamUrl("http://example.com/live/user/pass/12345"))
        assertTrue(PlaybackFallback.isExtensionlessStreamUrl("http://example.com/live/12345?token=abc"))
        assertTrue(PlaybackFallback.isExtensionlessStreamUrl("http://example.com/live/"))
        assertTrue(PlaybackFallback.isExtensionlessStreamUrl("http://example.com:8080"))
        assertFalse(PlaybackFallback.isExtensionlessStreamUrl(""))
        assertFalse(PlaybackFallback.isExtensionlessStreamUrl("http://example.com/live/12345.ts"))
        assertFalse(PlaybackFallback.isExtensionlessStreamUrl("http://example.com/live/12345.m3u8?token=abc"))
        assertFalse(PlaybackFallback.isExtensionlessStreamUrl("http://example.com/movie/99.mp4"))
    }

    @Test
    fun liveRecoveryWindow_limitsAttemptsWithinWindowAndResets() {
        val window = LiveRecoveryWindow(maxAttempts = 3, windowMs = 60_000L)
        assertTrue(window.tryRecordAttempt(1_000L))
        assertTrue(window.tryRecordAttempt(10_000L))
        assertTrue(window.tryRecordAttempt(20_000L))
        assertFalse(window.tryRecordAttempt(30_000L))
        // After the oldest attempt ages past 60s, a new attempt is allowed.
        assertTrue(window.tryRecordAttempt(62_000L))
        assertFalse(window.tryRecordAttempt(63_000L))
        window.reset()
        assertTrue(window.tryRecordAttempt(64_000L))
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
    fun isAllowedStreamScheme_enforcesAllowlist() {
        assertTrue(ExternalVlcLauncher.isAllowedStreamScheme("http://example.com/live.ts"))
        assertTrue(ExternalVlcLauncher.isAllowedStreamScheme("HTTPS://example.com/live.m3u8"))
        assertTrue(ExternalVlcLauncher.isAllowedStreamScheme("rtsp://example.com:554/stream"))
        assertTrue(ExternalVlcLauncher.isAllowedStreamScheme("rtmp://example.com/app/stream"))
        assertTrue(ExternalVlcLauncher.isAllowedStreamScheme("rtp://239.0.0.1:5000"))
        assertTrue(ExternalVlcLauncher.isAllowedStreamScheme("udp://@239.0.0.1:5000"))
        assertTrue(ExternalVlcLauncher.isAllowedStreamScheme("  https://example.com/trim.m3u8  "))
        assertFalse(ExternalVlcLauncher.isAllowedStreamScheme(""))
        assertFalse(ExternalVlcLauncher.isAllowedStreamScheme("   "))
        assertFalse(ExternalVlcLauncher.isAllowedStreamScheme("file:///etc/passwd"))
        assertFalse(ExternalVlcLauncher.isAllowedStreamScheme("content://media/external/video/1"))
        assertFalse(ExternalVlcLauncher.isAllowedStreamScheme("javascript:alert(1)"))
        assertFalse(ExternalVlcLauncher.isAllowedStreamScheme("intent://example.com#Intent;end"))
        assertFalse(ExternalVlcLauncher.isAllowedStreamScheme("ftp://example.com/video.mp4"))
        assertFalse(ExternalVlcLauncher.isAllowedStreamScheme("http://"))
        assertFalse(ExternalVlcLauncher.isAllowedStreamScheme("http://example.com/live\n.ts"))
        assertFalse(ExternalVlcLauncher.isAllowedStreamScheme("example.com/live.ts"))
    }

    @Test
    fun buildVlcIntentSpec_setsExpectedFieldsAndFromStart() {
        val url = "https://example.com/live/test.m3u8"
        val noPos = ExternalVlcLauncher.buildVlcIntentSpec("  $url  ", "News HD")
        assertEquals(Intent.ACTION_VIEW, noPos.action)
        assertEquals(url, noPos.url)
        assertEquals("video/*", noPos.mimeType)
        assertEquals("org.videolan.vlc", noPos.packageName)
        assertEquals("News HD", noPos.title)
        assertTrue(noPos.fromStart)
        assertNull(noPos.positionMs)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, noPos.flags)

        val negativePos = ExternalVlcLauncher.buildVlcIntentSpec(url, "News HD", positionMs = -5_000L)
        assertTrue(negativePos.fromStart)
        assertNull(negativePos.positionMs)

        val withPos = ExternalVlcLauncher.buildVlcIntentSpec(
            url,
            "Movie",
            positionMs = 45_000L,
            addNewTaskFlag = false
        )
        assertFalse(withPos.fromStart)
        assertEquals(45_000L, withPos.positionMs)
        assertEquals(0, withPos.flags)

        // Smoke-check buildVlcIntent under unitTests.isReturnDefaultValues (String.toUri returns null on JVM stubs).
        assertNotNull(ExternalVlcLauncher.buildVlcIntent(url, "Movie", 45_000L))
    }
}

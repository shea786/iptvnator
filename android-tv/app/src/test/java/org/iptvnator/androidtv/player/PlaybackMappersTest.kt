package org.iptvnator.androidtv.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.StreamFormat
import org.iptvnator.androidtv.core.model.VideoAspect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(UnstableApi::class)
class PlaybackMappersTest {

    @Test
    fun mapPlaybackError_mapsAllCategoriesAndGatesFormatSwitch() {
        val cases = listOf(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED to "Network connection failed.",
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT to "Connection timed out while loading the stream.",
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS to "The server rejected the stream request.",
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND to "Stream endpoint was not found.",
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED to "This stream format is not supported by Media3.",
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED to "This stream format is not supported by Media3.",
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED to "The stream data could not be parsed.",
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED to "The stream data could not be parsed.",
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED to "Video or audio codec is not supported on this device.",
            PlaybackException.ERROR_CODE_DECODING_FAILED to "Video or audio codec is not supported on this device.",
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED to "Video or audio codec is not supported on this device."
        )
        cases.forEach { (code, expectedDetail) ->
            val err = PlaybackException("boom", null, code)
            val info = mapPlaybackError(err, CatalogueKind.LIVE, StreamFormat.HLS)
            assertEquals("Playback error", info.title)
            assertEquals(expectedDetail, info.detail)
            assertTrue(info.canSwitchFormat)
            assertEquals(StreamFormat.TS, info.fallbackFormat)
        }

        val unknownErr = PlaybackException("boom", null, PlaybackException.ERROR_CODE_TIMEOUT)
        val unknownInfo = mapPlaybackError(unknownErr, CatalogueKind.LIVE, StreamFormat.TS)
        assertEquals("Playback stopped unexpectedly (${unknownErr.errorCodeName}).", unknownInfo.detail)
        assertTrue(unknownInfo.canSwitchFormat)
        assertEquals(StreamFormat.HLS, unknownInfo.fallbackFormat)

        val liveNoSwitch = mapPlaybackError(unknownErr, CatalogueKind.LIVE, StreamFormat.HLS, canSwitchFormat = false)
        assertFalse(liveNoSwitch.canSwitchFormat)
        assertNull(liveNoSwitch.fallbackFormat)

        listOf(CatalogueKind.MOVIE, CatalogueKind.SERIES, null).forEach { kind ->
            val info = mapPlaybackError(unknownErr, kind, StreamFormat.HLS, canSwitchFormat = true)
            assertFalse(info.canSwitchFormat)
            assertNull(info.fallbackFormat)
        }
    }

    @Test
    fun formatTrackLabel_combinesLanguageLabelAndChannels() {
        val (forcedLabel, forcedLang) = formatTrackLabel(
            rawLabel = "Forced",
            languageCode = "en",
            channelCount = Format.NO_VALUE,
            trackType = C.TRACK_TYPE_TEXT,
            prefix = "Subtitle",
            index = 1
        )
        assertEquals("English · Forced", forcedLabel)
        assertEquals("en", forcedLang)

        val (dupLabel, dupLang) = formatTrackLabel(
            rawLabel = "English Commentary",
            languageCode = "en",
            channelCount = 2,
            trackType = C.TRACK_TYPE_AUDIO,
            prefix = "Audio",
            index = 1
        )
        assertEquals("English Commentary · Stereo", dupLabel)
        assertEquals("en", dupLang)

        val (undLabel, undLang) = formatTrackLabel(
            rawLabel = null,
            languageCode = "UND",
            channelCount = 6,
            trackType = C.TRACK_TYPE_AUDIO,
            prefix = "Audio",
            index = 2
        )
        assertEquals("Audio 2 · 5.1", undLabel)
        assertEquals("", undLang)

        val (chDupLabel, _) = formatTrackLabel(
            rawLabel = "Surround 5.1",
            languageCode = "fr",
            channelCount = 6,
            trackType = C.TRACK_TYPE_AUDIO,
            prefix = "Audio",
            index = 1
        )
        assertEquals("French · Surround 5.1", chDupLabel)
    }

    @Test
    fun extractTrackOptions_filtersUnsupportedAndFormatsSupportedTracks() {
        val audioSupported = Format.Builder()
            .setId("a1")
            .setSampleMimeType(MimeTypes.AUDIO_AAC)
            .setLanguage("en")
            .setLabel("Director")
            .setChannelCount(6)
            .build()
        val audioUnsupported = Format.Builder()
            .setId("a2")
            .setSampleMimeType(MimeTypes.AUDIO_E_AC3)
            .setLanguage("en")
            .setChannelCount(2)
            .build()
        val audioGroup = Tracks.Group(
            TrackGroup("audio-group", audioSupported, audioUnsupported),
            false,
            intArrayOf(C.FORMAT_HANDLED, C.FORMAT_UNSUPPORTED_SUBTYPE),
            booleanArrayOf(true, false)
        )

        val subForced = Format.Builder()
            .setId("s1")
            .setSampleMimeType(MimeTypes.TEXT_VTT)
            .setLanguage("en")
            .setLabel("Forced")
            .build()
        val subUnd = Format.Builder()
            .setId("s2")
            .setSampleMimeType(MimeTypes.APPLICATION_SUBRIP)
            .setLanguage("UND")
            .build()
        val subGroupEn = Tracks.Group(
            TrackGroup("text-group-en", subForced),
            false,
            intArrayOf(C.FORMAT_HANDLED),
            booleanArrayOf(false)
        )
        val subGroupUnd = Tracks.Group(
            TrackGroup("text-group-und", subUnd),
            false,
            intArrayOf(C.FORMAT_HANDLED),
            booleanArrayOf(true)
        )

        val tracks = Tracks(listOf(audioGroup, subGroupEn, subGroupUnd))

        val audioOptions = extractTrackOptions(tracks, C.TRACK_TYPE_AUDIO, "Audio")
        assertEquals(1, audioOptions.size)
        assertEquals("audio:0:0", audioOptions[0].id)
        assertEquals("English · Director · 5.1", audioOptions[0].label)
        assertEquals("en", audioOptions[0].language)
        assertTrue(audioOptions[0].selected)
        assertEquals(0, audioOptions[0].groupIndex)
        assertEquals(0, audioOptions[0].trackIndex)

        val subOptions = extractTrackOptions(tracks, C.TRACK_TYPE_TEXT, "Subtitle")
        assertEquals(2, subOptions.size)
        assertEquals("subtitle:1:0", subOptions[0].id)
        assertEquals("English · Forced", subOptions[0].label)
        assertEquals("en", subOptions[0].language)
        assertFalse(subOptions[0].selected)
        assertEquals("subtitle:2:0", subOptions[1].id)
        assertEquals("Subtitle 2", subOptions[1].label)
        assertEquals("", subOptions[1].language)
        assertTrue(subOptions[1].selected)
        assertEquals(2, subOptions[1].groupIndex)
        assertEquals(0, subOptions[1].trackIndex)
    }

    @Test
    fun videoAspect_toResizeMode_mapsAllModes() {
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIT, VideoAspect.FIT.toResizeMode())
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FILL, VideoAspect.FILL.toResizeMode())
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, VideoAspect.ZOOM.toResizeMode())
    }

    @Test
    fun computeTargetBufferBytes_capsLowRamAndSmallMemoryDevices() {
        val oneAndHalfGb = (1.5 * 1024 * 1024 * 1024).toLong()
        val twoGb = 2L * 1024L * 1024L * 1024L
        val fourGb = 4L * 1024L * 1024L * 1024L

        assertEquals(LOW_RAM_TARGET_BUFFER_BYTES, computeTargetBufferBytes(isLowRamDevice = true, totalMemBytes = fourGb))
        assertEquals(LOW_RAM_TARGET_BUFFER_BYTES, computeTargetBufferBytes(isLowRamDevice = false, totalMemBytes = oneAndHalfGb))
        assertEquals(LOW_RAM_TARGET_BUFFER_BYTES, computeTargetBufferBytes(isLowRamDevice = false, totalMemBytes = twoGb))
        assertEquals(DEFAULT_TARGET_BUFFER_BYTES, computeTargetBufferBytes(isLowRamDevice = false, totalMemBytes = fourGb))
    }
}

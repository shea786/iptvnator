package org.iptvnator.androidtv.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.StreamFormat
import org.iptvnator.androidtv.core.model.VideoAspect
import java.util.Locale

@OptIn(UnstableApi::class)
internal fun createExoPlayer(
    context: Context,
    trackSelector: DefaultTrackSelector
): ExoPlayer {
    val httpFactory = DefaultHttpDataSource.Factory()
        .setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(15_000)
        .setReadTimeoutMs(20_000)
        .setUserAgent("IPTVnator-AndroidTV/0.1.0")
    val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(15_000, 50_000, 2_500, 5_000)
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()
    return ExoPlayer.Builder(context)
        .setTrackSelector(trackSelector)
        .setLoadControl(loadControl)
        .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
        .build()
}

@OptIn(UnstableApi::class)
fun VideoAspect.toResizeMode(): Int = when (this) {
    VideoAspect.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
    VideoAspect.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
    VideoAspect.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
}

@OptIn(UnstableApi::class)
internal fun extractTrackOptions(
    tracks: Tracks,
    trackType: Int,
    prefix: String
): List<TrackOption> {
    val result = mutableListOf<TrackOption>()
    var counter = 1
    tracks.groups.forEachIndexed { groupIdx, group ->
        if (group.type != trackType) return@forEachIndexed
        for (trackIdx in 0 until group.length) {
            if (!group.isTrackSupported(trackIdx)) continue
            val fmt = group.getTrackFormat(trackIdx)
            val lang = fmt.language
                ?.takeIf { it.isNotBlank() && it != C.LANGUAGE_UNDETERMINED }
                .orEmpty()
            val langName = lang.takeIf { it.isNotEmpty() }
                ?.let {
                    Locale.forLanguageTag(it)
                        .getDisplayLanguage(Locale.ENGLISH)
                        .ifBlank { it }
                }
            val channels = when (fmt.channelCount) {
                1 -> "Mono"
                2 -> "Stereo"
                6 -> "5.1"
                8 -> "7.1"
                else -> null
            }.takeIf { trackType == C.TRACK_TYPE_AUDIO }
            val base = fmt.label?.takeIf { it.isNotBlank() } ?: langName ?: "$prefix $counter"
            val label = listOfNotNull(
                base,
                channels?.takeUnless { base.contains(it, ignoreCase = true) }
            ).joinToString(" · ")
            result += TrackOption(
                id = "${prefix.lowercase(Locale.US)}:$groupIdx:$trackIdx",
                label = label,
                language = lang,
                selected = group.isTrackSelected(trackIdx),
                groupIndex = groupIdx,
                trackIndex = trackIdx
            )
            counter++
        }
    }
    return result
}

internal fun mapPlaybackError(
    error: PlaybackException,
    kind: CatalogueKind?,
    format: StreamFormat
): PlaybackErrorInfo {
    val detail = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ->
            "Network connection failed."
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
            "Connection timed out while loading the stream."
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
            "The server rejected the stream request."
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
            "Stream endpoint was not found."
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ->
            "This stream format is not supported by Media3."
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ->
            "The stream data could not be parsed."
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
            "Video or audio codec is not supported on this device."
        else ->
            "Playback stopped unexpectedly (${error.errorCodeName})."
    }
    val isLive = kind == CatalogueKind.LIVE
    return PlaybackErrorInfo(
        title = "Playback error",
        detail = detail,
        canSwitchFormat = isLive,
        fallbackFormat = if (isLive) format.toggled() else null
    )
}

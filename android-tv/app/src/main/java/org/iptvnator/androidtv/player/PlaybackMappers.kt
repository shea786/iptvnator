package org.iptvnator.androidtv.player

import android.app.ActivityManager
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.ui.AspectRatioFrameLayout
import org.iptvnator.androidtv.BuildConfig
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.StreamFormat
import org.iptvnator.androidtv.core.model.VideoAspect
import java.util.Locale

internal const val LOW_RAM_THRESHOLD_BYTES: Long = 2L * 1024L * 1024L * 1024L
internal const val LOW_RAM_TARGET_BUFFER_BYTES: Int = 24 * 1024 * 1024
internal const val DEFAULT_TARGET_BUFFER_BYTES: Int = 48 * 1024 * 1024

internal fun computeTargetBufferBytes(isLowRamDevice: Boolean, totalMemBytes: Long): Int =
    if (isLowRamDevice || totalMemBytes <= LOW_RAM_THRESHOLD_BYTES) {
        LOW_RAM_TARGET_BUFFER_BYTES
    } else {
        DEFAULT_TARGET_BUFFER_BYTES
    }

private fun resolveTargetBufferBytes(context: Context): Int {
    val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val isLowRam = runCatching { activityManager?.isLowRamDevice == true }.getOrDefault(false)
    val totalMem = runCatching {
        val memInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memInfo)
        memInfo.totalMem
    }.getOrDefault(0L)
    return computeTargetBufferBytes(isLowRam, totalMem)
}

@OptIn(UnstableApi::class)
internal fun createExoPlayer(
    context: Context,
    trackSelector: DefaultTrackSelector
): ExoPlayer {
    val httpFactory = DefaultHttpDataSource.Factory()
        .setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(15_000)
        .setReadTimeoutMs(20_000)
        .setUserAgent("IPTVnator-AndroidTV/${BuildConfig.VERSION_NAME}")
    val mediaSourceFactory = DefaultMediaSourceFactory(httpFactory)
        .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(5))
    val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(12_000, 28_000, 2_500, 5_000)
        .setTargetBufferBytes(resolveTargetBufferBytes(context))
        .setPrioritizeTimeOverSizeThresholds(false)
        .build()
    val renderersFactory = DefaultRenderersFactory(context)
        .setEnableDecoderFallback(true)
    val audioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
        .build()
    return ExoPlayer.Builder(context, renderersFactory)
        .setTrackSelector(trackSelector)
        .setLoadControl(loadControl)
        .setMediaSourceFactory(mediaSourceFactory)
        .setAudioAttributes(audioAttributes, true)
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .build()
}

@OptIn(UnstableApi::class)
fun VideoAspect.toResizeMode(): Int = when (this) {
    VideoAspect.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
    VideoAspect.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
    VideoAspect.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
}

internal fun formatTrackLabel(
    rawLabel: String?,
    languageCode: String?,
    channelCount: Int,
    trackType: Int,
    prefix: String,
    index: Int
): Pair<String, String> {
    val lang = languageCode
        ?.trim()
        ?.takeIf { it.isNotEmpty() && !it.equals(C.LANGUAGE_UNDETERMINED, ignoreCase = true) }
        .orEmpty()
    val langName = lang.takeIf { it.isNotEmpty() }
        ?.let {
            Locale.forLanguageTag(it)
                .getDisplayLanguage(Locale.ENGLISH)
                .ifBlank { it }
        }
    val cleanLabel = rawLabel?.trim()?.takeIf { it.isNotEmpty() }
    val base = when {
        langName != null && cleanLabel != null ->
            if (cleanLabel.contains(langName, ignoreCase = true)) cleanLabel
            else "$langName · $cleanLabel"
        cleanLabel != null -> cleanLabel
        langName != null -> langName
        else -> "$prefix $index"
    }
    val channels = when (channelCount) {
        1 -> "Mono"
        2 -> "Stereo"
        6 -> "5.1"
        8 -> "7.1"
        else -> null
    }.takeIf { trackType == C.TRACK_TYPE_AUDIO }
    val fullLabel = listOfNotNull(
        base,
        channels?.takeUnless { base.contains(it, ignoreCase = true) }
    ).joinToString(" · ")
    return fullLabel to lang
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
            val (label, lang) = formatTrackLabel(
                rawLabel = fmt.label,
                languageCode = fmt.language,
                channelCount = fmt.channelCount,
                trackType = trackType,
                prefix = prefix,
                index = counter
            )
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
    format: StreamFormat,
    canSwitchFormat: Boolean = kind == CatalogueKind.LIVE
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
    val allowSwitch = kind == CatalogueKind.LIVE && canSwitchFormat
    return PlaybackErrorInfo(
        title = "Playback error",
        detail = detail,
        canSwitchFormat = allowSwitch,
        fallbackFormat = if (allowSwitch) format.toggled() else null
    )
}

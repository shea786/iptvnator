package org.iptvnator.androidtv.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.PlaybackTarget
import org.iptvnator.androidtv.core.model.StreamFormat
import org.iptvnator.androidtv.core.model.VideoAspect

@OptIn(UnstableApi::class)
class PlaybackController(
    context: Context,
    private val scope: CoroutineScope,
    private val streamUrlProvider: suspend (PlaybackTarget, StreamFormat) -> Result<String>,
    initialAspect: VideoAspect = VideoAspect.FIT,
    initialFormat: StreamFormat = StreamFormat.HLS,
    var autoFallbackEnabled: Boolean = true
) {
    private val trackSelector = DefaultTrackSelector(context)
    val exoPlayer: ExoPlayer = createExoPlayer(context, trackSelector)

    private val _uiState = MutableStateFlow(PlayerUiState(activeFormat = initialFormat, aspect = initialAspect))
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    var currentStreamUrl: String? = null
        private set

    private var currentTarget: PlaybackTarget? = null
    private var pendingResumePositionMs: Long = 0L
    private var retriedBehindLiveWindow: Boolean = false
    private var released: Boolean = false
    private var loadJob: Job? = null
    private var positionJob: Job? = null
    private var noticeJob: Job? = null

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (released) return
            val durationMs = safeDurationMs()
            if (playbackState == Player.STATE_READY) {
                applyPendingResumeIfNeeded(durationMs)
                scheduleNoticeClear()
            }
            _uiState.update {
                it.copy(
                    isBuffering = playbackState == Player.STATE_BUFFERING,
                    isPlaying = exoPlayer.isPlaying,
                    positionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
                    durationMs = durationMs
                )
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (released) return
            _uiState.update {
                it.copy(isPlaying = isPlaying, positionMs = exoPlayer.currentPosition.coerceAtLeast(0L), durationMs = safeDurationMs())
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (!released) refreshTracks(tracks)
        }

        override fun onPlayerError(error: PlaybackException) {
            if (released) return
            val target = currentTarget
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW &&
                target?.kind == CatalogueKind.LIVE && !retriedBehindLiveWindow
            ) {
                retriedBehindLiveWindow = true
                exoPlayer.seekToDefaultPosition()
                exoPlayer.prepare()
                return
            }
            val failedFormat = _uiState.value.activeFormat
            val fallback = target?.let {
                PlaybackFallback.nextFallbackFormat(failedFormat, it.kind, _uiState.value.triedFallbackFormat, autoFallbackEnabled)
            }
            if (target != null && fallback != null) {
                triggerFormatFallback(target, failedFormat, fallback)
                return
            }
            _uiState.update {
                it.copy(isBuffering = false, isPlaying = false, error = mapPlaybackError(error, target?.kind, failedFormat))
            }
        }
    }

    init {
        exoPlayer.addListener(playerListener)
        positionJob = scope.launch {
            while (isActive && !released) {
                val state = exoPlayer.playbackState
                if (state == Player.STATE_READY || state == Player.STATE_BUFFERING) {
                    _uiState.update {
                        it.copy(positionMs = exoPlayer.currentPosition.coerceAtLeast(0L), durationMs = safeDurationMs())
                    }
                }
                delay(500L)
            }
        }
    }

    fun play(target: PlaybackTarget, format: StreamFormat = _uiState.value.activeFormat) {
        if (released) return
        currentTarget = target
        currentStreamUrl = null
        retriedBehindLiveWindow = false
        pendingResumePositionMs = if (target.kind != CatalogueKind.LIVE) target.startPositionMs else 0L
        _uiState.update {
            it.copy(
                isBuffering = true, isPlaying = false, positionMs = 0L, durationMs = 0L,
                activeFormat = format, triedFallbackFormat = false,
                audioTracks = emptyList(), subtitleTracks = emptyList(),
                error = null, statusNotice = null
            )
        }
        loadStream(target, format, preserveNotice = false)
    }

    fun togglePlayPause() {
        if (released) return
        when {
            exoPlayer.playbackState == Player.STATE_ENDED -> { exoPlayer.seekTo(0L); exoPlayer.playWhenReady = true; exoPlayer.play() }
            exoPlayer.isPlaying -> exoPlayer.pause()
            else -> { exoPlayer.playWhenReady = true; exoPlayer.play() }
        }
    }

    fun seekBy(deltaMs: Long) = seekTo(exoPlayer.currentPosition + deltaMs)

    fun seekTo(positionMs: Long) {
        if (released) return
        val clamped = PlaybackFallback.clampSeekPosition(positionMs, safeDurationMs())
        exoPlayer.seekTo(clamped)
        _uiState.update { it.copy(positionMs = clamped) }
    }

    fun retry() {
        val target = currentTarget ?: return
        if (released) return
        if (target.kind != CatalogueKind.LIVE && exoPlayer.currentPosition > 0L) {
            pendingResumePositionMs = exoPlayer.currentPosition
        }
        _uiState.update { it.copy(isBuffering = true, error = null, statusNotice = null) }
        loadStream(target, _uiState.value.activeFormat, preserveNotice = false)
    }

    fun switchFormat(format: StreamFormat) {
        val target = currentTarget ?: return
        if (released) return
        if (target.kind != CatalogueKind.LIVE && exoPlayer.currentPosition > 0L) {
            pendingResumePositionMs = exoPlayer.currentPosition
        }
        val notice = "Switched to ${PlaybackFallback.shortFormatName(format)}"
        _uiState.update {
            it.copy(activeFormat = format, triedFallbackFormat = true, isBuffering = true, error = null, statusNotice = notice)
        }
        loadStream(target, format, preserveNotice = true)
    }

    fun cycleAspect() {
        _uiState.update { it.copy(aspect = it.aspect.next()) }
    }

    fun selectAudioTrack(option: TrackOption) {
        val group = exoPlayer.currentTracks.groups.getOrNull(option.groupIndex) ?: return
        if (group.type != C.TRACK_TYPE_AUDIO || option.trackIndex !in 0 until group.length) return
        trackSelector.parameters = trackSelector.buildUponParameters()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .addOverride(TrackSelectionOverride(group.mediaTrackGroup, listOf(option.trackIndex)))
            .build()
        _uiState.update { s -> s.copy(audioTracks = s.audioTracks.map { it.copy(selected = it.id == option.id) }) }
    }

    fun selectSubtitleTrack(option: TrackOption) {
        val builder = trackSelector.buildUponParameters().clearOverridesOfType(C.TRACK_TYPE_TEXT)
        if (option.isDisabledOption) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            val group = exoPlayer.currentTracks.groups.getOrNull(option.groupIndex) ?: return
            if (group.type != C.TRACK_TYPE_TEXT || option.trackIndex !in 0 until group.length) return
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .addOverride(TrackSelectionOverride(group.mediaTrackGroup, listOf(option.trackIndex)))
        }
        trackSelector.parameters = builder.build()
        _uiState.update { s -> s.copy(subtitleTracks = s.subtitleTracks.map { it.copy(selected = it.id == option.id) }) }
    }

    fun release() {
        if (released) return
        released = true
        loadJob?.cancel()
        positionJob?.cancel()
        noticeJob?.cancel()
        exoPlayer.removeListener(playerListener)
        exoPlayer.release()
    }

    private fun applyPendingResumeIfNeeded(durationMs: Long) {
        if (pendingResumePositionMs <= 0L || currentTarget?.kind == CatalogueKind.LIVE) return
        val resume = pendingResumePositionMs
        pendingResumePositionMs = 0L
        if (PlaybackFallback.shouldResumePosition(resume, durationMs)) {
            exoPlayer.seekTo(if (durationMs > 0L) PlaybackFallback.clampSeekPosition(resume, durationMs) else resume)
        }
    }

    private fun loadStream(target: PlaybackTarget, format: StreamFormat, preserveNotice: Boolean) {
        loadJob?.cancel()
        noticeJob?.cancel()
        loadJob = scope.launch {
            val result = runCatching { streamUrlProvider(target, format) }.getOrElse { Result.failure(it) }
            if (released || !isActive) return@launch
            result.onSuccess { url ->
                if (url.isBlank()) {
                    handleLoadFailure(target, format, "Stream URL was empty.")
                    return@onSuccess
                }
                currentStreamUrl = url
                val builder = MediaItem.Builder().setUri(url)
                if (PlaybackFallback.isHlsUrl(url)) builder.setMimeType(MimeTypes.APPLICATION_M3U8)
                exoPlayer.setMediaItem(builder.build())
                exoPlayer.prepare()
                exoPlayer.playWhenReady = true
                if (!preserveNotice) _uiState.update { it.copy(statusNotice = null) }
            }.onFailure { err ->
                val redacted = org.iptvnator.androidtv.core.network.UrlRedactor.redact(
                    err.message ?: "Unable to resolve stream."
                )
                handleLoadFailure(target, format, redacted.take(120))
            }
        }
    }

    private fun handleLoadFailure(target: PlaybackTarget, failedFormat: StreamFormat, reason: String) {
        val fallback = PlaybackFallback.nextFallbackFormat(
            failedFormat, target.kind, _uiState.value.triedFallbackFormat, autoFallbackEnabled
        )
        if (fallback != null) {
            triggerFormatFallback(target, failedFormat, fallback)
            return
        }
        val redacted = org.iptvnator.androidtv.core.network.UrlRedactor.redact(reason)
        val safeDetail = if (redacted.contains("://")) "Failed to load stream." else redacted.take(120)
        val isLive = target.kind == CatalogueKind.LIVE
        _uiState.update {
            it.copy(
                isBuffering = false, isPlaying = false,
                error = PlaybackErrorInfo("Stream unavailable", safeDetail, isLive, if (isLive) failedFormat.toggled() else null)
            )
        }
    }

    private fun triggerFormatFallback(target: PlaybackTarget, failed: StreamFormat, fallback: StreamFormat) {
        val notice = "Stream failed on ${PlaybackFallback.shortFormatName(failed)} — retrying ${PlaybackFallback.shortFormatName(fallback)}..."
        _uiState.update { it.copy(activeFormat = fallback, triedFallbackFormat = true, isBuffering = true, error = null, statusNotice = notice) }
        loadStream(target, fallback, preserveNotice = true)
    }

    private fun refreshTracks(tracks: Tracks) {
        val audio = extractTrackOptions(tracks, C.TRACK_TYPE_AUDIO, "Audio")
        val rawSubs = extractTrackOptions(tracks, C.TRACK_TYPE_TEXT, "Subtitle")
        val textDisabled = trackSelector.parameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        val off = TrackOption("sub:off", "Off", selected = textDisabled || rawSubs.none { it.selected }, isDisabledOption = true)
        _uiState.update { it.copy(audioTracks = audio, subtitleTracks = listOf(off) + rawSubs) }
    }

    private fun scheduleNoticeClear() {
        if (_uiState.value.statusNotice == null) return
        noticeJob?.cancel()
        noticeJob = scope.launch {
            delay(4_500L)
            if (!released) _uiState.update { it.copy(statusNotice = null) }
        }
    }

    private fun safeDurationMs(): Long = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
}

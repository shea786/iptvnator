package org.iptvnator.androidtv.player

import android.content.Context
import android.os.SystemClock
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
import org.iptvnator.androidtv.core.network.UrlRedactor

@OptIn(UnstableApi::class)
class PlaybackController(
    context: Context,
    private val scope: CoroutineScope,
    private val streamUrlProvider: suspend (PlaybackTarget, StreamFormat) -> Result<String>,
    initialAspect: VideoAspect = VideoAspect.FIT,
    initialFormat: StreamFormat = StreamFormat.HLS,
    var autoFallbackEnabled: Boolean = true,
    private val onVodEnded: (target: PlaybackTarget, positionMs: Long, flushDurationMs: Long) -> Unit = { _, _, _ -> }
) {
    private val trackSelector = DefaultTrackSelector(context)
    val exoPlayer: ExoPlayer = createExoPlayer(context, trackSelector)

    private val _uiState = MutableStateFlow(PlayerUiState(activeFormat = initialFormat, aspect = initialAspect))
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    var currentStreamUrl: String? = null
        private set

    private var activeTarget: PlaybackTarget? = null
    private var hasReachedReadyForTarget: Boolean = false
    private var pendingResumePositionMs: Long = 0L
    private var wasPausedForBackground: Boolean = false
    private val behindLiveWindow = LiveRecoveryWindow(maxAttempts = 3, windowMs = 60_000L)
    private var liveEndReconnectAttempts: Int = 0
    private val liveReconnectBackoffsMs = longArrayOf(1_000L, 2_000L, 3_000L)
    private var currentStreamForcedHlsMime: Boolean = false
    private var retriedContainerAsHls: Boolean = false
    private var released: Boolean = false
    private var loadJob: Job? = null
    private var positionJob: Job? = null
    private var noticeJob: Job? = null
    private var reconnectJob: Job? = null
    private var sustainedReadyJob: Job? = null

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (released) return
            val durationMs = safeDurationMs()
            if (playbackState == Player.STATE_READY) {
                val resumedPos = applyPendingResumeIfNeeded(durationMs)
                hasReachedReadyForTarget = true
                wasPausedForBackground = false
                scheduleNoticeClear()
                scheduleSustainedReadyReset()
                _uiState.update {
                    it.copy(
                        isBuffering = false,
                        isPlaying = exoPlayer.isPlaying,
                        positionMs = resumedPos ?: exoPlayer.currentPosition.coerceAtLeast(0L),
                        durationMs = durationMs.takeIf { d -> d > 0L } ?: it.durationMs
                    )
                }
                return
            }
            sustainedReadyJob?.cancel()
            sustainedReadyJob = null
            if (playbackState == Player.STATE_ENDED) {
                handlePlaybackEnded(durationMs)
                return
            }
            val preservePosition = (playbackState == Player.STATE_IDLE && wasPausedForBackground) ||
                !hasReachedReadyForTarget || pendingResumePositionMs > 0L
            _uiState.update {
                it.copy(
                    isBuffering = playbackState == Player.STATE_BUFFERING,
                    isPlaying = exoPlayer.isPlaying,
                    positionMs = if (preservePosition) it.positionMs else exoPlayer.currentPosition.coerceAtLeast(0L),
                    durationMs = if (preservePosition) it.durationMs else (durationMs.takeIf { d -> d > 0L } ?: it.durationMs)
                )
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (released) return
            val canReadPlayerPosition = exoPlayer.playbackState != Player.STATE_IDLE &&
                hasReachedReadyForTarget && pendingResumePositionMs == 0L
            _uiState.update {
                it.copy(
                    isPlaying = isPlaying,
                    positionMs = if (canReadPlayerPosition) exoPlayer.currentPosition.coerceAtLeast(0L) else it.positionMs,
                    durationMs = if (canReadPlayerPosition) (safeDurationMs().takeIf { d -> d > 0L } ?: it.durationMs) else it.durationMs
                )
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (!released) refreshTracks(tracks)
        }

        override fun onPlayerError(error: PlaybackException) {
            if (released) return
            sustainedReadyJob?.cancel()
            sustainedReadyJob = null
            val target = activeTarget
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW &&
                target?.kind == CatalogueKind.LIVE &&
                behindLiveWindow.tryRecordAttempt(SystemClock.elapsedRealtime())
            ) {
                exoPlayer.seekToDefaultPosition()
                exoPlayer.prepare()
                exoPlayer.playWhenReady = true
                return
            }
            val url = currentStreamUrl
            if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED &&
                !retriedContainerAsHls &&
                !currentStreamForcedHlsMime &&
                url != null &&
                PlaybackFallback.isExtensionlessStreamUrl(url)
            ) {
                retriedContainerAsHls = true
                currentStreamForcedHlsMime = true
                _uiState.update { it.copy(isBuffering = true, error = null) }
                exoPlayer.setMediaItem(
                    MediaItem.Builder().setUri(url).setMimeType(MimeTypes.APPLICATION_M3U8).build()
                )
                exoPlayer.prepare()
                exoPlayer.playWhenReady = true
                return
            }
            val failedFormat = _uiState.value.activeFormat
            val canSwitch = target != null && PlaybackFallback.supportsFormatSwitch(target.kind, target.directUrl)
            val fallback = target?.let {
                PlaybackFallback.nextFallbackFormat(
                    failedFormat,
                    it.kind,
                    _uiState.value.triedFallbackFormat,
                    autoFallbackEnabled,
                    canSwitch
                )
            }
            if (target != null && fallback != null) {
                triggerFormatFallback(target, failedFormat, fallback)
                return
            }
            _uiState.update {
                it.copy(
                    isBuffering = false,
                    isPlaying = false,
                    error = mapPlaybackError(error, target?.kind, failedFormat, canSwitch)
                )
            }
        }
    }

    init {
        exoPlayer.addListener(playerListener)
        positionJob = scope.launch {
            while (isActive && !released) {
                val target = activeTarget
                if (target != null &&
                    target.kind != CatalogueKind.LIVE &&
                    exoPlayer.isPlaying &&
                    exoPlayer.playbackState == Player.STATE_READY
                ) {
                    _uiState.update {
                        it.copy(
                            positionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
                            durationMs = safeDurationMs().takeIf { d -> d > 0L } ?: it.durationMs
                        )
                    }
                }
                delay(500L)
            }
        }
    }

    fun currentTargetSnapshot(): PlaybackTarget? = activeTarget

    fun currentDurationMs(): Long =
        if (released) _uiState.value.durationMs
        else (safeDurationMs().takeIf { it > 0L } ?: _uiState.value.durationMs)

    fun effectivePositionMs(): Long {
        val target = activeTarget ?: return 0L
        if (target.kind == CatalogueKind.LIVE) return 0L
        return if (hasReachedReadyForTarget) {
            when {
                pendingResumePositionMs > 0L -> pendingResumePositionMs
                !released && exoPlayer.playbackState != Player.STATE_IDLE ->
                    exoPlayer.currentPosition.coerceAtLeast(0L)
                else -> _uiState.value.positionMs.coerceAtLeast(0L)
            }
        } else {
            target.startPositionMs.coerceAtLeast(0L)
        }
    }

    fun canFlushProgress(): Boolean {
        val target = activeTarget ?: return false
        if (target.kind == CatalogueKind.LIVE) return false
        return hasReachedReadyForTarget && pendingResumePositionMs == 0L && currentDurationMs() > 0L
    }

    fun showNotice(message: String) {
        if (released || message.isBlank()) return
        _uiState.update { it.copy(statusNotice = message) }
        scheduleNoticeClear()
    }

    fun play(target: PlaybackTarget, format: StreamFormat = _uiState.value.activeFormat) {
        if (released) return
        loadJob?.cancel()
        reconnectJob?.cancel()
        sustainedReadyJob?.cancel()
        sustainedReadyJob = null
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        trackSelector.parameters = trackSelector.buildUponParameters()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .build()
        activeTarget = target
        currentStreamUrl = null
        hasReachedReadyForTarget = false
        wasPausedForBackground = false
        pendingResumePositionMs = if (target.kind != CatalogueKind.LIVE) {
            target.startPositionMs.coerceAtLeast(0L)
        } else {
            0L
        }
        liveEndReconnectAttempts = 0
        currentStreamForcedHlsMime = false
        retriedContainerAsHls = false
        behindLiveWindow.reset()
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

    fun pause() {
        if (released) return
        exoPlayer.playWhenReady = false
        exoPlayer.pause()
    }

    fun stopForBackground() {
        if (released) return
        loadJob?.cancel()
        reconnectJob?.cancel()
        sustainedReadyJob?.cancel()
        sustainedReadyJob = null
        val target = activeTarget
        if (target != null && target.kind != CatalogueKind.LIVE) {
            val pos = effectivePositionMs()
            if (pos > 0L) pendingResumePositionMs = pos
        }
        wasPausedForBackground = true
        exoPlayer.playWhenReady = false
        exoPlayer.stop()
        _uiState.update { it.copy(isPlaying = false, isBuffering = false) }
    }

    fun resumeOrReplay() {
        if (released) return
        when (exoPlayer.playbackState) {
            Player.STATE_IDLE -> {
                wasPausedForBackground = false
                if (activeTarget != null) {
                    retry()
                } else {
                    exoPlayer.prepare()
                    exoPlayer.playWhenReady = true
                    exoPlayer.play()
                }
            }
            Player.STATE_ENDED -> {
                wasPausedForBackground = false
                pendingResumePositionMs = 0L
                exoPlayer.seekTo(0L)
                exoPlayer.prepare()
                exoPlayer.playWhenReady = true
                exoPlayer.play()
            }
            else -> {
                wasPausedForBackground = false
                exoPlayer.playWhenReady = true
                exoPlayer.play()
            }
        }
    }

    fun togglePlayPause() {
        if (released) return
        if (exoPlayer.isPlaying || (exoPlayer.playbackState == Player.STATE_BUFFERING && exoPlayer.playWhenReady)) {
            pause()
        } else {
            resumeOrReplay()
        }
    }

    fun seekBy(deltaMs: Long) {
        if (released) return
        seekTo(exoPlayer.currentPosition + deltaMs)
    }

    fun seekTo(positionMs: Long) {
        if (released) return
        val clamped = PlaybackFallback.clampSeekPosition(positionMs, safeDurationMs())
        exoPlayer.seekTo(clamped)
        _uiState.update { it.copy(positionMs = clamped) }
    }

    fun retry() {
        val target = activeTarget ?: return
        if (released) return
        reconnectJob?.cancel()
        sustainedReadyJob?.cancel()
        sustainedReadyJob = null
        liveEndReconnectAttempts = 0
        behindLiveWindow.reset()
        retriedContainerAsHls = false
        wasPausedForBackground = false
        if (target.kind != CatalogueKind.LIVE) {
            val pos = effectivePositionMs()
            if (pos > 0L) pendingResumePositionMs = pos
        }
        _uiState.update { it.copy(isBuffering = true, error = null, statusNotice = null) }
        loadStream(target, _uiState.value.activeFormat, preserveNotice = false)
    }

    fun switchFormat(format: StreamFormat) {
        val target = activeTarget ?: return
        if (released) return
        if (!PlaybackFallback.supportsFormatSwitch(target.kind, target.directUrl)) return
        loadJob?.cancel()
        reconnectJob?.cancel()
        sustainedReadyJob?.cancel()
        sustainedReadyJob = null
        liveEndReconnectAttempts = 0
        behindLiveWindow.reset()
        currentStreamForcedHlsMime = false
        retriedContainerAsHls = false
        wasPausedForBackground = false
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        val notice = "Switched to ${PlaybackFallback.shortFormatName(format)}"
        _uiState.update {
            it.copy(
                activeFormat = format,
                triedFallbackFormat = true,
                isBuffering = true,
                isPlaying = false,
                error = null,
                statusNotice = notice
            )
        }
        loadStream(target, format, preserveNotice = true)
    }

    fun cycleAspect() {
        if (released) return
        _uiState.update { it.copy(aspect = it.aspect.next()) }
    }

    fun selectAudioTrack(option: TrackOption) {
        if (released) return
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
        if (released) return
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
        reconnectJob?.cancel()
        sustainedReadyJob?.cancel()
        exoPlayer.removeListener(playerListener)
        exoPlayer.release()
    }

    private fun handlePlaybackEnded(durationMs: Long) {
        val target = activeTarget
        if (target?.kind == CatalogueKind.LIVE) {
            if (liveEndReconnectAttempts < liveReconnectBackoffsMs.size) {
                val delayMs = liveReconnectBackoffsMs[liveEndReconnectAttempts]
                liveEndReconnectAttempts++
                val attempt = liveEndReconnectAttempts
                val maxAttempts = liveReconnectBackoffsMs.size
                _uiState.update {
                    it.copy(
                        isBuffering = true,
                        isPlaying = false,
                        statusNotice = "Stream ended — reconnecting ($attempt/$maxAttempts)..."
                    )
                }
                reconnectJob?.cancel()
                reconnectJob = scope.launch {
                    delay(delayMs)
                    if (released || !isActive) return@launch
                    val cur = activeTarget ?: return@launch
                    if (cur.kind != CatalogueKind.LIVE) return@launch
                    loadStream(cur, _uiState.value.activeFormat, preserveNotice = true)
                }
                return
            }
            val failedFormat = _uiState.value.activeFormat
            val canSwitch = PlaybackFallback.supportsFormatSwitch(target.kind, target.directUrl)
            val fallback = PlaybackFallback.nextFallbackFormat(
                failedFormat,
                target.kind,
                _uiState.value.triedFallbackFormat,
                autoFallbackEnabled,
                canSwitch
            )
            if (fallback != null) {
                liveEndReconnectAttempts = 0
                triggerFormatFallback(target, failedFormat, fallback)
                return
            }
            _uiState.update {
                it.copy(
                    isBuffering = false,
                    isPlaying = false,
                    statusNotice = null,
                    error = PlaybackErrorInfo(
                        title = "Stream ended",
                        detail = "The live stream disconnected after ${liveReconnectBackoffsMs.size} reconnect attempts.",
                        canSwitchFormat = canSwitch,
                        fallbackFormat = if (canSwitch) failedFormat.toggled() else null
                    )
                )
            }
            return
        }
        if (target != null) {
            val resolvedDuration = durationMs.takeIf { it > 0L } ?: _uiState.value.durationMs
            val finalPos = if (resolvedDuration > 0L) resolvedDuration else exoPlayer.currentPosition.coerceAtLeast(0L)
            val canFlush = hasReachedReadyForTarget && pendingResumePositionMs == 0L && resolvedDuration > 0L
            _uiState.update {
                it.copy(
                    isBuffering = false,
                    isPlaying = false,
                    positionMs = finalPos,
                    durationMs = resolvedDuration
                )
            }
            onVodEnded(target, finalPos, if (canFlush) resolvedDuration else 0L)
        }
    }

    private fun applyPendingResumeIfNeeded(durationMs: Long): Long? {
        if (pendingResumePositionMs <= 0L || activeTarget?.kind == CatalogueKind.LIVE) return null
        val resume = pendingResumePositionMs
        pendingResumePositionMs = 0L
        if (PlaybackFallback.shouldResumePosition(resume, durationMs)) {
            val seekTarget = if (durationMs > 0L) PlaybackFallback.clampSeekPosition(resume, durationMs) else resume
            exoPlayer.seekTo(seekTarget)
            return seekTarget
        }
        return null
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
                val useHls = PlaybackFallback.isHlsUrl(url)
                currentStreamForcedHlsMime = useHls
                val builder = MediaItem.Builder().setUri(url)
                if (useHls) builder.setMimeType(MimeTypes.APPLICATION_M3U8)
                exoPlayer.setMediaItem(builder.build())
                exoPlayer.prepare()
                exoPlayer.playWhenReady = true
                if (!preserveNotice) _uiState.update { it.copy(statusNotice = null) }
            }.onFailure { err ->
                val redacted = UrlRedactor.redact(
                    err.message ?: "Unable to resolve stream."
                )
                handleLoadFailure(target, format, redacted.take(120))
            }
        }
    }

    private fun handleLoadFailure(target: PlaybackTarget, failedFormat: StreamFormat, reason: String) {
        val canSwitch = PlaybackFallback.supportsFormatSwitch(target.kind, target.directUrl)
        val fallback = PlaybackFallback.nextFallbackFormat(
            failedFormat,
            target.kind,
            _uiState.value.triedFallbackFormat,
            autoFallbackEnabled,
            canSwitch
        )
        if (fallback != null) {
            triggerFormatFallback(target, failedFormat, fallback)
            return
        }
        val redacted = UrlRedactor.redact(reason)
        val safeDetail = if (redacted.contains("://")) "Failed to load stream." else redacted.take(120)
        _uiState.update {
            it.copy(
                isBuffering = false,
                isPlaying = false,
                error = PlaybackErrorInfo(
                    title = "Stream unavailable",
                    detail = safeDetail,
                    canSwitchFormat = canSwitch,
                    fallbackFormat = if (canSwitch) failedFormat.toggled() else null
                )
            )
        }
    }

    private fun triggerFormatFallback(target: PlaybackTarget, failed: StreamFormat, fallback: StreamFormat) {
        retriedContainerAsHls = false
        currentStreamForcedHlsMime = false
        val notice = "Stream failed on ${PlaybackFallback.shortFormatName(failed)} — retrying ${PlaybackFallback.shortFormatName(fallback)}..."
        _uiState.update {
            it.copy(
                activeFormat = fallback,
                triedFallbackFormat = true,
                isBuffering = true,
                error = null,
                statusNotice = notice
            )
        }
        loadStream(target, fallback, preserveNotice = true)
    }

    private fun refreshTracks(tracks: Tracks) {
        val audio = extractTrackOptions(tracks, C.TRACK_TYPE_AUDIO, "Audio")
        val rawSubs = extractTrackOptions(tracks, C.TRACK_TYPE_TEXT, "Subtitle")
        val subtitleTracks = if (rawSubs.isEmpty()) {
            emptyList()
        } else {
            val textDisabled = trackSelector.parameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
            val off = TrackOption(
                id = "sub:off",
                label = "Off",
                selected = textDisabled || rawSubs.none { it.selected },
                isDisabledOption = true
            )
            listOf(off) + rawSubs
        }
        _uiState.update { it.copy(audioTracks = audio, subtitleTracks = subtitleTracks) }
    }

    private fun scheduleSustainedReadyReset() {
        sustainedReadyJob?.cancel()
        sustainedReadyJob = scope.launch {
            delay(SUSTAINED_READY_RESET_MS)
            if (!released && isActive && exoPlayer.playbackState == Player.STATE_READY) {
                behindLiveWindow.reset()
                liveEndReconnectAttempts = 0
            }
        }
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

    private companion object {
        const val SUSTAINED_READY_RESET_MS: Long = 15_000L
    }
}

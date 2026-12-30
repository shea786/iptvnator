package org.iptvnator.androidtv.player

import org.iptvnator.androidtv.core.model.StreamFormat
import org.iptvnator.androidtv.core.model.VideoAspect

data class TrackOption(
    val id: String,
    val label: String,
    val language: String = "",
    val selected: Boolean = false,
    val groupIndex: Int = -1,
    val trackIndex: Int = -1,
    val isDisabledOption: Boolean = false
)

data class PlaybackErrorInfo(
    val title: String,
    val detail: String,
    val canSwitchFormat: Boolean = false,
    val fallbackFormat: StreamFormat? = null
)

data class PlayerUiState(
    val isBuffering: Boolean = true,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val activeFormat: StreamFormat = StreamFormat.HLS,
    val aspect: VideoAspect = VideoAspect.FIT,
    val triedFallbackFormat: Boolean = false,
    val audioTracks: List<TrackOption> = emptyList(),
    val subtitleTracks: List<TrackOption> = emptyList(),
    val error: PlaybackErrorInfo? = null,
    val statusNotice: String? = null
)

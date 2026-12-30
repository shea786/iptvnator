package org.iptvnator.androidtv.player

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.PlaybackTarget

internal fun computeSeekStepMs(repeatCount: Int): Long = when {
    repeatCount < 4 -> 10_000L
    repeatCount < 10 -> 20_000L
    else -> 30_000L
}

@Composable
fun PlayerOsd(
    target: PlaybackTarget,
    uiState: PlayerUiState,
    currentChannelIndex: Int,
    canSwitchChannels: Boolean,
    isFavorite: Boolean,
    onTogglePlayPause: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onPrevChannel: () -> Unit,
    onNextChannel: () -> Unit,
    onToggleFormat: () -> Unit,
    onOpenAudioTracks: () -> Unit,
    onOpenSubtitleTracks: () -> Unit,
    onCycleAspect: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenInVlc: () -> Unit,
    onUserInteraction: () -> Unit,
    modifier: Modifier = Modifier,
    onSeekTo: (Long) -> Unit = { pos -> onSeekBy(pos - uiState.positionMs) }
) {
    val playPauseFocus = remember { FocusRequester() }
    val isLive = target.kind == CatalogueKind.LIVE
    val canSwitchFormat = PlaybackFallback.supportsFormatSwitch(target.kind, target.directUrl)

    LaunchedEffect(Unit) {
        withFrameNanos { }
        withFrameNanos { }
        runCatching { playPauseFocus.requestFocus() }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(PlayerPalette.ScrimTop, Color.Transparent)))
                .padding(horizontal = 36.dp, vertical = 28.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (isLive) {
                    StatusBadge("LIVE", PlayerPalette.LiveBadge)
                    if (currentChannelIndex >= 0) {
                        Text(
                            text = "#${currentChannelIndex + 1}",
                            color = PlayerPalette.Accent,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Text(
                    text = target.title,
                    color = PlayerPalette.TextPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                StatusBadge(
                    text = if (canSwitchFormat) PlaybackFallback.shortFormatName(uiState.activeFormat) else uiState.aspect.label,
                    background = Color(0xCC334155)
                )
                if (uiState.isBuffering) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = PlayerPalette.Accent,
                        strokeWidth = 2.dp
                    )
                }
            }
            uiState.statusNotice?.let { notice ->
                Spacer(modifier = Modifier.height(10.dp))
                StatusBadge(text = notice, background = Color(0xE60C4A6E))
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, PlayerPalette.ScrimBottom)))
                .padding(horizontal = 36.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!isLive) {
                OsdSeekBar(
                    positionMs = uiState.positionMs,
                    durationMs = uiState.durationMs,
                    onSeekTo = onSeekTo,
                    onTogglePlayPause = { onUserInteraction(); onTogglePlayPause() },
                    onUserInteraction = onUserInteraction
                )
            }
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isLive) {
                    item { OsdActionButton("Prev Ch", Icons.Rounded.SkipPrevious, { onUserInteraction(); onPrevChannel() }, enabled = canSwitchChannels) }
                } else {
                    item { OsdActionButton("-10s", Icons.Rounded.Replay10, { onUserInteraction(); onSeekBy(-10_000L) }) }
                }
                item {
                    OsdActionButton(
                        label = if (uiState.isPlaying) "Pause" else "Play",
                        icon = if (uiState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        onClick = { onUserInteraction(); onTogglePlayPause() },
                        modifier = Modifier.focusRequester(playPauseFocus),
                        isAccent = true
                    )
                }
                if (isLive) {
                    item { OsdActionButton("Next Ch", Icons.Rounded.SkipNext, { onUserInteraction(); onNextChannel() }, enabled = canSwitchChannels) }
                    if (canSwitchFormat) {
                        item { OsdActionButton(if (uiState.activeFormat.apiValue == "m3u8") "HLS" else "TS", Icons.Rounded.SwapHoriz, { onUserInteraction(); onToggleFormat() }) }
                    }
                } else {
                    item { OsdActionButton("+10s", Icons.Rounded.Forward10, { onUserInteraction(); onSeekBy(10_000L) }) }
                }
                item { OsdActionButton("Audio", Icons.Rounded.Audiotrack, { onUserInteraction(); onOpenAudioTracks() }) }
                item { OsdActionButton("Subtitles", Icons.Rounded.ClosedCaption, { onUserInteraction(); onOpenSubtitleTracks() }) }
                item { OsdActionButton(uiState.aspect.label, Icons.Rounded.AspectRatio, { onUserInteraction(); onCycleAspect() }) }
                item {
                    OsdActionButton(
                        label = if (isFavorite) "Saved" else "Favorite",
                        icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        onClick = { onUserInteraction(); onToggleFavorite() },
                        iconTint = if (isFavorite) PlayerPalette.Favorite else PlayerPalette.TextPrimary
                    )
                }
                item { OsdActionButton("VLC", Icons.AutoMirrored.Rounded.OpenInNew, { onUserInteraction(); onOpenInVlc() }) }
            }
        }
    }
}

@Composable
private fun OsdSeekBar(
    positionMs: Long,
    durationMs: Long,
    onSeekTo: (Long) -> Unit,
    onTogglePlayPause: () -> Unit,
    onUserInteraction: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableStateOf<Long?>(null) }
    var scrubTick by remember { mutableIntStateOf(0) }
    val currentOnSeekTo by rememberUpdatedState(onSeekTo)
    val currentDurationMs by rememberUpdatedState(durationMs)

    LaunchedEffect(scrubPositionMs, scrubTick) {
        val pending = scrubPositionMs ?: return@LaunchedEffect
        delay(250L)
        currentOnSeekTo(pending)
        scrubPositionMs = null
    }

    val displayedPositionMs = scrubPositionMs ?: positionMs
    val fraction = if (durationMs > 0L) (displayedPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    val commitPendingSeek = {
        val pending = scrubPositionMs
        if (pending != null) {
            scrubPositionMs = null
            currentOnSeekTo(pending)
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(PlaybackFallback.formatDurationMs(displayedPositionMs), color = PlayerPalette.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Box(
            modifier = Modifier
                .weight(1f)
                .height(if (focused) 14.dp else 8.dp)
                .clip(CircleShape)
                .background(Color(0x66FFFFFF))
                .border(if (focused) 2.dp else 0.dp, if (focused) PlayerPalette.FocusRing else Color.Transparent, CircleShape)
                .onFocusChanged { state ->
                    val wasFocused = focused
                    focused = state.isFocused
                    if (wasFocused && !state.isFocused) {
                        commitPendingSeek()
                    }
                }
                .onPreviewKeyEvent { event ->
                    val keyCode = event.nativeKeyEvent.keyCode
                    if (event.type == KeyEventType.KeyUp) {
                        return@onPreviewKeyEvent when (keyCode) {
                            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                commitPendingSeek()
                                true
                            }
                            else -> false
                        }
                    }
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val repeatCount = event.nativeKeyEvent.repeatCount
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            val step = computeSeekStepMs(repeatCount)
                            val delta = if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -step else step
                            val base = scrubPositionMs ?: positionMs
                            scrubPositionMs = PlaybackFallback.clampSeekPosition(base + delta, currentDurationMs)
                            scrubTick++
                            onUserInteraction()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER,
                        KeyEvent.KEYCODE_ENTER,
                        KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            if (repeatCount > 0) return@onPreviewKeyEvent true
                            commitPendingSeek()
                            onTogglePlayPause()
                            true
                        }
                        else -> false
                    }
                }
                .focusable()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction)
                    .background(if (focused) PlayerPalette.Accent else Color.White)
            )
        }
        Text(
            text = if (durationMs > 0L) PlaybackFallback.formatDurationMs(durationMs) else "--:--",
            color = PlayerPalette.TextSecondary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

package org.iptvnator.androidtv.player

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.PlaybackTarget
import org.iptvnator.androidtv.core.model.StreamFormat
import org.iptvnator.androidtv.core.model.VideoAspect

private enum class TrackDialogType { AUDIO, SUBTITLES }

private val DefaultOpenInVlc: (String, String, Long) -> Unit = { _, _, _ -> }

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    target: PlaybackTarget,
    channelList: List<CatalogueItem> = emptyList(),
    currentChannelIndex: Int = -1,
    streamUrlProvider: suspend (PlaybackTarget, StreamFormat) -> Result<String>,
    onChannelSwitch: (CatalogueItem, Int) -> Unit = { _, _ -> },
    onProgressUpdate: (PlaybackTarget, Long, Long) -> Unit = { _, _, _ -> },
    onToggleFavorite: (CatalogueItem) -> Unit = {},
    isFavorite: Boolean = false,
    initialAspect: VideoAspect = VideoAspect.FIT,
    initialFormat: StreamFormat = StreamFormat.HLS,
    autoFallbackFormat: Boolean = true,
    onOpenInVlc: (url: String, title: String, positionMs: Long) -> Unit = DefaultOpenInVlc,
    onExit: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val currentTarget by rememberUpdatedState(target)
    val currentUrlProvider by rememberUpdatedState(streamUrlProvider)
    val currentOnProgress by rememberUpdatedState(onProgressUpdate)
    val currentOnChannelSwitch by rememberUpdatedState(onChannelSwitch)
    val currentOnOpenInVlc by rememberUpdatedState(onOpenInVlc)
    val currentOnExit by rememberUpdatedState(onExit)
    val useBuiltInVlc = onOpenInVlc === DefaultOpenInVlc

    val controller = remember(context) {
        PlaybackController(
            context, scope, { t, f -> currentUrlProvider(t, f) },
            initialAspect, initialFormat, autoFallbackFormat
        )
    }
    SideEffect { controller.autoFallbackEnabled = autoFallbackFormat }

    val uiState by controller.uiState.collectAsState()
    val rootFocus = remember { FocusRequester() }
    var showOsd by remember { mutableStateOf(true) }
    var interactionTick by remember { mutableIntStateOf(0) }
    var activeTrackDialog by remember { mutableStateOf<TrackDialogType?>(null) }
    var showChannelDrawer by remember { mutableStateOf(false) }
    var showZapBanner by remember { mutableStateOf(false) }
    var zapTick by remember { mutableIntStateOf(0) }

    val isLive = target.kind == CatalogueKind.LIVE
    val hasOverlay = activeTrackDialog != null || showChannelDrawer || uiState.error != null

    val flushProgress = remember(controller) {
        {
            val state = controller.uiState.value
            if (currentTarget.kind != CatalogueKind.LIVE && state.durationMs > 0L) {
                currentOnProgress(currentTarget, state.positionMs, state.durationMs)
            }
        }
    }
    val openInVlcAction = remember(controller, context, scope, useBuiltInVlc) {
        {
            controller.exoPlayer.pause()
            scope.launch {
                val url = controller.currentStreamUrl?.takeIf { it.isNotBlank() }
                    ?: currentTarget.directUrl.takeIf { it.isNotBlank() }
                    ?: runCatching { currentUrlProvider(currentTarget, controller.uiState.value.activeFormat).getOrNull() }
                        .getOrNull()?.takeIf { it.isNotBlank() }
                if (url != null) {
                    val pos = if (currentTarget.kind == CatalogueKind.LIVE) 0L else controller.uiState.value.positionMs
                    if (useBuiltInVlc) ExternalVlcLauncher.launch(context, url, currentTarget.title, pos)
                    else currentOnOpenInVlc(url, currentTarget.title, pos)
                }
            }
            Unit
        }
    }
    val zapChannel = remember(channelList, currentChannelIndex, isLive) {
        { delta: Int ->
            if (isLive && channelList.size > 1) {
                val base = if (currentChannelIndex in channelList.indices) currentChannelIndex
                else channelList.indexOfFirst { it.id == currentTarget.itemId }.coerceAtLeast(0)
                val nextIndex = (base + delta + channelList.size) % channelList.size
                currentOnChannelSwitch(channelList[nextIndex], nextIndex)
                showZapBanner = true; zapTick++
            }
        }
    }
    val handleBack = {
        when {
            activeTrackDialog != null -> { activeTrackDialog = null; interactionTick++ }
            showChannelDrawer -> { showChannelDrawer = false; interactionTick++ }
            showOsd && uiState.error == null -> showOsd = false
            else -> { flushProgress(); currentOnExit() }
        }
    }

    LaunchedEffect(target) { controller.play(target, controller.uiState.value.activeFormat); interactionTick++ }
    LaunchedEffect(showOsd, uiState.isPlaying, hasOverlay, interactionTick) {
        if (showOsd && uiState.isPlaying && !hasOverlay) { delay(6_000L); showOsd = false }
    }
    LaunchedEffect(showZapBanner, zapTick) {
        if (showZapBanner) { delay(3_000L); showZapBanner = false }
    }
    LaunchedEffect(showOsd, hasOverlay) {
        if (!showOsd && !hasOverlay) {
            withFrameNanos { }
            withFrameNanos { }
            runCatching { rootFocus.requestFocus() }
        }
    }
    LaunchedEffect(target.kind, uiState.isPlaying) {
        if (target.kind != CatalogueKind.LIVE) {
            while (true) {
                delay(15_000L)
                val state = controller.uiState.value
                if (state.isPlaying && state.durationMs > 0L) currentOnProgress(currentTarget, state.positionMs, state.durationMs)
            }
        }
    }
    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) { flushProgress(); controller.exoPlayer.pause() }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer); flushProgress(); controller.release() }
    }
    BackHandler(enabled = true) { handleBack() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { event ->
                val keyCode = event.nativeKeyEvent.keyCode
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                interactionTick++
                handleRemoteKey(
                    keyCode = keyCode, isLive = isLive, showOsd = showOsd, hasOverlay = hasOverlay,
                    hasChannels = channelList.isNotEmpty(), canZap = channelList.size > 1,
                    controller = controller,
                    onSetShowOsd = { showOsd = it },
                    onOpenDrawer = { showChannelDrawer = true },
                    onZap = zapChannel
                )
            }
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = controller.exoPlayer; useController = false
                    keepScreenOn = true; isFocusable = false; resizeMode = uiState.aspect.toResizeMode()
                }
            },
            update = { view ->
                view.player = controller.exoPlayer; view.keepScreenOn = true
                view.resizeMode = uiState.aspect.toResizeMode()
            },
            modifier = Modifier.fillMaxSize()
        )
        if (!showOsd && !hasOverlay) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .focusRequester(rootFocus)
                    .focusable()
            )
        }
        if (uiState.isBuffering && !showOsd && uiState.error == null) {
            CircularProgressIndicator(color = PlayerPalette.Accent, modifier = Modifier.align(Alignment.Center).size(48.dp))
        }
        if (showZapBanner && !showOsd && !hasOverlay && isLive) {
            ChannelZapBanner(
                channelNumber = if (currentChannelIndex >= 0) currentChannelIndex + 1 else 0,
                title = target.title, format = uiState.activeFormat,
                modifier = Modifier.align(Alignment.TopStart).padding(36.dp)
            )
        }
        if (showOsd && !hasOverlay) {
            PlayerOsd(
                target = target, uiState = uiState, currentChannelIndex = currentChannelIndex,
                canSwitchChannels = isLive && channelList.size > 1, isFavorite = isFavorite,
                onTogglePlayPause = controller::togglePlayPause, onSeekBy = controller::seekBy,
                onPrevChannel = { zapChannel(-1) }, onNextChannel = { zapChannel(1) },
                onToggleFormat = { controller.switchFormat(uiState.activeFormat.toggled()) },
                onOpenAudioTracks = { activeTrackDialog = TrackDialogType.AUDIO },
                onOpenSubtitleTracks = { activeTrackDialog = TrackDialogType.SUBTITLES },
                onCycleAspect = controller::cycleAspect,
                onToggleFavorite = {
                    val item = channelList.getOrNull(currentChannelIndex) ?: CatalogueItem(
                        target.itemId, target.title, target.kind,
                        imageUrl = target.imageUrl, containerExtension = target.containerExtension, directUrl = target.directUrl
                    )
                    onToggleFavorite(item)
                },
                onOpenInVlc = openInVlcAction, onUserInteraction = { interactionTick++ }
            )
        }
        if (showChannelDrawer && isLive) {
            LiveChannelDrawer(
                channels = channelList, currentIndex = currentChannelIndex,
                onSelect = { item, index -> showChannelDrawer = false; onChannelSwitch(item, index); showZapBanner = true; zapTick++ },
                onDismiss = { showChannelDrawer = false }
            )
        }
        activeTrackDialog?.let { type ->
            TrackSelectionDialog(
                title = if (type == TrackDialogType.AUDIO) "Audio Track" else "Subtitles",
                tracks = if (type == TrackDialogType.AUDIO) uiState.audioTracks else uiState.subtitleTracks,
                onSelect = { opt ->
                    if (type == TrackDialogType.AUDIO) controller.selectAudioTrack(opt) else controller.selectSubtitleTrack(opt)
                    activeTrackDialog = null; interactionTick++
                },
                onDismiss = { activeTrackDialog = null; interactionTick++ }
            )
        }
        uiState.error?.let { err ->
            PlaybackErrorOverlay(
                error = err, onRetry = controller::retry,
                onSwitchFormat = { err.fallbackFormat?.let(controller::switchFormat) },
                onOpenInVlc = openInVlcAction, onBack = { flushProgress(); currentOnExit() }
            )
        }
    }
}

private fun handleRemoteKey(
    keyCode: Int, isLive: Boolean, showOsd: Boolean, hasOverlay: Boolean,
    hasChannels: Boolean, canZap: Boolean, controller: PlaybackController,
    onSetShowOsd: (Boolean) -> Unit, onOpenDrawer: () -> Unit, onZap: (Int) -> Unit
): Boolean = when (keyCode) {
    KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> { if (!hasOverlay) onSetShowOsd(!showOsd); true }
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { controller.togglePlayPause(); onSetShowOsd(true); true }
    KeyEvent.KEYCODE_MEDIA_PLAY -> { controller.exoPlayer.play(); onSetShowOsd(true); true }
    KeyEvent.KEYCODE_MEDIA_PAUSE -> { controller.exoPlayer.pause(); onSetShowOsd(true); true }
    KeyEvent.KEYCODE_MEDIA_REWIND -> { if (!isLive) { controller.seekBy(-10_000L); onSetShowOsd(true) }; true }
    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (!isLive) { controller.seekBy(10_000L); onSetShowOsd(true) }; true }
    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
        if (!showOsd && !hasOverlay) { onSetShowOsd(true); if (!isLive) controller.togglePlayPause(); true } else false
    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT ->
        if (!showOsd && !hasOverlay) {
            if (isLive) { if (hasChannels) onOpenDrawer() else onSetShowOsd(true) }
            else { onSetShowOsd(true); controller.seekBy(if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -10_000L else 10_000L) }
            true
        } else false
    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_DOWN ->
        if (!showOsd && !hasOverlay && isLive && canZap) { onZap(-1); true } else false
    KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_UP ->
        if (!showOsd && !hasOverlay && isLive && canZap) { onZap(1); true } else false
    else -> false
}

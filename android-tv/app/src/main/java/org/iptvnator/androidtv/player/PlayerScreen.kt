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

    val rootFocus = remember { FocusRequester() }
    var showOsd by remember { mutableStateOf(true) }
    var interactionTick by remember { mutableIntStateOf(0) }
    var activeTrackDialog by remember { mutableStateOf<TrackDialogType?>(null) }
    var showChannelDrawer by remember { mutableStateOf(false) }
    var showZapBanner by remember { mutableStateOf(false) }
    var zapTick by remember { mutableIntStateOf(0) }
    var pendingZapIndex by remember { mutableStateOf<Int?>(null) }
    var zapCommitTick by remember { mutableIntStateOf(0) }
    var suppressNextSelectKeyUp by remember { mutableStateOf(false) }

    val controller = remember(context) {
        PlaybackController(
            context = context,
            scope = scope,
            streamUrlProvider = { t, f -> currentUrlProvider(t, f) },
            initialAspect = initialAspect,
            initialFormat = initialFormat,
            autoFallbackEnabled = autoFallbackFormat,
            onVodEnded = { endedTarget, pos, flushDuration ->
                if (flushDuration > 0L) {
                    currentOnProgress(endedTarget, pos, flushDuration)
                }
                showOsd = true
                interactionTick++
            }
        )
    }
    SideEffect { controller.autoFallbackEnabled = autoFallbackFormat }

    val uiState by controller.uiState.collectAsState()

    val isLive = target.kind == CatalogueKind.LIVE
    val hasOverlay = activeTrackDialog != null || showChannelDrawer || uiState.error != null
    val currentHasOverlay by rememberUpdatedState(hasOverlay)
    val displayedChannelIndex = pendingZapIndex?.takeIf { it in channelList.indices } ?: currentChannelIndex
    val displayedTitle = pendingZapIndex?.let { channelList.getOrNull(it)?.name } ?: target.title

    val flushProgress = remember(controller) {
        {
            val snapshot = controller.currentTargetSnapshot()
            if (snapshot != null && controller.canFlushProgress()) {
                val dur = controller.currentDurationMs()
                if (dur > 0L) {
                    currentOnProgress(snapshot, controller.effectivePositionMs(), dur)
                }
            }
        }
    }
    val openInVlcAction = remember(controller, context, scope, useBuiltInVlc) {
        {
            val targetSnapshot = controller.currentTargetSnapshot() ?: currentTarget
            val pos = if (targetSnapshot.kind == CatalogueKind.LIVE) 0L else controller.effectivePositionMs()
            val cachedUrl = controller.currentStreamUrl?.takeIf { it.isNotBlank() }
            val formatSnapshot = controller.uiState.value.activeFormat
            flushProgress()
            controller.stopForBackground()
            scope.launch {
                val url = cachedUrl
                    ?: targetSnapshot.directUrl.takeIf { it.isNotBlank() }
                    ?: runCatching { currentUrlProvider(targetSnapshot, formatSnapshot).getOrNull() }
                        .getOrNull()?.takeIf { it.isNotBlank() }
                if (url != null) {
                    if (useBuiltInVlc) {
                        if (!ExternalVlcLauncher.launch(context, url, targetSnapshot.title, pos)) {
                            controller.showNotice("External VLC app is unavailable.")
                        }
                    } else {
                        currentOnOpenInVlc(url, targetSnapshot.title, pos)
                    }
                } else {
                    controller.showNotice("Unable to resolve stream URL for VLC.")
                }
            }
            Unit
        }
    }
    val zapChannel = remember(channelList, currentChannelIndex, isLive) {
        { delta: Int ->
            if (isLive && channelList.size > 1) {
                val base = pendingZapIndex?.takeIf { it in channelList.indices }
                    ?: if (currentChannelIndex in channelList.indices) currentChannelIndex
                    else channelList.indexOfFirst { it.id == currentTarget.itemId }.coerceAtLeast(0)
                val nextIndex = (base + delta + channelList.size) % channelList.size
                pendingZapIndex = nextIndex
                showZapBanner = true
                zapTick++
                zapCommitTick++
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

    LaunchedEffect(target) {
        flushProgress()
        controller.play(target, controller.uiState.value.activeFormat)
        interactionTick++
    }
    LaunchedEffect(uiState.error) {
        if (uiState.error != null) {
            activeTrackDialog = null
            showChannelDrawer = false
        }
    }
    LaunchedEffect(channelList) {
        if (pendingZapIndex != null && pendingZapIndex !in channelList.indices) {
            pendingZapIndex = null
        }
    }
    LaunchedEffect(zapCommitTick) {
        if (zapCommitTick == 0) return@LaunchedEffect
        delay(200L)
        val committed = pendingZapIndex ?: return@LaunchedEffect
        pendingZapIndex = null
        if (committed in channelList.indices) {
            currentOnChannelSwitch(channelList[committed], committed)
        }
    }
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
        if (target.kind != CatalogueKind.LIVE && uiState.isPlaying) {
            while (true) {
                delay(15_000L)
                if (controller.uiState.value.isPlaying) {
                    flushProgress()
                }
            }
        }
    }
    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    flushProgress()
                    controller.pause()
                }
                Lifecycle.Event.ON_STOP -> {
                    flushProgress()
                    controller.stopForBackground()
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (!controller.uiState.value.isPlaying && !currentHasOverlay) {
                        showOsd = true
                        interactionTick++
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(controller) {
        onDispose {
            flushProgress()
            controller.release()
        }
    }
    BackHandler(enabled = true) { handleBack() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { event ->
                val keyCode = event.nativeKeyEvent.keyCode
                if (event.type == KeyEventType.KeyUp) {
                    if (suppressNextSelectKeyUp && isSelectKey(keyCode)) {
                        suppressNextSelectKeyUp = false
                        return@onPreviewKeyEvent true
                    }
                    return@onPreviewKeyEvent false
                }
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val repeatCount = event.nativeKeyEvent.repeatCount
                if (!isSelectKey(keyCode) && repeatCount == 0) {
                    suppressNextSelectKeyUp = false
                }
                val revealingOnSelect = !showOsd && !hasOverlay && isSelectKey(keyCode) && repeatCount == 0
                interactionTick++
                val consumed = handleRemoteKey(
                    keyCode = keyCode,
                    repeatCount = repeatCount,
                    isLive = isLive,
                    showOsd = showOsd,
                    hasOverlay = hasOverlay,
                    hasError = uiState.error != null,
                    hasChannels = channelList.isNotEmpty(),
                    canZap = channelList.size > 1,
                    onTogglePlayPause = controller::togglePlayPause,
                    onResumeOrReplay = controller::resumeOrReplay,
                    onPause = controller::pause,
                    onSeekBy = controller::seekBy,
                    onSetShowOsd = { showOsd = it },
                    onOpenDrawer = { showChannelDrawer = true },
                    onZap = zapChannel
                )
                if (consumed && revealingOnSelect) {
                    suppressNextSelectKeyUp = true
                }
                consumed
            }
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = controller.exoPlayer
                    useController = false
                    keepScreenOn = (uiState.isPlaying || uiState.isBuffering) && uiState.error == null
                    isFocusable = false
                    resizeMode = uiState.aspect.toResizeMode()
                }
            },
            update = { view ->
                view.player = controller.exoPlayer
                view.keepScreenOn = (uiState.isPlaying || uiState.isBuffering) && uiState.error == null
                view.resizeMode = uiState.aspect.toResizeMode()
            },
            onRelease = { view ->
                view.keepScreenOn = false
                view.player = null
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
        uiState.statusNotice?.takeIf { !showOsd || hasOverlay }?.let { notice ->
            StatusBadge(
                text = notice,
                background = Color(0xE60C4A6E),
                modifier = Modifier.align(Alignment.TopEnd).padding(36.dp)
            )
        }
        if (showZapBanner && !showOsd && !hasOverlay && isLive) {
            ChannelZapBanner(
                channelNumber = if (displayedChannelIndex >= 0) displayedChannelIndex + 1 else 0,
                title = displayedTitle, format = uiState.activeFormat,
                modifier = Modifier.align(Alignment.TopStart).padding(36.dp)
            )
        }
        if (showOsd && !hasOverlay) {
            val osdTarget = if (displayedTitle == target.title) target else target.copy(title = displayedTitle)
            PlayerOsd(
                target = osdTarget, uiState = uiState, currentChannelIndex = displayedChannelIndex,
                canSwitchChannels = isLive && channelList.size > 1, isFavorite = isFavorite,
                onTogglePlayPause = controller::togglePlayPause, onSeekBy = controller::seekBy,
                onSeekTo = controller::seekTo,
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
        if (showChannelDrawer && isLive && uiState.error == null) {
            LiveChannelDrawer(
                channels = channelList, currentIndex = currentChannelIndex,
                onSelect = { item, index ->
                    pendingZapIndex = null
                    showChannelDrawer = false
                    onChannelSwitch(item, index)
                    showZapBanner = true
                    zapTick++
                },
                onDismiss = { showChannelDrawer = false }
            )
        }
        if (uiState.error == null) {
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

private fun isSelectKey(keyCode: Int): Boolean =
    keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
        keyCode == KeyEvent.KEYCODE_ENTER ||
        keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER

internal fun handleRemoteKey(
    keyCode: Int,
    repeatCount: Int = 0,
    isLive: Boolean,
    showOsd: Boolean,
    hasOverlay: Boolean,
    hasError: Boolean,
    hasChannels: Boolean,
    canZap: Boolean,
    onTogglePlayPause: () -> Unit,
    onResumeOrReplay: () -> Unit,
    onPause: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSetShowOsd: (Boolean) -> Unit,
    onOpenDrawer: () -> Unit,
    onZap: (Int) -> Unit
): Boolean = when (keyCode) {
    KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> {
        if (repeatCount > 0) true
        else {
            if (!hasOverlay) onSetShowOsd(!showOsd)
            true
        }
    }
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
        if (repeatCount > 0 || hasError) true
        else {
            onTogglePlayPause()
            if (!hasOverlay) onSetShowOsd(true)
            true
        }
    }
    KeyEvent.KEYCODE_MEDIA_PLAY -> {
        if (hasError) true
        else {
            if (repeatCount == 0) onResumeOrReplay()
            if (!hasOverlay) onSetShowOsd(true)
            true
        }
    }
    KeyEvent.KEYCODE_MEDIA_PAUSE -> {
        if (hasError) true
        else {
            if (repeatCount == 0) onPause()
            if (!hasOverlay) onSetShowOsd(true)
            true
        }
    }
    KeyEvent.KEYCODE_MEDIA_REWIND -> {
        if (hasError) true
        else {
            if (!isLive) {
                onSeekBy(-10_000L)
                if (!hasOverlay) onSetShowOsd(true)
            }
            true
        }
    }
    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
        if (hasError) true
        else {
            if (!isLive) {
                onSeekBy(10_000L)
                if (!hasOverlay) onSetShowOsd(true)
            }
            true
        }
    }
    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
        if (repeatCount > 0) true
        else if (!showOsd && !hasOverlay) {
            onSetShowOsd(true)
            if (!isLive) onTogglePlayPause()
            true
        } else {
            false
        }
    }
    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT ->
        if (!showOsd && !hasOverlay) {
            if (isLive) {
                if (hasChannels) onOpenDrawer() else onSetShowOsd(true)
            } else {
                onSetShowOsd(true)
                onSeekBy(if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -10_000L else 10_000L)
            }
            true
        } else false
    KeyEvent.KEYCODE_DPAD_UP ->
        if (!showOsd && !hasOverlay && isLive && canZap) { onZap(-1); true } else false
    KeyEvent.KEYCODE_DPAD_DOWN ->
        if (!showOsd && !hasOverlay && isLive && canZap) { onZap(1); true } else false
    KeyEvent.KEYCODE_CHANNEL_DOWN ->
        if (!hasOverlay && isLive && canZap) { onZap(-1); true } else false
    KeyEvent.KEYCODE_CHANNEL_UP ->
        if (!hasOverlay && isLive && canZap) { onZap(1); true } else false
    else -> false
}

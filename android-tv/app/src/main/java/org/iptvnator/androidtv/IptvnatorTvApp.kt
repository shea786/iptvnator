package org.iptvnator.androidtv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Text
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.iptvnator.androidtv.core.model.AppSettings
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.ConnectionState
import org.iptvnator.androidtv.core.model.PlaybackTarget
import org.iptvnator.androidtv.core.model.PlayerBackend
import org.iptvnator.androidtv.core.storage.LibraryRepository
import org.iptvnator.androidtv.player.PlayerScreen
import org.iptvnator.androidtv.ui.components.TvLoadingIndicator
import org.iptvnator.androidtv.ui.components.redactErrorMessage
import org.iptvnator.androidtv.ui.components.redactUrlForUi
import org.iptvnator.androidtv.ui.components.toPlaybackTarget
import org.iptvnator.androidtv.ui.navigation.TvDestination
import org.iptvnator.androidtv.ui.navigation.TvShell
import org.iptvnator.androidtv.ui.screens.CatalogGridScreen
import org.iptvnator.androidtv.ui.screens.DetailScreen
import org.iptvnator.androidtv.ui.screens.FavoritesScreen
import org.iptvnator.androidtv.ui.screens.HomeScreen
import org.iptvnator.androidtv.ui.screens.LiveTvScreen
import org.iptvnator.androidtv.ui.screens.SearchScreen
import org.iptvnator.androidtv.ui.screens.SettingsScreen
import org.iptvnator.androidtv.ui.screens.SetupScreen
import org.iptvnator.androidtv.ui.state.TvAppViewModel
import org.iptvnator.androidtv.ui.theme.IptvnatorTvTheme
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

private const val EXIT_NOTICE = "Press Back again to exit"
private const val EXIT_ARM_TIMEOUT_MS = 2500L

@Composable
fun IptvnatorTvApp(
    repository: LibraryRepository,
    onOpenInVlc: (url: String, title: String, positionMs: Long) -> Boolean,
    appVersion: String = "0.1.0",
    viewModel: TvAppViewModel = viewModel()
) {
    val scope = rememberCoroutineScope()
    val settingsOrNull by repository.settingsFlow.collectAsState(initial = null)
    val hydrated = settingsOrNull != null
    val settings = settingsOrNull ?: AppSettings()
    val connectionState by repository.connectionStateFlow.collectAsState()
    val sources by repository.sourcesFlow.collectAsState()
    val profiles by repository.profilesFlow.collectAsState()
    val favorites by repository.favoritesFlow.collectAsState()
    val history by repository.historyFlow.collectAsState()
    val progressMap by repository.progressMapFlow.collectAsState()
    val navState by viewModel.navState.collectAsState()

    var noticeMessage by remember { mutableStateOf<String?>(null) }
    var connectJob by remember { mutableStateOf<Job?>(null) }
    var connectSeq by remember { mutableIntStateOf(0) }
    var connectInProgress by remember { mutableStateOf(false) }
    var launchingPlayback by remember { mutableStateOf(false) }
    var isRailFocused by remember { mutableStateOf(false) }
    var exitArmed by remember { mutableStateOf(false) }
    val railFocus = remember { FocusRequester() }

    fun startConnect(
        serverUrl: String,
        accessToken: String,
        showFeedback: Boolean,
        suppressErrorToast: Boolean = false
    ) {
        val previousJob = connectJob
        val mySeq = ++connectSeq
        connectInProgress = true
        connectJob = scope.launch {
            try {
                previousJob?.cancelAndJoin()
                repository.connect(serverUrl, accessToken)
                    .onSuccess { inst ->
                        if (connectSeq == mySeq) {
                            val resolvedSourceId = repository.currentSettings().activeSourceId
                            if (resolvedSourceId.isNotBlank()) {
                                viewModel.setLastSyncedKey("${inst.instanceId}:$resolvedSourceId")
                            }
                            if (showFeedback) {
                                noticeMessage = "Connected to server."
                            }
                        }
                    }
                    .onFailure { err ->
                        if (connectSeq == mySeq && showFeedback && !suppressErrorToast) {
                            noticeMessage = redactErrorMessage(err.message)
                        }
                    }
            } finally {
                if (connectSeq == mySeq) {
                    connectInProgress = false
                    connectJob = null
                }
            }
        }
    }

    LaunchedEffect(hydrated) {
        val initial = settingsOrNull ?: return@LaunchedEffect
        if (initial.serverUrl.isNotBlank() && !viewModel.attemptedAutoConnect) {
            viewModel.markAutoConnectAttempted()
            startConnect(
                serverUrl = initial.serverUrl,
                accessToken = initial.accessToken,
                showFeedback = false,
                suppressErrorToast = true
            )
        }
    }
    LaunchedEffect(noticeMessage) {
        val msg = noticeMessage ?: return@LaunchedEffect
        delay(if (msg == EXIT_NOTICE) EXIT_ARM_TIMEOUT_MS else 4000L)
        if (noticeMessage == msg) noticeMessage = null
    }
    LaunchedEffect(exitArmed) {
        if (exitArmed) {
            delay(EXIT_ARM_TIMEOUT_MS)
            exitArmed = false
            if (noticeMessage == EXIT_NOTICE) noticeMessage = null
        }
    }
    LaunchedEffect(isRailFocused, navState.destination, navState.detailSession) {
        if (!isRailFocused || navState.destination != TvDestination.HOME || navState.detailSession != null) {
            exitArmed = false
            if (noticeMessage == EXIT_NOTICE) noticeMessage = null
        }
    }

    val activeSource = remember(sources, settings.activeSourceId) {
        sources.firstOrNull { it.id == settings.activeSourceId } ?: sources.firstOrNull()
    }
    val activeSourceId = activeSource?.id ?: settings.activeSourceId
    val connectedInstanceId = (connectionState as? ConnectionState.Connected)?.instance?.instanceId.orEmpty()
    val isConnecting = connectionState is ConnectionState.Connecting || connectInProgress
    val connectionError = (connectionState as? ConnectionState.Error)?.message?.let(::redactErrorMessage)

    LaunchedEffect(connectedInstanceId, activeSourceId) {
        viewModel.onInstanceOrSourceChanged(connectedInstanceId, activeSourceId)
    }

    LaunchedEffect(activeSourceId, connectionState, connectInProgress) {
        if (connectInProgress) return@LaunchedEffect
        val connected = connectionState as? ConnectionState.Connected ?: return@LaunchedEffect
        if (activeSourceId.isBlank()) return@LaunchedEffect
        val syncKey = "${connected.instance.instanceId}:$activeSourceId"
        if (syncKey == viewModel.lastSyncedKey) return@LaunchedEffect
        viewModel.setLastSyncedKey(syncKey)
        repository.loadFavorites(activeSourceId)
        repository.loadHistory(activeSourceId)
        repository.loadContinueWatching(activeSourceId)
    }

    fun launchPlayback(
        target: PlaybackTarget,
        list: List<CatalogueItem> = emptyList(),
        index: Int = -1,
        fromLiveTab: Boolean = false
    ) {
        if (launchingPlayback || viewModel.navState.value.activePlayback != null) return
        scope.launch { repository.recordHistory(target.sourceId, target) }
        if (settings.playerBackend == PlayerBackend.VLC) {
            launchingPlayback = true
            scope.launch {
                try {
                    val url = repository.buildStreamUrl(target.sourceId, target, settings.streamFormat).getOrNull()
                    if (url != null && onOpenInVlc(url, target.title, target.startPositionMs)) return@launch
                    noticeMessage = "VLC unavailable — opening built-in player."
                    viewModel.startPlayback(target, list, index, fromLiveTab = fromLiveTab)
                } finally {
                    launchingPlayback = false
                }
            }
        } else {
            viewModel.startPlayback(target, list, index, fromLiveTab = fromLiveTab)
        }
    }

    fun launchExternalVlc(target: PlaybackTarget) {
        if (launchingPlayback) return
        launchingPlayback = true
        scope.launch {
            try {
                repository.buildStreamUrl(target.sourceId, target, settings.streamFormat)
                    .onSuccess { url ->
                        if (!onOpenInVlc(url, target.title, target.startPositionMs)) {
                            noticeMessage = "External VLC app is not installed on this device."
                        }
                    }
                    .onFailure { noticeMessage = redactErrorMessage(it.message) }
            } finally {
                launchingPlayback = false
            }
        }
    }

    IptvnatorTvTheme(themeId = settings.themeId) {
        val palette = LocalTvPalette.current
        Box(modifier = Modifier.fillMaxSize().background(palette.background)) {
            when {
                !hydrated -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    TvLoadingIndicator("Starting IPTVnator TV…")
                }
                navState.activePlayback != null -> {
                    val session = navState.activePlayback!!
                    val playbackSourceId = session.target.sourceId
                    val canonicalFavoriteId = if (session.target.kind == CatalogueKind.SERIES) {
                        session.target.seriesId.ifBlank { session.target.itemId }
                    } else {
                        session.target.itemId
                    }
                    PlayerScreen(
                        target = session.target,
                        channelList = session.channelList,
                        currentChannelIndex = session.currentChannelIndex,
                        streamUrlProvider = { t, fmt -> repository.buildStreamUrl(t.sourceId, t, fmt) },
                        onChannelSwitch = { item, index ->
                            val nextTarget = item.toPlaybackTarget(playbackSourceId)
                            viewModel.switchPlaybackChannel(item, index, nextTarget)
                            scope.launch { repository.recordHistory(playbackSourceId, nextTarget) }
                        },
                        onProgressUpdate = { t, pos, dur ->
                            scope.launch { repository.reportProgress(t.sourceId, t, pos, dur) }
                        },
                        onToggleFavorite = { item ->
                            val favoriteItem = if (session.target.kind == CatalogueKind.SERIES && canonicalFavoriteId != item.id) {
                                val matchingDetail = navState.detailSession?.takeIf {
                                    it.sourceId == playbackSourceId &&
                                        it.item.kind == CatalogueKind.SERIES &&
                                        it.item.id == canonicalFavoriteId
                                }
                                CatalogueItem(
                                    id = canonicalFavoriteId,
                                    name = matchingDetail?.seriesDetails?.name?.ifBlank { matchingDetail.item.name }
                                        ?: matchingDetail?.item?.name
                                        ?: item.name.substringBefore(" · "),
                                    kind = CatalogueKind.SERIES,
                                    categoryId = matchingDetail?.item?.categoryId.orEmpty(),
                                    imageUrl = matchingDetail?.seriesDetails?.posterUrl?.ifBlank { matchingDetail.item.imageUrl }
                                        ?: matchingDetail?.item?.imageUrl
                                        ?: item.imageUrl,
                                    containerExtension = matchingDetail?.item?.containerExtension ?: item.containerExtension,
                                    rating = matchingDetail?.seriesDetails?.rating?.ifBlank { matchingDetail.item.rating }
                                        ?: matchingDetail?.item?.rating.orEmpty(),
                                    directUrl = matchingDetail?.item?.directUrl ?: item.directUrl
                                )
                            } else {
                                item
                            }
                            scope.launch { repository.toggleFavorite(playbackSourceId, favoriteItem) }
                        },
                        isFavorite = favorites.any {
                            it.sourceId == playbackSourceId &&
                                it.kind == session.target.kind &&
                                it.itemId == canonicalFavoriteId
                        },
                        initialAspect = settings.videoAspect,
                        initialFormat = settings.streamFormat,
                        autoFallbackFormat = settings.autoFallbackFormat,
                        onOpenInVlc = { url, title, pos ->
                            if (!onOpenInVlc(url, title, pos)) {
                                noticeMessage = "External VLC app is not installed on this device."
                            }
                        },
                        onExit = { viewModel.exitPlayback() }
                    )
                }
                settings.serverUrl.isBlank() -> SetupScreen(
                    initialServerUrl = settings.serverUrl,
                    initialAccessToken = settings.accessToken,
                    connectionState = connectionState,
                    onConnect = { url, token ->
                        startConnect(url, token, showFeedback = true, suppressErrorToast = true)
                    }
                )
                else -> {
                    val activeDetail = navState.detailSession
                    val handleBack = activeDetail != null || !isRailFocused || navState.destination != TvDestination.HOME || !exitArmed
                    BackHandler(enabled = handleBack) {
                        when {
                            activeDetail != null -> viewModel.closeDetail()
                            !isRailFocused -> runCatching { railFocus.requestFocus() }
                            navState.destination != TvDestination.HOME -> {
                                viewModel.selectDestination(TvDestination.HOME, focusContent = false)
                                scope.launch {
                                    withFrameNanos { }
                                    runCatching { railFocus.requestFocus() }
                                }
                            }
                            else -> {
                                exitArmed = true
                                noticeMessage = EXIT_NOTICE
                            }
                        }
                    }
                    val summary = when (val st = connectionState) {
                        is ConnectionState.Connected -> st.activeSource?.title?.ifBlank { redactUrlForUi(st.serverUrl) }
                            ?: redactUrlForUi(st.serverUrl)
                        is ConnectionState.Connecting -> "Connecting…"
                        is ConnectionState.Error -> "Offline"
                        ConnectionState.Disconnected -> "Disconnected"
                    }
                    TvShell(
                        selected = navState.destination,
                        onSelect = { viewModel.selectDestination(it, focusContent = true) },
                        connectionSummary = summary,
                        isConnected = connectionState is ConnectionState.Connected,
                        railFocusRequester = railFocus,
                        onRailFocusChanged = { isRailFocused = it }
                    ) {
                        if (activeDetail != null) {
                            DetailScreen(
                                session = activeDetail,
                                connectedInstanceId = connectedInstanceId,
                                repository = repository,
                                isFavorite = favorites.any {
                                    it.sourceId == activeDetail.sourceId &&
                                        it.kind == activeDetail.item.kind &&
                                        it.itemId == activeDetail.item.id
                                },
                                progressMap = progressMap,
                                viewModel = viewModel,
                                focusRestoreToken = navState.detailFocusRestoreToken,
                                onPlayTarget = { launchPlayback(it) },
                                onOpenInVlc = ::launchExternalVlc,
                                onToggleFavorite = { resolvedItem ->
                                    scope.launch { repository.toggleFavorite(activeDetail.sourceId, resolvedItem) }
                                },
                                onBack = { viewModel.closeDetail() }
                            )
                        } else {
                            val restoreToken = navState.focusRestoreTokens[navState.destination] ?: 0
                            when (navState.destination) {
                                TvDestination.HOME -> HomeScreen(
                                    sourceId = activeSourceId,
                                    sourceTitle = activeSource?.title.orEmpty(),
                                    connectedInstanceId = connectedInstanceId,
                                    repository = repository,
                                    favorites = favorites,
                                    history = history,
                                    progressMap = progressMap,
                                    viewModel = viewModel,
                                    focusRestoreToken = restoreToken,
                                    isConnecting = isConnecting,
                                    connectionError = connectionError,
                                    onRetryConnect = {
                                        startConnect(
                                            serverUrl = settings.serverUrl,
                                            accessToken = settings.accessToken,
                                            showFeedback = true,
                                            suppressErrorToast = false
                                        )
                                    },
                                    onPlayLive = { ch, list, idx ->
                                        launchPlayback(ch.toPlaybackTarget(activeSourceId), list, idx)
                                    },
                                    onOpenDetail = { viewModel.openDetail(activeSourceId, it) },
                                    onBrowseLive = { viewModel.selectDestination(TvDestination.LIVE) }
                                )
                                TvDestination.LIVE -> LiveTvScreen(
                                    sourceId = activeSourceId,
                                    connectedInstanceId = connectedInstanceId,
                                    repository = repository,
                                    favorites = favorites,
                                    viewModel = viewModel,
                                    focusRestoreToken = restoreToken,
                                    isConnecting = isConnecting,
                                    onPlayChannel = { ch, list, idx ->
                                        launchPlayback(ch.toPlaybackTarget(activeSourceId), list, idx, fromLiveTab = true)
                                    },
                                    onOpenInVlc = { launchExternalVlc(it.toPlaybackTarget(activeSourceId)) }
                                )
                                TvDestination.MOVIES -> CatalogGridScreen(
                                    sourceId = activeSourceId,
                                    connectedInstanceId = connectedInstanceId,
                                    kind = CatalogueKind.MOVIE,
                                    repository = repository,
                                    favorites = favorites,
                                    viewModel = viewModel,
                                    focusRestoreToken = restoreToken,
                                    isConnecting = isConnecting,
                                    onOpenDetail = { viewModel.openDetail(activeSourceId, it) }
                                )
                                TvDestination.SERIES -> CatalogGridScreen(
                                    sourceId = activeSourceId,
                                    connectedInstanceId = connectedInstanceId,
                                    kind = CatalogueKind.SERIES,
                                    repository = repository,
                                    favorites = favorites,
                                    viewModel = viewModel,
                                    focusRestoreToken = restoreToken,
                                    isConnecting = isConnecting,
                                    onOpenDetail = { viewModel.openDetail(activeSourceId, it) }
                                )
                                TvDestination.SEARCH -> SearchScreen(
                                    sourceId = activeSourceId,
                                    connectedInstanceId = connectedInstanceId,
                                    repository = repository,
                                    favorites = favorites,
                                    viewModel = viewModel,
                                    focusRestoreToken = restoreToken,
                                    onPlayLive = { ch, list, idx ->
                                        launchPlayback(ch.toPlaybackTarget(activeSourceId), list, idx)
                                    },
                                    onOpenDetail = { viewModel.openDetail(activeSourceId, it) }
                                )
                                TvDestination.FAVORITES -> FavoritesScreen(
                                    sourceId = activeSourceId,
                                    favorites = favorites,
                                    viewModel = viewModel,
                                    focusRestoreToken = restoreToken,
                                    onPlayLive = { ch, list, idx ->
                                        launchPlayback(ch.toPlaybackTarget(activeSourceId), list, idx)
                                    },
                                    onOpenDetail = { viewModel.openDetail(activeSourceId, it) },
                                    onRemoveFavorite = { item -> scope.launch { repository.toggleFavorite(activeSourceId, item) } }
                                )
                                TvDestination.SETTINGS -> SettingsScreen(
                                    settings = settings,
                                    connectionState = connectionState,
                                    sources = sources,
                                    profiles = profiles,
                                    appVersion = appVersion,
                                    viewModel = viewModel,
                                    focusRestoreToken = restoreToken,
                                    onUpdateSettings = { transform -> scope.launch { repository.updateSettings(transform) } },
                                    onConnect = { url, token ->
                                        startConnect(url, token, showFeedback = true, suppressErrorToast = false)
                                    },
                                    onDisconnect = {
                                        val previousJob = connectJob
                                        connectSeq += 1
                                        connectJob = null
                                        connectInProgress = false
                                        scope.launch {
                                            previousJob?.cancelAndJoin()
                                            repository.disconnect()
                                            viewModel.onDisconnected()
                                        }
                                    },
                                    onSelectProfile = { id, pin ->
                                        scope.launch {
                                            repository.selectProfile(id, pin)
                                                .onSuccess { noticeMessage = "Switched to ${it.name}" }
                                                .onFailure { noticeMessage = redactErrorMessage(it.message) }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
            noticeMessage?.let { msg ->
                val isPlaybackActive = navState.activePlayback != null
                Box(
                    modifier = Modifier
                        .align(if (isPlaybackActive) Alignment.TopCenter else Alignment.BottomCenter)
                        .padding(
                            top = if (isPlaybackActive) 88.dp else 0.dp,
                            bottom = if (isPlaybackActive) 0.dp else 24.dp
                        )
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.surfaceElevated)
                        .border(1.dp, palette.accent.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                ) {
                    Text(text = msg, fontSize = 15.sp, color = palette.textPrimary)
                }
            }
        }
    }
}

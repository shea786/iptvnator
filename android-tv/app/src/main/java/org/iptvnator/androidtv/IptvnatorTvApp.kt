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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Text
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

@Composable
fun IptvnatorTvApp(
    repository: LibraryRepository,
    onOpenInVlc: (url: String, title: String, positionMs: Long) -> Boolean,
    appVersion: String = "0.1.0",
    viewModel: TvAppViewModel = viewModel()
) {
    val scope = rememberCoroutineScope()
    val settings by repository.settingsFlow.collectAsState(initial = AppSettings())
    val connectionState by repository.connectionStateFlow.collectAsState()
    val sources by repository.sourcesFlow.collectAsState()
    val profiles by repository.profilesFlow.collectAsState()
    val favorites by repository.favoritesFlow.collectAsState()
    val history by repository.historyFlow.collectAsState()
    val progressMap by repository.progressMapFlow.collectAsState()
    val navState by viewModel.navState.collectAsState()

    var hydrated by remember { mutableStateOf(false) }
    var noticeMessage by remember { mutableStateOf<String?>(null) }
    var attemptedAutoConnect by remember { mutableStateOf(false) }
    var initialConnectInProgress by remember { mutableStateOf(false) }
    var lastSyncedKey by remember { mutableStateOf("") }
    var isRailFocused by remember { mutableStateOf(false) }
    var exitArmed by remember { mutableStateOf(false) }
    val railFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        val initial = repository.currentSettings()
        hydrated = true
        if (initial.serverUrl.isNotBlank() && !attemptedAutoConnect) {
            attemptedAutoConnect = true
            initialConnectInProgress = true
            try {
                repository.connect(initial.serverUrl, initial.accessToken).onSuccess { inst ->
                    val resolvedSourceId = repository.currentSettings().activeSourceId
                    if (resolvedSourceId.isNotBlank()) {
                        lastSyncedKey = "${inst.instanceId}:$resolvedSourceId"
                    }
                }
            } finally {
                initialConnectInProgress = false
            }
        }
    }
    LaunchedEffect(noticeMessage) {
        if (noticeMessage != null) { delay(4000L); noticeMessage = null }
    }
    LaunchedEffect(exitArmed) {
        if (exitArmed) { delay(2500L); exitArmed = false }
    }
    LaunchedEffect(isRailFocused, navState.destination, navState.detailSession) {
        if (!isRailFocused || navState.destination != TvDestination.HOME || navState.detailSession != null) {
            exitArmed = false
        }
    }

    val activeSource = remember(sources, settings.activeSourceId) {
        sources.firstOrNull { it.id == settings.activeSourceId } ?: sources.firstOrNull()
    }
    val activeSourceId = activeSource?.id ?: settings.activeSourceId

    LaunchedEffect(activeSourceId) {
        viewModel.onSourceChanged(activeSourceId)
    }

    LaunchedEffect(activeSourceId, connectionState, initialConnectInProgress) {
        if (initialConnectInProgress) return@LaunchedEffect
        val connected = connectionState as? ConnectionState.Connected ?: return@LaunchedEffect
        if (activeSourceId.isBlank()) return@LaunchedEffect
        val syncKey = "${connected.instance.instanceId}:$activeSourceId"
        if (syncKey == lastSyncedKey) return@LaunchedEffect
        lastSyncedKey = syncKey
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
        scope.launch {
            repository.recordHistory(target.sourceId, target)
            if (settings.playerBackend == PlayerBackend.VLC) {
                val url = repository.buildStreamUrl(target.sourceId, target, settings.streamFormat).getOrNull()
                if (url != null && onOpenInVlc(url, target.title, target.startPositionMs)) return@launch
                noticeMessage = "VLC unavailable — opening built-in player."
            }
            viewModel.startPlayback(target, list, index, fromLiveTab = fromLiveTab)
        }
    }

    fun launchExternalVlc(target: PlaybackTarget) {
        scope.launch {
            repository.buildStreamUrl(target.sourceId, target, settings.streamFormat)
                .onSuccess { url ->
                    if (!onOpenInVlc(url, target.title, target.startPositionMs)) {
                        noticeMessage = "External VLC app is not installed on this device."
                    }
                }
                .onFailure { noticeMessage = redactErrorMessage(it.message) }
        }
    }

    fun connectToServer(serverUrl: String, accessToken: String) {
        scope.launch {
            repository.connect(serverUrl, accessToken)
                .onSuccess { inst ->
                    val resolvedSourceId = repository.currentSettings().activeSourceId
                    if (resolvedSourceId.isNotBlank()) {
                        lastSyncedKey = "${inst.instanceId}:$resolvedSourceId"
                    }
                    noticeMessage = "Connected to server."
                }
                .onFailure { noticeMessage = redactErrorMessage(it.message) }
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
                    PlayerScreen(
                        target = session.target,
                        channelList = session.channelList,
                        currentChannelIndex = session.currentChannelIndex,
                        streamUrlProvider = { t, fmt -> repository.buildStreamUrl(t.sourceId, t, fmt) },
                        onChannelSwitch = { item, index ->
                            val nextTarget = item.toPlaybackTarget(activeSourceId)
                            viewModel.switchPlaybackChannel(item, index, nextTarget)
                            scope.launch { repository.recordHistory(activeSourceId, nextTarget) }
                        },
                        onProgressUpdate = { t, pos, dur -> scope.launch { repository.reportProgress(t.sourceId, t, pos, dur) } },
                        onToggleFavorite = { item -> scope.launch { repository.toggleFavorite(activeSourceId, item) } },
                        isFavorite = favorites.any {
                            it.sourceId == session.target.sourceId &&
                                it.kind == session.target.kind &&
                                it.itemId == session.target.itemId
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
                    onConnect = ::connectToServer
                )
                else -> {
                    val activeDetail = navState.detailSession
                    val handleBack = activeDetail != null || !isRailFocused || navState.destination != TvDestination.HOME || !exitArmed
                    BackHandler(enabled = handleBack) {
                        when {
                            activeDetail != null -> viewModel.closeDetail()
                            !isRailFocused -> runCatching { railFocus.requestFocus() }
                            navState.destination != TvDestination.HOME ->
                                viewModel.selectDestination(TvDestination.HOME, focusContent = false)
                            else -> {
                                exitArmed = true
                                noticeMessage = "Press Back again to exit"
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
                                onToggleFavorite = {
                                    scope.launch { repository.toggleFavorite(activeDetail.sourceId, activeDetail.item) }
                                },
                                onBack = { viewModel.closeDetail() }
                            )
                        } else {
                            val restoreToken = navState.focusRestoreTokens[navState.destination] ?: 0
                            when (navState.destination) {
                                TvDestination.HOME -> HomeScreen(
                                    sourceId = activeSourceId,
                                    sourceTitle = activeSource?.title.orEmpty(),
                                    repository = repository,
                                    favorites = favorites,
                                    history = history,
                                    progressMap = progressMap,
                                    viewModel = viewModel,
                                    focusRestoreToken = restoreToken,
                                    onPlayLive = { ch, list, idx ->
                                        launchPlayback(ch.toPlaybackTarget(activeSourceId), list, idx)
                                    },
                                    onOpenDetail = { viewModel.openDetail(activeSourceId, it) },
                                    onBrowseLive = { viewModel.selectDestination(TvDestination.LIVE) }
                                )
                                TvDestination.LIVE -> LiveTvScreen(
                                    sourceId = activeSourceId,
                                    repository = repository,
                                    favorites = favorites,
                                    viewModel = viewModel,
                                    focusRestoreToken = restoreToken,
                                    onPlayChannel = { ch, list, idx ->
                                        launchPlayback(ch.toPlaybackTarget(activeSourceId), list, idx, fromLiveTab = true)
                                    },
                                    onOpenInVlc = { launchExternalVlc(it.toPlaybackTarget(activeSourceId)) }
                                )
                                TvDestination.MOVIES -> CatalogGridScreen(
                                    sourceId = activeSourceId,
                                    kind = CatalogueKind.MOVIE,
                                    repository = repository,
                                    favorites = favorites,
                                    viewModel = viewModel,
                                    focusRestoreToken = restoreToken,
                                    onOpenDetail = { viewModel.openDetail(activeSourceId, it) }
                                )
                                TvDestination.SERIES -> CatalogGridScreen(
                                    sourceId = activeSourceId,
                                    kind = CatalogueKind.SERIES,
                                    repository = repository,
                                    favorites = favorites,
                                    viewModel = viewModel,
                                    focusRestoreToken = restoreToken,
                                    onOpenDetail = { viewModel.openDetail(activeSourceId, it) }
                                )
                                TvDestination.SEARCH -> SearchScreen(
                                    sourceId = activeSourceId,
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
                                    onConnect = ::connectToServer,
                                    onDisconnect = {
                                        scope.launch {
                                            lastSyncedKey = ""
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
                Box(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)
                        .clip(RoundedCornerShape(10.dp)).background(palette.surfaceElevated)
                        .border(1.dp, palette.accent.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                ) {
                    Text(text = msg, fontSize = 15.sp, color = palette.textPrimary)
                }
            }
        }
    }
}

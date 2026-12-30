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
import org.iptvnator.androidtv.ui.theme.IptvnatorTvTheme
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

private data class PlaybackSession(
    val target: PlaybackTarget,
    val channelList: List<CatalogueItem> = emptyList(),
    val currentChannelIndex: Int = -1
)

@Composable
fun IptvnatorTvApp(
    repository: LibraryRepository,
    onOpenInVlc: (url: String, title: String, positionMs: Long) -> Boolean,
    appVersion: String = "0.1.0"
) {
    val scope = rememberCoroutineScope()
    val settings by repository.settingsFlow.collectAsState(initial = AppSettings())
    val connectionState by repository.connectionStateFlow.collectAsState()
    val sources by repository.sourcesFlow.collectAsState()
    val profiles by repository.profilesFlow.collectAsState()
    val favorites by repository.favoritesFlow.collectAsState()
    val history by repository.historyFlow.collectAsState()
    val progressMap by repository.progressMapFlow.collectAsState()

    var hydrated by remember { mutableStateOf(false) }
    var destination by remember { mutableStateOf(TvDestination.HOME) }
    var detailItem by remember { mutableStateOf<CatalogueItem?>(null) }
    var activePlayback by remember { mutableStateOf<PlaybackSession?>(null) }
    var noticeMessage by remember { mutableStateOf<String?>(null) }
    var attemptedAutoConnect by remember { mutableStateOf(false) }
    val railFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        val initial = repository.currentSettings()
        hydrated = true
        if (initial.serverUrl.isNotBlank() && !attemptedAutoConnect) {
            attemptedAutoConnect = true
            repository.connect(initial.serverUrl, initial.accessToken).onSuccess {
                repository.loadSources()
                repository.loadProfiles()
            }
        }
    }
    LaunchedEffect(noticeMessage) {
        if (noticeMessage != null) { delay(4000L); noticeMessage = null }
    }

    val activeSource = remember(sources, settings.activeSourceId) {
        sources.firstOrNull { it.id == settings.activeSourceId } ?: sources.firstOrNull()
    }
    val activeSourceId = activeSource?.id ?: settings.activeSourceId

    LaunchedEffect(activeSourceId, connectionState) {
        if (connectionState is ConnectionState.Connected && activeSourceId.isNotBlank()) {
            repository.loadFavorites(activeSourceId)
            repository.loadHistory(activeSourceId)
            repository.loadContinueWatching(activeSourceId)
        }
    }

    fun launchPlayback(target: PlaybackTarget, list: List<CatalogueItem> = emptyList(), index: Int = -1) {
        scope.launch {
            repository.recordHistory(target.sourceId, target)
            if (settings.playerBackend == PlayerBackend.VLC) {
                val url = repository.buildStreamUrl(target.sourceId, target, settings.streamFormat).getOrNull()
                if (url != null && onOpenInVlc(url, target.title, target.startPositionMs)) return@launch
                noticeMessage = "VLC unavailable — opening built-in player."
            }
            activePlayback = PlaybackSession(target, list, index)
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
                .onSuccess {
                    val loadedSources = repository.loadSources().getOrDefault(emptyList())
                    repository.loadProfiles()
                    if (loadedSources.isNotEmpty() && settings.activeSourceId.isBlank()) {
                        repository.updateSettings { it.copy(activeSourceId = loadedSources.first().id) }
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
                activePlayback != null -> {
                    val session = activePlayback!!
                    PlayerScreen(
                        target = session.target,
                        channelList = session.channelList,
                        currentChannelIndex = session.currentChannelIndex,
                        streamUrlProvider = { t, fmt -> repository.buildStreamUrl(t.sourceId, t, fmt) },
                        onChannelSwitch = { item, index ->
                            val nextTarget = item.toPlaybackTarget(activeSourceId)
                            activePlayback = session.copy(target = nextTarget, currentChannelIndex = index)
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
                        onExit = {
                            activePlayback = null
                            scope.launch {
                                delay(80L)
                                runCatching { railFocus.requestFocus() }
                            }
                        }
                    )
                }
                settings.serverUrl.isBlank() -> SetupScreen(
                    initialServerUrl = settings.serverUrl,
                    initialAccessToken = settings.accessToken,
                    connectionState = connectionState,
                    onConnect = ::connectToServer
                )
                else -> {
                    BackHandler(enabled = detailItem != null || destination != TvDestination.HOME) {
                        if (detailItem != null) detailItem = null else destination = TvDestination.HOME
                    }
                    val summary = when (val st = connectionState) {
                        is ConnectionState.Connected -> st.activeSource?.title?.ifBlank { redactUrlForUi(st.serverUrl) }
                            ?: redactUrlForUi(st.serverUrl)
                        is ConnectionState.Connecting -> "Connecting…"
                        is ConnectionState.Error -> "Offline"
                        ConnectionState.Disconnected -> "Disconnected"
                    }
                    TvShell(
                        selected = destination,
                        onSelect = { detailItem = null; destination = it },
                        connectionSummary = summary,
                        isConnected = connectionState is ConnectionState.Connected,
                        railFocusRequester = railFocus
                    ) {
                        val activeDetail = detailItem
                        if (activeDetail != null) {
                            DetailScreen(
                                sourceId = activeSourceId, item = activeDetail, repository = repository,
                                isFavorite = favorites.any {
                                    it.sourceId == activeSourceId &&
                                        it.kind == activeDetail.kind &&
                                        it.itemId == activeDetail.id
                                },
                                progressMap = progressMap, onPlayTarget = { launchPlayback(it) },
                                onOpenInVlc = ::launchExternalVlc,
                                onToggleFavorite = { scope.launch { repository.toggleFavorite(activeSourceId, activeDetail) } },
                                onBack = {
                                    detailItem = null
                                    scope.launch {
                                        delay(80L)
                                        runCatching { railFocus.requestFocus() }
                                    }
                                }
                            )
                        } else when (destination) {
                            TvDestination.HOME -> HomeScreen(
                                activeSourceId, activeSource?.title.orEmpty(), repository, favorites, history, progressMap,
                                onPlayLive = { ch, list, idx -> launchPlayback(ch.toPlaybackTarget(activeSourceId), list, idx) },
                                onOpenDetail = { detailItem = it }, onBrowseLive = { destination = TvDestination.LIVE }
                            )
                            TvDestination.LIVE -> LiveTvScreen(
                                activeSourceId, repository, favorites,
                                onPlayChannel = { ch, list, idx -> launchPlayback(ch.toPlaybackTarget(activeSourceId), list, idx) },
                                onOpenInVlc = { launchExternalVlc(it.toPlaybackTarget(activeSourceId)) }
                            )
                            TvDestination.MOVIES -> CatalogGridScreen(activeSourceId, CatalogueKind.MOVIE, repository, favorites, { detailItem = it })
                            TvDestination.SERIES -> CatalogGridScreen(activeSourceId, CatalogueKind.SERIES, repository, favorites, { detailItem = it })
                            TvDestination.SEARCH -> SearchScreen(
                                activeSourceId, repository, favorites,
                                onPlayLive = { ch, list, idx -> launchPlayback(ch.toPlaybackTarget(activeSourceId), list, idx) },
                                onOpenDetail = { detailItem = it }
                            )
                            TvDestination.FAVORITES -> FavoritesScreen(
                                activeSourceId, favorites,
                                onPlayLive = { ch, list, idx -> launchPlayback(ch.toPlaybackTarget(activeSourceId), list, idx) },
                                onOpenDetail = { detailItem = it },
                                onRemoveFavorite = { item -> scope.launch { repository.toggleFavorite(activeSourceId, item) } }
                            )
                            TvDestination.SETTINGS -> SettingsScreen(
                                settings, connectionState, sources, profiles, appVersion,
                                onUpdateSettings = { transform -> scope.launch { repository.updateSettings(transform) } },
                                onConnect = ::connectToServer,
                                onDisconnect = { scope.launch { repository.disconnect(); detailItem = null; destination = TvDestination.HOME } },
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

package org.iptvnator.androidtv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import kotlinx.coroutines.flow.distinctUntilChanged
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.EpisodeInfo
import org.iptvnator.androidtv.core.model.PlaybackProgress
import org.iptvnator.androidtv.core.model.PlaybackTarget
import org.iptvnator.androidtv.core.storage.LibraryRepository
import org.iptvnator.androidtv.ui.components.TvActionButton
import org.iptvnator.androidtv.ui.components.TvBadge
import org.iptvnator.androidtv.ui.components.TvLoadingIndicator
import org.iptvnator.androidtv.ui.components.formatDurationMs
import org.iptvnator.androidtv.ui.components.progressKey
import org.iptvnator.androidtv.ui.components.redactErrorMessage
import org.iptvnator.androidtv.ui.state.DetailSession
import org.iptvnator.androidtv.ui.state.TvAppViewModel
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DetailScreen(
    session: DetailSession,
    connectedInstanceId: String,
    repository: LibraryRepository,
    isFavorite: Boolean,
    progressMap: Map<String, PlaybackProgress>,
    viewModel: TvAppViewModel,
    focusRestoreToken: Int,
    onPlayTarget: (PlaybackTarget) -> Unit,
    onOpenInVlc: (PlaybackTarget) -> Unit,
    onToggleFavorite: (CatalogueItem) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTvPalette.current
    val sourceId = session.sourceId
    val item = session.item
    val focusKey = remember(sourceId, item.kind, item.id) { TvAppViewModel.detailKey(item) }
    val savedScroll = remember(focusKey) { viewModel.getScrollPosition(focusKey) }
    val listState = rememberLazyListState(savedScroll.index, savedScroll.offset)

    val backFocus = remember { FocusRequester() }
    val primaryFocus = remember { FocusRequester() }
    val startOverFocus = remember { FocusRequester() }
    val vlcFocus = remember { FocusRequester() }
    val favFocus = remember { FocusRequester() }
    val epRestoreFocus = remember { FocusRequester() }

    LaunchedEffect(listState, focusKey, session.loaded) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (idx, off) ->
                if (session.loaded) {
                    viewModel.saveScrollPosition(focusKey, idx, off)
                }
            }
    }

    LaunchedEffect(connectedInstanceId, sourceId, item.id, item.kind, session.loaded) {
        if (session.loaded || connectedInstanceId.isBlank()) return@LaunchedEffect
        val reqGen = viewModel.contextGeneration
        val reqSourceId = sourceId
        val reqItemId = item.id
        val reqItemKind = item.kind
        viewModel.updateDetailFor(reqSourceId, reqItemKind, reqItemId) {
            it.copy(isLoading = true, errorMessage = null)
        }
        if (reqItemKind == CatalogueKind.SERIES) {
            repository.loadSeriesDetails(reqSourceId, reqItemId)
                .onSuccess { details ->
                    val liveProgress = repository.progressMapFlow.value
                    val recentEp = details.episodesBySeason.values.flatten()
                        .mapNotNull { ep ->
                            val prog = liveProgress[progressKey(reqSourceId, CatalogueKind.SERIES, ep.id)]
                            if (prog != null && prog.positionMs >= 5_000L && !prog.isFinished) ep to prog.updatedAtMs else null
                        }
                        .maxByOrNull { it.second }?.first
                    val initialSeason = recentEp?.seasonNumber
                        ?: details.seasons.firstOrNull()?.seasonNumber
                        ?: details.episodesBySeason.keys.minOrNull()
                        ?: 1
                    viewModel.updateDetailFor(reqSourceId, reqItemKind, reqItemId) {
                        if (viewModel.contextGeneration != reqGen) it
                        else it.copy(
                            isLoading = false,
                            loaded = true,
                            seriesDetails = details,
                            selectedSeason = initialSeason,
                            errorMessage = null
                        )
                    }
                }
                .onFailure { err ->
                    viewModel.updateDetailFor(reqSourceId, reqItemKind, reqItemId) {
                        if (viewModel.contextGeneration != reqGen) it
                        else it.copy(
                            isLoading = false,
                            loaded = true,
                            errorMessage = redactErrorMessage(err.message)
                        )
                    }
                }
        } else {
            repository.loadVodDetails(reqSourceId, reqItemId)
                .onSuccess { details ->
                    viewModel.updateDetailFor(reqSourceId, reqItemKind, reqItemId) {
                        if (viewModel.contextGeneration != reqGen) it
                        else it.copy(isLoading = false, loaded = true, vodDetails = details, errorMessage = null)
                    }
                }
                .onFailure { err ->
                    viewModel.updateDetailFor(reqSourceId, reqItemKind, reqItemId) {
                        if (viewModel.contextGeneration != reqGen) it
                        else it.copy(
                            isLoading = false,
                            loaded = true,
                            errorMessage = redactErrorMessage(err.message)
                        )
                    }
                }
        }
    }

    val vodDetails = session.vodDetails
    val seriesDetails = session.seriesDetails
    val selectedSeason = session.selectedSeason
    val title = vodDetails?.name?.ifBlank { item.name } ?: seriesDetails?.name?.ifBlank { item.name } ?: item.name
    val posterUrl = vodDetails?.posterUrl?.ifBlank { item.imageUrl } ?: seriesDetails?.posterUrl?.ifBlank { item.imageUrl } ?: item.imageUrl
    val backdropUrl = vodDetails?.backdropUrl?.ifBlank { posterUrl } ?: seriesDetails?.backdropUrl?.ifBlank { posterUrl } ?: posterUrl
    val plot = vodDetails?.plot ?: seriesDetails?.plot.orEmpty()
    val genre = vodDetails?.genre ?: seriesDetails?.genre.orEmpty()
    val releaseDate = vodDetails?.releaseDate ?: seriesDetails?.releaseDate.orEmpty()
    val rating = vodDetails?.rating?.ifBlank { item.rating } ?: seriesDetails?.rating?.ifBlank { item.rating } ?: item.rating
    val duration = vodDetails?.duration.orEmpty()
    val cast = vodDetails?.cast ?: seriesDetails?.cast.orEmpty()
    val director = vodDetails?.director.orEmpty()
    val resolvedDirectUrl = vodDetails?.directSource?.ifBlank { item.directUrl } ?: item.directUrl
    val resolvedContainerExt = vodDetails?.containerExtension?.ifBlank { item.containerExtension } ?: item.containerExtension
    val favoriteCatalogueItem = item.copy(
        name = title,
        imageUrl = posterUrl,
        containerExtension = resolvedContainerExt,
        rating = rating,
        directUrl = resolvedDirectUrl
    )

    val movieProgress = progressMap[progressKey(sourceId, CatalogueKind.MOVIE, item.id)]
    val canResumeMovie = item.kind == CatalogueKind.MOVIE && movieProgress != null && movieProgress.positionMs >= 5_000L && !movieProgress.isFinished

    val seasonEpisodes = seriesDetails?.episodesBySeason?.get(selectedSeason).orEmpty()
    val primaryEpisode = remember(seriesDetails, selectedSeason, seasonEpisodes, progressMap, sourceId) {
        val unfinishedInSeason = seasonEpisodes
            .mapNotNull { ep ->
                val prog = progressMap[progressKey(sourceId, CatalogueKind.SERIES, ep.id)]
                if (prog != null && prog.positionMs >= 5_000L && !prog.isFinished) ep to prog.updatedAtMs else null
            }
            .maxByOrNull { it.second }?.first
        val latestFinishedInSeasonIdx = seasonEpisodes
            .mapIndexedNotNull { idx, ep ->
                val prog = progressMap[progressKey(sourceId, CatalogueKind.SERIES, ep.id)]
                if (prog != null && prog.isFinished) idx to prog.updatedAtMs else null
            }
            .maxByOrNull { it.second }?.first
        val nextAfterFinished = latestFinishedInSeasonIdx?.let { seasonEpisodes.getOrNull(it + 1) }
        unfinishedInSeason
            ?: nextAfterFinished
            ?: seasonEpisodes.firstOrNull()
            ?: seriesDetails?.seasons?.firstNotNullOfOrNull { seriesDetails.episodesBySeason[it.seasonNumber]?.firstOrNull() }
    }

    val savedFocusKey = viewModel.getLastFocusedKey(focusKey)
    LaunchedEffect(session.loaded, session.isLoading, focusRestoreToken) {
        if (!session.loaded || session.isLoading) return@LaunchedEffect

        suspend fun focusHeaderTarget(requester: FocusRequester, fallback: FocusRequester = primaryFocus) {
            if (listState.firstVisibleItemIndex > 0) {
                listState.scrollToItem(0)
            }
            withFrameNanos { }
            withFrameNanos { }
            if (runCatching { requester.requestFocus() }.isFailure) {
                runCatching { fallback.requestFocus() }
            }
        }

        if (viewModel.hasPendingDetailFocusRestore()) {
            when {
                savedFocusKey == "back" -> focusHeaderTarget(backFocus)
                savedFocusKey == "start_over" -> focusHeaderTarget(startOverFocus)
                savedFocusKey == "vlc" -> focusHeaderTarget(vlcFocus)
                savedFocusKey == "fav" -> focusHeaderTarget(favFocus)
                savedFocusKey != null && savedFocusKey.startsWith("ep:") -> {
                    val epId = savedFocusKey.removePrefix("ep:")
                    val epIdx = seasonEpisodes.indexOfFirst { it.id == epId }
                    if (epIdx >= 0) {
                        val lazyIdx = 3 + epIdx
                        val visible = listState.layoutInfo.visibleItemsInfo.any { it.index == lazyIdx }
                        if (!visible) listState.scrollToItem((lazyIdx - 1).coerceAtLeast(0))
                        withFrameNanos { }
                        withFrameNanos { }
                        if (runCatching { epRestoreFocus.requestFocus() }.isFailure) {
                            focusHeaderTarget(primaryFocus)
                        }
                    } else {
                        focusHeaderTarget(primaryFocus)
                    }
                }
                else -> focusHeaderTarget(primaryFocus)
            }
            viewModel.consumeDetailFocusRestore()
        } else if (savedFocusKey == null) {
            focusHeaderTarget(primaryFocus)
        }
    }

    fun movieTarget(startMs: Long) = PlaybackTarget(
        sourceId = sourceId,
        itemId = item.id,
        title = title,
        kind = CatalogueKind.MOVIE,
        imageUrl = posterUrl,
        containerExtension = resolvedContainerExt,
        startPositionMs = startMs,
        directUrl = resolvedDirectUrl
    )

    fun episodeTarget(ep: EpisodeInfo, startMs: Long) = PlaybackTarget(
        sourceId = sourceId,
        itemId = ep.id,
        title = "$title · S${ep.seasonNumber}E${ep.episodeNumber} · ${ep.title}",
        kind = CatalogueKind.SERIES,
        imageUrl = ep.imageUrl.ifBlank { posterUrl },
        containerExtension = ep.containerExtension.ifBlank { "mp4" },
        seriesId = item.id,
        startPositionMs = startMs,
        directUrl = ep.directSource
    )

    val showRetry = session.errorMessage != null && !session.isLoading
    val seriesHasNoPrimaryEp = item.kind == CatalogueKind.SERIES && primaryEpisode == null

    Box(modifier = modifier.fillMaxSize().background(palette.background)) {
        if (backdropUrl.isNotBlank()) {
            AsyncImage(model = backdropUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Box(modifier = Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to palette.background.copy(alpha = 0.96f), 0.6f to palette.background.copy(alpha = 0.85f), 1f to palette.background.copy(alpha = 0.52f))))
        Box(modifier = Modifier.fillMaxSize().background(Brush.verticalGradient(0f to palette.background.copy(alpha = 0.45f), 0.55f to palette.background.copy(alpha = 0.88f), 1f to palette.background)))

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 28.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item(key = "back") {
                TvActionButton(
                    label = "Back",
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    onClick = onBack,
                    modifier = Modifier
                        .focusRequester(backFocus)
                        .onFocusChanged { if (it.isFocused) viewModel.saveLastFocusedKey(focusKey, "back") }
                )
            }
            item(key = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Box(
                        modifier = Modifier
                            .width(176.dp)
                            .height(264.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.surfaceElevated),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (item.kind == CatalogueKind.SERIES) Icons.Rounded.Tv else Icons.Rounded.Movie,
                            null,
                            tint = palette.textMuted.copy(alpha = 0.5f),
                            modifier = Modifier.size(48.dp)
                        )
                        if (posterUrl.isNotBlank()) {
                            AsyncImage(posterUrl, title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(title, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (releaseDate.isNotBlank()) TvBadge(releaseDate, background = palette.surfaceElevated, contentColor = palette.textPrimary)
                            if (rating.isNotBlank() && rating != "0") TvBadge("Rating $rating", background = palette.warning.copy(alpha = 0.22f), contentColor = palette.warning)
                            if (duration.isNotBlank()) TvBadge(duration, background = palette.surfaceElevated, contentColor = palette.textPrimary)
                            if (genre.isNotBlank()) TvBadge(genre.split(',').first().trim(), background = palette.surfaceElevated, contentColor = palette.textSecondary)
                        }
                        if (plot.isNotBlank()) Text(plot, fontSize = 15.sp, lineHeight = 22.sp, color = palette.textSecondary, maxLines = 4)
                        else if (session.errorMessage != null) Text("Details unavailable: ${session.errorMessage}", fontSize = 14.sp, color = palette.warning)
                        if (director.isNotBlank()) Text("Director: $director", fontSize = 14.sp, color = palette.textMuted, maxLines = 1)
                        if (cast.isNotBlank()) Text("Cast: $cast", fontSize = 14.sp, color = palette.textMuted, maxLines = 2)
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (item.kind == CatalogueKind.MOVIE) {
                                if (canResumeMovie) {
                                    val resumePos = movieProgress!!.positionMs
                                    TvActionButton(
                                        label = "Resume from ${formatDurationMs(resumePos)}",
                                        icon = Icons.Rounded.PlayArrow,
                                        primary = true,
                                        onClick = { viewModel.saveLastFocusedKey(focusKey, "primary"); onPlayTarget(movieTarget(resumePos)) },
                                        modifier = Modifier.focusRequester(primaryFocus).onFocusChanged { if (it.isFocused) viewModel.saveLastFocusedKey(focusKey, "primary") }
                                    )
                                    TvActionButton(
                                        label = "Start Over",
                                        icon = Icons.Rounded.Replay,
                                        onClick = { viewModel.saveLastFocusedKey(focusKey, "start_over"); onPlayTarget(movieTarget(0L)) },
                                        modifier = Modifier.focusRequester(startOverFocus).onFocusChanged { if (it.isFocused) viewModel.saveLastFocusedKey(focusKey, "start_over") }
                                    )
                                } else {
                                    TvActionButton(
                                        label = "Play",
                                        icon = Icons.Rounded.PlayArrow,
                                        primary = true,
                                        onClick = { viewModel.saveLastFocusedKey(focusKey, "primary"); onPlayTarget(movieTarget(0L)) },
                                        modifier = Modifier.focusRequester(primaryFocus).onFocusChanged { if (it.isFocused) viewModel.saveLastFocusedKey(focusKey, "primary") }
                                    )
                                }
                                TvActionButton(
                                    label = "Open in VLC",
                                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                                    onClick = { viewModel.saveLastFocusedKey(focusKey, "vlc"); onOpenInVlc(movieTarget(if (canResumeMovie) movieProgress?.positionMs ?: 0L else 0L)) },
                                    modifier = Modifier.focusRequester(vlcFocus).onFocusChanged { if (it.isFocused) viewModel.saveLastFocusedKey(focusKey, "vlc") }
                                )
                            } else if (primaryEpisode != null) {
                                val epProg = progressMap[progressKey(sourceId, CatalogueKind.SERIES, primaryEpisode.id)]
                                val resumeMs = if (epProg != null && epProg.positionMs >= 5_000L && !epProg.isFinished) epProg.positionMs else 0L
                                TvActionButton(
                                    label = if (resumeMs > 0L) "Resume S${primaryEpisode.seasonNumber}E${primaryEpisode.episodeNumber}" else "Play S${primaryEpisode.seasonNumber}E${primaryEpisode.episodeNumber}",
                                    icon = Icons.Rounded.PlayArrow,
                                    primary = true,
                                    onClick = { viewModel.saveLastFocusedKey(focusKey, "primary"); onPlayTarget(episodeTarget(primaryEpisode, resumeMs)) },
                                    modifier = Modifier.focusRequester(primaryFocus).onFocusChanged { if (it.isFocused) viewModel.saveLastFocusedKey(focusKey, "primary") }
                                )
                                TvActionButton(
                                    label = "Open in VLC",
                                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                                    onClick = { viewModel.saveLastFocusedKey(focusKey, "vlc"); onOpenInVlc(episodeTarget(primaryEpisode, resumeMs)) },
                                    modifier = Modifier.focusRequester(vlcFocus).onFocusChanged { if (it.isFocused) viewModel.saveLastFocusedKey(focusKey, "vlc") }
                                )
                            }
                            if (showRetry) {
                                TvActionButton(
                                    label = "Retry",
                                    icon = Icons.Rounded.Refresh,
                                    primary = seriesHasNoPrimaryEp,
                                    onClick = {
                                        viewModel.saveLastFocusedKey(focusKey, "primary")
                                        viewModel.updateDetailFor(sourceId, item.kind, item.id) {
                                            it.copy(isLoading = true, loaded = false, errorMessage = null)
                                        }
                                    },
                                    modifier = if (seriesHasNoPrimaryEp) Modifier.focusRequester(primaryFocus) else Modifier
                                )
                            }
                            TvActionButton(
                                label = if (isFavorite) "Remove Favorite" else "Favorite",
                                icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                onClick = {
                                    viewModel.saveLastFocusedKey(focusKey, "fav")
                                    onToggleFavorite(favoriteCatalogueItem)
                                },
                                modifier = Modifier
                                    .focusRequester(favFocus)
                                    .then(if (seriesHasNoPrimaryEp && !showRetry) Modifier.focusRequester(primaryFocus) else Modifier)
                                    .onFocusChanged { if (it.isFocused) viewModel.saveLastFocusedKey(focusKey, "fav") }
                            )
                        }
                    }
                }
            }
            if (session.isLoading) {
                item(key = "loading") { TvLoadingIndicator("Loading details…", modifier = Modifier.fillMaxWidth().padding(24.dp)) }
            }
            if (item.kind == CatalogueKind.SERIES && seriesDetails != null && seriesDetails.seasons.isNotEmpty()) {
                item(key = "seasons") {
                    DetailSeasonSelector(
                        seasons = seriesDetails.seasons,
                        selectedSeasonNumber = selectedSeason,
                        onSelectSeason = { seasonNum ->
                            viewModel.updateDetailFor(sourceId, item.kind, item.id) {
                                it.copy(selectedSeason = seasonNum)
                            }
                        }
                    )
                }
                itemsIndexed(seasonEpisodes, key = { idx, ep -> "${selectedSeason}_${idx}_${ep.id}" }) { _, ep ->
                    val epKey = "ep:${ep.id}"
                    val epProg = progressMap[progressKey(sourceId, CatalogueKind.SERIES, ep.id)]
                    val resumeMs = if (epProg != null && epProg.positionMs >= 5_000L && !epProg.isFinished) epProg.positionMs else 0L
                    EpisodeRowCard(
                        episode = ep,
                        progress = epProg,
                        modifier = if (savedFocusKey == epKey) Modifier.focusRequester(epRestoreFocus) else Modifier,
                        onFocusChanged = { focused -> if (focused) viewModel.saveLastFocusedKey(focusKey, epKey) },
                        onPlay = { viewModel.saveLastFocusedKey(focusKey, epKey); onPlayTarget(episodeTarget(ep, resumeMs)) }
                    )
                }
            }
        }
    }
}

package org.iptvnator.androidtv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import org.iptvnator.androidtv.core.model.EpisodeInfo
import org.iptvnator.androidtv.core.model.PlaybackProgress
import org.iptvnator.androidtv.core.model.SeasonInfo
import org.iptvnator.androidtv.ui.components.TvBadge
import org.iptvnator.androidtv.ui.components.TvChip
import org.iptvnator.androidtv.ui.components.TvFocusableCard
import org.iptvnator.androidtv.ui.components.TvSectionHeader
import org.iptvnator.androidtv.ui.components.formatDurationMs
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

@Composable
fun DetailSeasonSelector(
    seasons: List<SeasonInfo>,
    selectedSeasonNumber: Int,
    onSelectSeason: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TvSectionHeader(title = "Seasons & Episodes", count = seasons.size)
        LazyRow(
            contentPadding = PaddingValues(vertical = 4.dp, horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            itemsIndexed(seasons, key = { idx, s -> "${idx}_${s.seasonNumber}" }) { _, season ->
                val label = season.name.ifBlank { "Season ${season.seasonNumber}" }
                TvChip(
                    label = label,
                    selected = season.seasonNumber == selectedSeasonNumber,
                    onClick = { onSelectSeason(season.seasonNumber) }
                )
            }
        }
    }
}

@Composable
fun EpisodeRowCard(
    episode: EpisodeInfo,
    progress: PlaybackProgress?,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
    onFocusChanged: ((Boolean) -> Unit)? = null
) {
    val palette = LocalTvPalette.current
    val code = "S${episode.seasonNumber}E${episode.episodeNumber}"
    TvFocusableCard(
        onClick = onPlay,
        focusedScale = 1.02f,
        onFocusChanged = onFocusChanged,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(136.dp)
                    .height(76.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.surfaceElevated)
            ) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Tv,
                        contentDescription = null,
                        tint = palette.textMuted.copy(alpha = 0.5f),
                        modifier = Modifier.size(28.dp)
                    )
                }
                if (episode.imageUrl.isNotBlank()) {
                    AsyncImage(
                        model = episode.imageUrl,
                        contentDescription = episode.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                TvBadge(
                    text = code,
                    background = Color.Black.copy(alpha = 0.78f),
                    contentColor = Color.White,
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                )
                if (progress != null && progress.fraction > 0.01f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .align(Alignment.BottomCenter)
                            .background(Color.White.copy(alpha = 0.25f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progress.fraction)
                                .height(4.dp)
                                .background(palette.accent)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = episode.title.ifBlank { "Episode ${episode.episodeNumber}" },
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (episode.duration.isNotBlank()) {
                        Text(
                            text = episode.duration,
                            fontSize = 13.sp,
                            color = palette.textMuted
                        )
                    }
                    if (progress != null && progress.positionMs >= 5_000L && !progress.isFinished) {
                        TvBadge(
                            text = "Resume ${formatDurationMs(progress.positionMs)}",
                            background = palette.accent.copy(alpha = 0.2f),
                            contentColor = palette.accent
                        )
                    }
                }
                if (episode.plot.isNotBlank()) {
                    Text(
                        text = episode.plot,
                        fontSize = 14.sp,
                        lineHeight = 18.sp,
                        color = palette.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = "Play $code",
                tint = palette.accent,
                modifier = Modifier.size(28.dp)
            )
        }
    }
}

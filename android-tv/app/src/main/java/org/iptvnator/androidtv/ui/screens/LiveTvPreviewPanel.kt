package org.iptvnator.androidtv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.EpgEntry
import org.iptvnator.androidtv.ui.components.TvActionButton
import org.iptvnator.androidtv.ui.components.TvBadge
import org.iptvnator.androidtv.ui.components.formatEpochClock
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LiveTvPreviewPanel(
    channel: CatalogueItem?,
    isFavorite: Boolean,
    epgEntries: List<EpgEntry>,
    isLoadingEpg: Boolean,
    onWatchFullscreen: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenInVlc: () -> Unit,
    modifier: Modifier = Modifier,
    watchFullscreenFocus: FocusRequester = remember { FocusRequester() }
) {
    val palette = LocalTvPalette.current
    val nowSec = System.currentTimeMillis() / 1000L

    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.surface)
            .border(1.dp, palette.borderSubtle.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
            .focusProperties {
                enter = { if (channel != null) watchFullscreenFocus else FocusRequester.Default }
            }
            .focusGroup()
            .verticalScroll(rememberScrollState())
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (channel == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Focus a channel to preview live info",
                    fontSize = 15.sp,
                    color = palette.textMuted
                )
            }
            return@Column
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(palette.surfaceElevated),
            contentAlignment = Alignment.Center
        ) {
            if (channel.imageUrl.isNotBlank()) {
                AsyncImage(
                    model = channel.imageUrl,
                    contentDescription = channel.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .padding(6.dp)
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.LiveTv,
                    contentDescription = null,
                    tint = palette.textMuted.copy(alpha = 0.6f),
                    modifier = Modifier.size(28.dp)
                )
            }
            TvBadge(
                text = "LIVE",
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(5.dp)
            )
        }

        Text(
            text = channel.name,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TvActionButton(
                label = "Watch Fullscreen",
                icon = Icons.Rounded.PlayArrow,
                primary = true,
                onClick = onWatchFullscreen,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(watchFullscreenFocus)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TvActionButton(
                    label = if (isFavorite) "Saved" else "Favorite",
                    icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    onClick = onToggleFavorite,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f)
                )
                TvActionButton(
                    label = "VLC",
                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                    onClick = onOpenInVlc,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Program Guide",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary
                )
                if (isLoadingEpg) {
                    CircularProgressIndicator(
                        color = palette.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
            val nowIdx = epgEntries.indexOfFirst { it.startEpochSec <= nowSec && nowSec < it.endEpochSec }
                .takeIf { it >= 0 } ?: 0
            val nowEntry = epgEntries.getOrNull(nowIdx)
            val nextEntry = epgEntries.getOrNull(nowIdx + 1)
            if (nowEntry == null && !isLoadingEpg) {
                Text(
                    text = "No program guide data available for this channel.",
                    fontSize = 13.sp,
                    color = palette.textMuted
                )
            } else if (nowEntry != null) {
                EpgCard(
                    label = "NOW",
                    entry = nowEntry,
                    progress = nowEntry.progressFraction(nowSec)
                )
                if (nextEntry != null) {
                    EpgCard(
                        label = "NEXT",
                        entry = nextEntry,
                        progress = null
                    )
                }
            }
        }
    }
}

@Composable
private fun EpgCard(
    label: String,
    entry: EpgEntry,
    progress: Float?
) {
    val palette = LocalTvPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.surfaceElevated)
            .padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TvBadge(
                text = label,
                background = if (label == "NOW") palette.accent else palette.surfaceFocused,
                contentColor = if (label == "NOW") palette.onAccent else palette.textSecondary
            )
            if (entry.startEpochSec > 0L) {
                Text(
                    text = "${formatEpochClock(entry.startEpochSec)} – ${formatEpochClock(entry.endEpochSec)}",
                    fontSize = 12.sp,
                    color = palette.textMuted
                )
            }
        }
        Text(
            text = entry.title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (entry.description.isNotBlank()) {
            Text(
                text = entry.description,
                fontSize = 12.sp,
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (progress != null) {
            Spacer(modifier = Modifier.height(2.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.2f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .height(4.dp)
                        .background(palette.accent)
                )
            }
        }
    }
}

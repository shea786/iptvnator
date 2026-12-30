package org.iptvnator.androidtv.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text

@Composable
fun TrackSelectionDialog(
    title: String,
    tracks: List<TrackOption>,
    onSelect: (TrackOption) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val selectedIdx = tracks.indexOfFirst { it.selected }.takeIf { it >= 0 } ?: 0

    LaunchedEffect(tracks.isEmpty()) {
        if (tracks.isNotEmpty()) {
            listState.scrollToItem(selectedIdx)
        }
        withFrameNanos { }
        withFrameNanos { }
        runCatching { focusRequester.requestFocus() }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(PlayerPalette.ModalBackdrop),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .width(460.dp)
                .fillMaxHeight(0.8f)
                .clip(RoundedCornerShape(18.dp))
                .background(PlayerPalette.SurfaceCard)
                .border(1.dp, Color(0x44FFFFFF), RoundedCornerShape(18.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = title,
                color = PlayerPalette.TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            if (tracks.isEmpty()) {
                Text(
                    text = "No tracks available for this stream.",
                    color = PlayerPalette.TextSecondary,
                    fontSize = 15.sp
                )
                OsdActionButton(
                    label = "Close",
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    onClick = onDismiss,
                    modifier = Modifier.focusRequester(focusRequester)
                )
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    itemsIndexed(tracks, key = { _, option -> option.id }) { idx, option ->
                        val shape = RoundedCornerShape(10.dp)
                        Surface(
                            onClick = { onSelect(option) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (idx == selectedIdx) Modifier.focusRequester(focusRequester) else Modifier),
                            shape = ClickableSurfaceDefaults.shape(shape = shape),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = if (option.selected) PlayerPalette.ButtonActive else Color(0x881E293B),
                                contentColor = PlayerPalette.TextPrimary,
                                focusedContainerColor = PlayerPalette.ButtonFocused,
                                focusedContentColor = Color.White
                            ),
                            border = ClickableSurfaceDefaults.border(
                                focusedBorder = Border(BorderStroke(2.dp, PlayerPalette.FocusRing), shape = shape)
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = option.label,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (option.selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "Selected",
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaybackErrorOverlay(
    error: PlaybackErrorInfo,
    onRetry: () -> Unit,
    onSwitchFormat: () -> Unit,
    onOpenInVlc: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val retryFocus = remember { FocusRequester() }
    LaunchedEffect(error) {
        withFrameNanos { }
        withFrameNanos { }
        runCatching { retryFocus.requestFocus() }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(PlayerPalette.ModalBackdrop),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .widthIn(min = 480.dp, max = 680.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(PlayerPalette.SurfaceCard)
                .border(1.dp, Color(0x55EF4444), RoundedCornerShape(20.dp))
                .padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = PlayerPalette.LiveBadge,
                    modifier = Modifier.size(28.dp)
                )
                Text(
                    text = error.title,
                    color = PlayerPalette.TextPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(text = error.detail, color = PlayerPalette.TextSecondary, fontSize = 15.sp)
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OsdActionButton(
                    label = "Retry",
                    icon = Icons.Rounded.Refresh,
                    onClick = onRetry,
                    modifier = Modifier.focusRequester(retryFocus),
                    isAccent = true
                )
                if (error.canSwitchFormat && error.fallbackFormat != null) {
                    OsdActionButton(
                        label = "Try ${PlaybackFallback.shortFormatName(error.fallbackFormat)}",
                        icon = Icons.Rounded.SwapHoriz,
                        onClick = onSwitchFormat
                    )
                }
                OsdActionButton(
                    label = "Open in VLC",
                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                    onClick = onOpenInVlc
                )
                OsdActionButton(
                    label = "Back",
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    onClick = onBack
                )
            }
        }
    }
}

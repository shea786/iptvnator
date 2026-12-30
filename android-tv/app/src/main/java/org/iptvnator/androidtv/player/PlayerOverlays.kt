package org.iptvnator.androidtv.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.StreamFormat

internal object PlayerPalette {
    val ScrimTop = Color(0xCC06090F)
    val ScrimBottom = Color(0xE606090F)
    val ModalBackdrop = Color(0xB804070C)
    val SurfaceCard = Color(0xF2121822)
    val ButtonIdle = Color(0xCC1E293B)
    val ButtonFocused = Color(0xFF0EA5E9)
    val ButtonActive = Color(0xFF0C4A6E)
    val Accent = Color(0xFF38BDF8)
    val LiveBadge = Color(0xFFEF4444)
    val Favorite = Color(0xFFFACC15)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFFCBD5E1)
    val FocusRing = Color(0xFFFFFFFF)
}

@Composable
internal fun OsdActionButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isAccent: Boolean = false,
    enabled: Boolean = true,
    iconTint: Color? = null
) {
    val shape = RoundedCornerShape(10.dp)
    var isFocused by remember { mutableStateOf(false) }
    val contentFg = if (!enabled) Color(0x88CBD5E1) else PlayerPalette.TextPrimary
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.onFocusChanged { isFocused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (isAccent) PlayerPalette.ButtonActive else PlayerPalette.ButtonIdle,
            contentColor = PlayerPalette.TextPrimary,
            focusedContainerColor = PlayerPalette.ButtonFocused,
            focusedContentColor = Color.White,
            pressedContainerColor = PlayerPalette.Accent,
            disabledContainerColor = Color(0x661E293B),
            disabledContentColor = Color(0x88CBD5E1)
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(2.dp, PlayerPalette.FocusRing), shape = shape)
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (isFocused) Color.White else (iconTint ?: contentFg),
                modifier = Modifier.size(16.dp)
            )
            Text(
                label,
                color = if (isFocused) Color.White else contentFg,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun StatusBadge(
    text: String,
    background: Color,
    modifier: Modifier = Modifier,
    textColor: Color = Color.White
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(background)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(text, color = textColor, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
internal fun ChannelZapBanner(
    channelNumber: Int,
    title: String,
    format: StreamFormat,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(PlayerPalette.SurfaceCard)
            .border(1.dp, Color(0x44FFFFFF), RoundedCornerShape(14.dp))
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        StatusBadge("LIVE", PlayerPalette.LiveBadge)
        if (channelNumber > 0) {
            Text(channelNumber.toString(), color = PlayerPalette.Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Text(
            text = title,
            color = PlayerPalette.TextPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        StatusBadge(PlaybackFallback.shortFormatName(format), Color(0xFF334155))
    }
}

@Composable
internal fun LiveChannelDrawer(
    channels: List<CatalogueItem>,
    currentIndex: Int,
    onSelect: (CatalogueItem, Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    val targetIndex = currentIndex.coerceIn(0, (channels.size - 1).coerceAtLeast(0))

    LaunchedEffect(channels.size, currentIndex) {
        if (channels.isNotEmpty()) {
            listState.scrollToItem(targetIndex)
        }
        withFrameNanos { }
        withFrameNanos { }
        runCatching { focusRequester.requestFocus() }
    }

    Box(modifier = modifier.fillMaxSize().background(Color(0x66000000))) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(360.dp)
                .background(PlayerPalette.SurfaceCard)
                .border(1.dp, Color(0x33FFFFFF))
                .padding(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.LiveTv, null, tint = PlayerPalette.Accent, modifier = Modifier.size(20.dp))
                    Text("Channels (${channels.size})", color = PlayerPalette.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
                OsdActionButton(
                    label = "Close",
                    icon = Icons.Rounded.Close,
                    onClick = onDismiss,
                    modifier = if (channels.isEmpty()) Modifier.focusRequester(focusRequester) else Modifier
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            if (channels.isEmpty()) {
                Text(
                    text = "No channels available.",
                    color = PlayerPalette.TextSecondary,
                    fontSize = 15.sp,
                    modifier = Modifier.padding(top = 12.dp)
                )
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(channels, key = { idx, item -> "${item.id}:$idx" }) { index, item ->
                        val isCurrent = index == currentIndex
                        val shape = RoundedCornerShape(10.dp)
                        Surface(
                            onClick = { onSelect(item, index) },
                            modifier = Modifier.fillMaxWidth().then(if (index == targetIndex) Modifier.focusRequester(focusRequester) else Modifier),
                            shape = ClickableSurfaceDefaults.shape(shape = shape),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = if (isCurrent) PlayerPalette.ButtonActive else Color(0x881E293B),
                                contentColor = PlayerPalette.TextPrimary,
                                focusedContainerColor = PlayerPalette.ButtonFocused,
                                focusedContentColor = Color.White
                            ),
                            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
                            border = ClickableSurfaceDefaults.border(
                                focusedBorder = Border(BorderStroke(2.dp, PlayerPalette.FocusRing), shape = shape)
                            )
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = (index + 1).toString().padStart(3, '0'),
                                    color = if (isCurrent) PlayerPalette.Accent else PlayerPalette.TextSecondary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = item.name,
                                    color = PlayerPalette.TextPrimary,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isCurrent) {
                                    Icon(Icons.Rounded.PlayArrow, "Now playing", tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

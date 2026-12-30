package org.iptvnator.androidtv.ui.navigation

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

enum class TvDestination(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Rounded.Home),
    LIVE("Live TV", Icons.Rounded.LiveTv),
    MOVIES("Movies", Icons.Rounded.Movie),
    SERIES("Series", Icons.Rounded.Tv),
    SEARCH("Search", Icons.Rounded.Search),
    FAVORITES("Favorites", Icons.Rounded.Favorite),
    SETTINGS("Settings", Icons.Rounded.Settings)
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvShell(
    selected: TvDestination,
    onSelect: (TvDestination) -> Unit,
    connectionSummary: String,
    isConnected: Boolean,
    railFocusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    onRailFocusChanged: (Boolean) -> Unit = {},
    content: @Composable () -> Unit
) {
    val palette = LocalTvPalette.current
    var isRailFocused by remember { mutableStateOf(false) }
    val railWidth by animateDpAsState(
        targetValue = if (isRailFocused) 212.dp else 72.dp,
        animationSpec = tween(durationMillis = 180),
        label = "railWidth"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 73.dp)
                .focusProperties {
                    exit = { direction ->
                        when (direction) {
                            FocusDirection.Up, FocusDirection.Down, FocusDirection.Right -> FocusRequester.Cancel
                            else -> FocusRequester.Default
                        }
                    }
                }
                .focusGroup()
        ) {
            content()
        }
        Row(
            modifier = Modifier
                .zIndex(1f)
                .fillMaxHeight()
        ) {
            Column(
                modifier = Modifier
                    .width(railWidth)
                    .fillMaxHeight()
                    .background(palette.surface.copy(alpha = if (isRailFocused) 0.98f else 1f))
                    .focusProperties {
                        enter = { railFocusRequester }
                        exit = { direction ->
                            when (direction) {
                                FocusDirection.Up, FocusDirection.Down, FocusDirection.Left -> FocusRequester.Cancel
                                else -> FocusRequester.Default
                            }
                        }
                    }
                    .focusGroup()
                    .onFocusChanged {
                        isRailFocused = it.hasFocus
                        onRailFocusChanged(it.hasFocus)
                    }
                    .padding(vertical = 18.dp, horizontal = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RailBrandHeader(
                    expanded = isRailFocused,
                    isConnected = isConnected,
                    summary = connectionSummary
                )
                Spacer(modifier = Modifier.height(10.dp))
                TvDestination.entries.forEach { destination ->
                    val isSelected = destination == selected
                    RailNavItem(
                        destination = destination,
                        expanded = isRailFocused,
                        selected = isSelected,
                        modifier = if (isSelected) Modifier.focusRequester(railFocusRequester) else Modifier,
                        onClick = { onSelect(destination) }
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                if (isRailFocused) {
                    Text(
                        text = "OK to open · Right to browse",
                        fontSize = 12.sp,
                        color = palette.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )
                }
            }
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(palette.borderSubtle.copy(alpha = if (isRailFocused) 0.95f else 0.6f))
            )
        }
    }
}

@Composable
private fun RailBrandHeader(
    expanded: Boolean,
    isConnected: Boolean,
    summary: String
) {
    val palette = LocalTvPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (expanded) Arrangement.Start else Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(palette.accent),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "TV",
                fontSize = 14.sp,
                fontWeight = FontWeight.ExtraBold,
                color = palette.onAccent
            )
        }
        if (expanded) {
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "IPTVnator TV",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary,
                    maxLines = 1
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (isConnected) palette.success else palette.warning)
                    )
                    Text(
                        text = summary,
                        fontSize = 12.sp,
                        color = palette.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun RailNavItem(
    destination: TvDestination,
    expanded: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTvPalette.current
    val shape = RoundedCornerShape(10.dp)
    Surface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp),
        shape = ClickableSurfaceDefaults.shape(shape = shape, focusedShape = shape, pressedShape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) palette.accent.copy(alpha = 0.16f) else Color.Transparent,
            contentColor = if (selected) palette.accent else palette.textSecondary,
            focusedContainerColor = palette.surfaceFocused,
            focusedContentColor = palette.textPrimary,
            pressedContainerColor = palette.accent.copy(alpha = 0.28f),
            pressedContentColor = palette.textPrimary
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f, pressedScale = 0.98f),
        border = ClickableSurfaceDefaults.border(
            border = Border.None,
            focusedBorder = Border(BorderStroke(3.dp, palette.focus), shape = shape)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (expanded) 10.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (expanded) Arrangement.Start else Arrangement.Center
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .height(22.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(palette.accent)
                )
                Spacer(modifier = Modifier.width(if (expanded) 10.dp else 4.dp))
            }
            Icon(
                imageVector = destination.icon,
                contentDescription = destination.label,
                modifier = Modifier.size(22.dp)
            )
            if (expanded) {
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = destination.label,
                    fontSize = 15.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

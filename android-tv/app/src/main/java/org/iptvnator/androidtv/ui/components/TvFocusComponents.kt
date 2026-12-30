package org.iptvnator.androidtv.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Glow
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TvFocusableCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    shape: Shape = RoundedCornerShape(12.dp),
    containerColor: Color = LocalTvPalette.current.surface,
    focusedContainerColor: Color = LocalTvPalette.current.surfaceFocused,
    focusedScale: Float = 1.04f,
    onFocusChanged: ((Boolean) -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val palette = LocalTvPalette.current
    val baseBorder = if (selected) {
        Border(BorderStroke(2.dp, palette.accent), shape = shape)
    } else {
        Border(BorderStroke(1.dp, palette.borderSubtle.copy(alpha = 0.7f)), shape = shape)
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = if (onFocusChanged != null) {
            modifier.onFocusChanged { onFocusChanged(it.isFocused) }
        } else {
            modifier
        },
        shape = ClickableSurfaceDefaults.shape(shape = shape, focusedShape = shape, pressedShape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) palette.surfaceElevated else containerColor,
            contentColor = palette.textPrimary,
            focusedContainerColor = focusedContainerColor,
            focusedContentColor = palette.textPrimary,
            pressedContainerColor = palette.accent.copy(alpha = 0.28f),
            pressedContentColor = palette.textPrimary,
            disabledContainerColor = containerColor.copy(alpha = 0.5f),
            disabledContentColor = palette.textMuted
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = focusedScale, pressedScale = 0.98f),
        border = ClickableSurfaceDefaults.border(
            border = baseBorder,
            focusedBorder = Border(BorderStroke(3.dp, palette.focus), shape = shape),
            pressedBorder = Border(BorderStroke(3.dp, palette.accent), shape = shape)
        ),
        glow = ClickableSurfaceDefaults.glow(
            focusedGlow = Glow(elevationColor = palette.focus.copy(alpha = 0.35f), elevation = 12.dp)
        ),
        content = content
    )
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TvActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    primary: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
) {
    val palette = LocalTvPalette.current
    val shape = RoundedCornerShape(10.dp)
    var isFocused by remember { mutableStateOf(false) }
    val baseBg = when {
        primary -> palette.accent
        danger -> palette.danger.copy(alpha = 0.2f)
        else -> palette.surfaceElevated
    }
    val baseFg = when {
        primary -> palette.onAccent
        danger -> palette.danger
        else -> palette.textPrimary
    }
    val focusedBg = when {
        primary -> palette.focus
        danger -> palette.danger
        else -> palette.surfaceFocused
    }
    val focusedFg = if (primary || danger) palette.onAccent else palette.textPrimary
    val labelColor = when {
        !enabled -> palette.textMuted
        isFocused -> focusedFg
        else -> baseFg
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.onFocusChanged { isFocused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(shape = shape, focusedShape = shape, pressedShape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = baseBg,
            contentColor = baseFg,
            focusedContainerColor = focusedBg,
            focusedContentColor = focusedFg,
            pressedContainerColor = palette.accent,
            pressedContentColor = palette.onAccent,
            disabledContainerColor = palette.surface.copy(alpha = 0.6f),
            disabledContentColor = palette.textMuted
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f, pressedScale = 0.97f),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                BorderStroke(
                    1.dp,
                    when {
                        !enabled -> palette.borderSubtle.copy(alpha = 0.5f)
                        primary -> palette.accent
                        danger -> palette.danger.copy(alpha = 0.6f)
                        else -> palette.borderSubtle
                    }
                ),
                shape = shape
            ),
            focusedBorder = Border(BorderStroke(3.dp, palette.focus), shape = shape),
            disabledBorder = Border(BorderStroke(1.dp, palette.borderSubtle.copy(alpha = 0.4f)), shape = shape)
        ),
        glow = ClickableSurfaceDefaults.glow(
            focusedGlow = Glow(elevationColor = palette.focus.copy(alpha = 0.3f), elevation = 10.dp)
        )
    ) {
        Row(
            modifier = Modifier.padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = labelColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                text = label,
                color = labelColor,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TvChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    dotColor: Color? = null
) {
    val palette = LocalTvPalette.current
    val shape = RoundedCornerShape(999.dp)
    var isFocused by remember { mutableStateOf(false) }
    val fgColor = when {
        selected -> palette.onAccent
        isFocused -> palette.textPrimary
        else -> palette.textSecondary
    }
    Surface(
        onClick = onClick,
        modifier = modifier.onFocusChanged { isFocused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(shape = shape, focusedShape = shape, pressedShape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) palette.accent else palette.surfaceElevated,
            contentColor = if (selected) palette.onAccent else palette.textSecondary,
            focusedContainerColor = if (selected) palette.focus else palette.surfaceFocused,
            focusedContentColor = if (selected) palette.onAccent else palette.textPrimary,
            pressedContainerColor = palette.accent,
            pressedContentColor = palette.onAccent
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f, pressedScale = 0.97f),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                BorderStroke(1.dp, if (selected) palette.accent else palette.borderSubtle),
                shape = shape
            ),
            focusedBorder = Border(BorderStroke(3.dp, palette.focus), shape = shape)
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (dotColor != null) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(dotColor)
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            if (icon != null) {
                Icon(imageVector = icon, contentDescription = null, tint = fgColor, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = label,
                color = fgColor,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

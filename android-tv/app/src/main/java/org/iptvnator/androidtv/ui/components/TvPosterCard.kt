package org.iptvnator.androidtv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

@Composable
fun PosterCard(
    title: String,
    imageUrl: String,
    kind: CatalogueKind,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    rating: String = "",
    badge: String = "",
    isFavorite: Boolean = false,
    progressFraction: Float? = null,
    cardWidth: Dp = 142.dp,
    aspectRatio: Float = 2f / 3f,
    onFocusChanged: ((Boolean) -> Unit)? = null
) {
    val palette = LocalTvPalette.current
    val widthMod = if (cardWidth == Dp.Unspecified) modifier else modifier.width(cardWidth)
    val fallbackIcon = when (kind) {
        CatalogueKind.LIVE -> Icons.Rounded.LiveTv
        CatalogueKind.MOVIE -> Icons.Rounded.Movie
        CatalogueKind.SERIES -> Icons.Rounded.Tv
    }
    TvFocusableCard(
        onClick = onClick,
        modifier = widthMod,
        onFocusChanged = onFocusChanged,
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspectRatio)
                    .background(palette.surfaceElevated)
            ) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = fallbackIcon,
                        contentDescription = null,
                        tint = palette.textMuted.copy(alpha = 0.5f),
                        modifier = Modifier.size(34.dp)
                    )
                }
                if (imageUrl.isNotBlank()) {
                    AsyncImage(
                        model = imageUrl,
                        contentDescription = title,
                        contentScale = if (kind == CatalogueKind.LIVE) ContentScale.Fit else ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (kind == CatalogueKind.LIVE) Modifier.padding(12.dp) else Modifier)
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f))
                            )
                        )
                )
                if (badge.isNotBlank()) {
                    TvBadge(
                        text = badge,
                        modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                    )
                }
                if (isFavorite || rating.isNotBlank()) {
                    Row(
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (rating.isNotBlank() && rating != "0") {
                            TvBadge(
                                text = rating,
                                background = Color.Black.copy(alpha = 0.78f),
                                contentColor = Color.White
                            )
                        }
                        if (isFavorite) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color.Black.copy(alpha = 0.72f))
                                    .padding(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Star,
                                    contentDescription = "Favorite",
                                    tint = palette.warning,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }
                if (progressFraction != null && progressFraction > 0.01f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .align(Alignment.BottomCenter)
                            .background(Color.White.copy(alpha = 0.25f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progressFraction.coerceIn(0f, 1f))
                                .height(4.dp)
                                .background(palette.accent)
                        )
                    }
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = title,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.textPrimary,
                    maxLines = 2,
                    minLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        fontSize = 13.sp,
                        color = palette.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun TvBadge(
    text: String,
    modifier: Modifier = Modifier,
    background: Color = LocalTvPalette.current.accent.copy(alpha = 0.88f),
    contentColor: Color = LocalTvPalette.current.onAccent
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(background)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            maxLines = 1
        )
    }
}

@Composable
fun TvSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    count: Int? = null
) {
    val palette = LocalTvPalette.current
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = title,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.textPrimary
        )
        if (count != null && count > 0) {
            TvBadge(
                text = count.toString(),
                background = palette.surfaceElevated,
                contentColor = palette.textSecondary
            )
        }
    }
}

@Composable
fun TvLoadingIndicator(label: String, modifier: Modifier = Modifier) {
    val palette = LocalTvPalette.current
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator(
            color = palette.accent,
            strokeWidth = 3.dp,
            modifier = Modifier.size(34.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(text = label, fontSize = 15.sp, color = palette.textSecondary)
    }
}

@Composable
fun TvStatusMessage(
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    retryLabel: String? = null,
    onRetry: (() -> Unit)? = null,
    retryButtonModifier: Modifier = Modifier
) {
    val palette = LocalTvPalette.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(palette.surface)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(text = title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
        if (detail.isNotBlank()) {
            Text(text = detail, fontSize = 15.sp, color = palette.textSecondary)
        }
        if (retryLabel != null && onRetry != null) {
            Spacer(modifier = Modifier.height(4.dp))
            TvActionButton(
                label = retryLabel,
                icon = Icons.Rounded.Refresh,
                primary = true,
                onClick = onRetry,
                modifier = retryButtonModifier
            )
        }
    }
}

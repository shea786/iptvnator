package org.iptvnator.androidtv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.ui.components.TvActionButton
import org.iptvnator.androidtv.ui.components.TvBadge
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

data class HeroBannerData(
    val title: String,
    val badge: String,
    val metadata: String,
    val imageUrl: String = "",
    val progressFraction: Float? = null,
    val item: CatalogueItem? = null
)

@Composable
fun HomeHeroBanner(
    data: HeroBannerData,
    onPrimaryAction: () -> Unit,
    onBrowseLive: () -> Unit,
    modifier: Modifier = Modifier,
    primaryButtonModifier: Modifier = Modifier,
    onPrimaryFocusChanged: ((Boolean) -> Unit)? = null
) {
    val palette = LocalTvPalette.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(188.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(palette.surface)
    ) {
        if (data.imageUrl.isNotBlank()) {
            AsyncImage(
                model = data.imageUrl,
                contentDescription = data.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            listOf(palette.surfaceElevated, palette.background)
                        )
                    )
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0f to palette.background.copy(alpha = 0.96f),
                        0.55f to palette.background.copy(alpha = 0.78f),
                        1f to palette.background.copy(alpha = 0.25f)
                    )
                )
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, palette.background.copy(alpha = 0.85f))
                    )
                )
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .widthIn(max = 560.dp)
                .padding(horizontal = 24.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TvBadge(text = data.badge)
                if (data.metadata.isNotBlank()) {
                    Text(
                        text = data.metadata,
                        fontSize = 14.sp,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                text = data.title,
                fontSize = 28.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.Bold,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (data.progressFraction != null && data.progressFraction > 0.01f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.55f)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White.copy(alpha = 0.2f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(data.progressFraction.coerceIn(0f, 1f))
                            .height(4.dp)
                            .background(palette.accent)
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val primaryLabel = when (data.item?.kind) {
                    CatalogueKind.LIVE -> "Watch Live"
                    CatalogueKind.MOVIE, CatalogueKind.SERIES -> "Open Details"
                    null -> "Explore"
                }
                TvActionButton(
                    label = primaryLabel,
                    icon = Icons.Rounded.PlayArrow,
                    primary = true,
                    onClick = onPrimaryAction,
                    modifier = if (onPrimaryFocusChanged != null) {
                        primaryButtonModifier.onFocusChanged { onPrimaryFocusChanged(it.isFocused) }
                    } else {
                        primaryButtonModifier
                    }
                )
                TvActionButton(
                    label = "Browse Live TV",
                    icon = Icons.Rounded.LiveTv,
                    onClick = onBrowseLive
                )
            }
        }
    }
}

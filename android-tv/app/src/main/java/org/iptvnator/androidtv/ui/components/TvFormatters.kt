package org.iptvnator.androidtv.ui.components

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.FavoriteItem
import org.iptvnator.androidtv.core.model.HistoryItem
import org.iptvnator.androidtv.core.model.PlaybackProgress
import org.iptvnator.androidtv.core.model.PlaybackTarget
import org.iptvnator.androidtv.core.network.UrlRedactor

fun formatDurationMs(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalSeconds = ms / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

fun formatEpochClock(epochSec: Long): String {
    if (epochSec <= 0L) return "--:--"
    val formatter = SimpleDateFormat("HH:mm", Locale.getDefault())
    return formatter.format(Date(epochSec * 1000L))
}

fun redactUrlForUi(rawUrl: String): String {
    if (rawUrl.isBlank()) return ""
    return UrlRedactor.redact(rawUrl.trim())
}

fun redactErrorMessage(message: String?): String {
    val clean = message?.trim().orEmpty()
    if (clean.isBlank()) return "Unable to reach the server. Check the URL and network connection."
    return UrlRedactor.redact(clean).take(260)
}

fun kindLabel(kind: CatalogueKind): String = when (kind) {
    CatalogueKind.LIVE -> "Live TV"
    CatalogueKind.MOVIE -> "Movie"
    CatalogueKind.SERIES -> "Series"
}

fun progressKey(sourceId: String, kind: CatalogueKind, itemId: String): String =
    "$sourceId:${kind.apiValue}:$itemId"

fun CatalogueItem.toPlaybackTarget(
    sourceId: String,
    startPositionMs: Long = 0L
): PlaybackTarget = PlaybackTarget(
    sourceId = sourceId,
    itemId = id,
    title = name,
    kind = kind,
    imageUrl = imageUrl,
    containerExtension = containerExtension.ifBlank { "mp4" },
    startPositionMs = startPositionMs,
    directUrl = directUrl
)

fun FavoriteItem.toCatalogueItem(): CatalogueItem = CatalogueItem(
    id = itemId,
    name = name,
    kind = kind,
    categoryId = categoryId,
    imageUrl = imageUrl,
    containerExtension = containerExtension.ifBlank { "mp4" },
    directUrl = directUrl
)

fun HistoryItem.toCatalogueItem(): CatalogueItem = CatalogueItem(
    id = if (kind == CatalogueKind.SERIES && seriesId.isNotBlank()) seriesId else itemId,
    name = name,
    kind = kind,
    imageUrl = imageUrl,
    containerExtension = containerExtension.ifBlank { "mp4" },
    directUrl = directUrl
)

fun PlaybackProgress.toCatalogueItem(): CatalogueItem = CatalogueItem(
    id = if (kind == CatalogueKind.SERIES && seriesId.isNotBlank()) seriesId else itemId,
    name = name.ifBlank { itemId },
    kind = kind,
    imageUrl = imageUrl,
    containerExtension = containerExtension.ifBlank { "mp4" },
    directUrl = directUrl
)

fun PlaybackProgress.toPlaybackTarget(resume: Boolean = true): PlaybackTarget = PlaybackTarget(
    sourceId = sourceId,
    itemId = itemId,
    title = name.ifBlank { itemId },
    kind = kind,
    imageUrl = imageUrl,
    containerExtension = containerExtension.ifBlank { "mp4" },
    seriesId = seriesId,
    startPositionMs = if (resume && !isFinished) positionMs else 0L,
    directUrl = directUrl
)

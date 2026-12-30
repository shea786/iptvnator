package org.iptvnator.androidtv.player

import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.StreamFormat
import java.net.URI
import java.util.Locale

object PlaybackFallback {
    const val MIN_RESUME_POSITION_MS: Long = 5_000L
    const val MAX_RESUME_FRACTION: Double = 0.95

    fun nextFallbackFormat(
        current: StreamFormat,
        kind: CatalogueKind,
        alreadyTried: Boolean,
        autoFallbackEnabled: Boolean
    ): StreamFormat? {
        if (kind != CatalogueKind.LIVE) return null
        if (!autoFallbackEnabled || alreadyTried) return null
        return current.toggled()
    }

    fun clampSeekPosition(targetMs: Long, durationMs: Long): Long {
        if (durationMs <= 0L) return 0L
        return targetMs.coerceIn(0L, durationMs)
    }

    fun formatDurationMs(ms: Long): String {
        val safeSeconds = (ms.coerceAtLeast(0L)) / 1_000L
        val hours = safeSeconds / 3_600L
        val minutes = (safeSeconds % 3_600L) / 60L
        val seconds = safeSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun shouldResumePosition(startPositionMs: Long, durationMs: Long): Boolean {
        if (startPositionMs < MIN_RESUME_POSITION_MS) return false
        if (durationMs > 0L && startPositionMs >= (durationMs * MAX_RESUME_FRACTION).toLong()) {
            return false
        }
        return true
    }

    fun isHlsUrl(url: String): Boolean {
        val pathOnly = url.substringBefore('?').substringBefore('#')
        return pathOnly.endsWith(".m3u8", ignoreCase = true) ||
            url.contains("m3u8", ignoreCase = true)
    }

    fun redactStreamUrl(url: String): String {
        if (url.isBlank()) return "<redacted>"
        return runCatching {
            val uri = URI(url.trim())
            val scheme = uri.scheme?.takeIf { it.isNotBlank() } ?: return "<redacted>"
            val host = uri.host?.takeIf { it.isNotBlank() } ?: return "<redacted>"
            val portPart = if (uri.port > 0) ":${uri.port}" else ""
            "$scheme://$host$portPart/<redacted>"
        }.getOrDefault("<redacted>")
    }

    fun shortFormatName(format: StreamFormat): String = when (format) {
        StreamFormat.HLS -> "HLS"
        StreamFormat.TS -> "MPEG-TS"
    }
}

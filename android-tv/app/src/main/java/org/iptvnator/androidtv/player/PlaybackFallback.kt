package org.iptvnator.androidtv.player

import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.StreamFormat
import java.net.URI
import java.util.Locale

internal class LiveRecoveryWindow(
    private val maxAttempts: Int = 3,
    private val windowMs: Long = 60_000L
) {
    private val timestamps = ArrayDeque<Long>()

    fun tryRecordAttempt(nowMs: Long): Boolean {
        val cutoff = nowMs - windowMs
        while (timestamps.isNotEmpty() && timestamps.first() < cutoff) {
            timestamps.removeFirst()
        }
        if (timestamps.size >= maxAttempts) return false
        timestamps.addLast(nowMs)
        return true
    }

    fun reset() {
        timestamps.clear()
    }
}

object PlaybackFallback {
    const val MIN_RESUME_POSITION_MS: Long = 5_000L
    const val MAX_RESUME_FRACTION: Double = 0.95

    private val hlsQueryParamPattern = Regex(
        "(?i)(?:^|&)(?:format|type|output|ext)=(?:m3u8|hls)(?:&|$)"
    )

    fun supportsFormatSwitch(kind: CatalogueKind, directUrl: String): Boolean =
        kind == CatalogueKind.LIVE && directUrl.isBlank()

    fun nextFallbackFormat(
        current: StreamFormat,
        kind: CatalogueKind,
        alreadyTried: Boolean,
        autoFallbackEnabled: Boolean,
        canSwitchFormat: Boolean = true
    ): StreamFormat? {
        if (kind != CatalogueKind.LIVE || !canSwitchFormat) return null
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
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        val withoutFragment = trimmed.substringBefore('#')
        val pathOnly = withoutFragment.substringBefore('?')
        if (pathOnly.endsWith(".m3u8", ignoreCase = true)) return true
        val query = withoutFragment.substringAfter('?', missingDelimiterValue = "")
        return query.isNotEmpty() && hlsQueryParamPattern.containsMatchIn(query)
    }

    fun isExtensionlessStreamUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        val withoutQuery = trimmed.substringBefore('#').substringBefore('?')
        val afterScheme = if (withoutQuery.contains("://")) {
            withoutQuery.substringAfter("://")
        } else {
            withoutQuery
        }
        val path = afterScheme.substringAfter('/', missingDelimiterValue = "")
        val lastSegment = path.substringAfterLast('/')
        if (lastSegment.isEmpty()) return true
        val dotIdx = lastSegment.lastIndexOf('.')
        return dotIdx <= 0 || dotIdx == lastSegment.lastIndex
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

package org.iptvnator.androidtv.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class CatalogueKind(val apiValue: String) {
    LIVE("live"),
    MOVIE("movie"),
    SERIES("series");

    companion object {
        fun fromApi(value: String): CatalogueKind =
            entries.firstOrNull { it.apiValue.equals(value, ignoreCase = true) } ?: LIVE
    }
}

@Serializable
enum class CatalogueSort(val apiValue: String, val label: String) {
    RECENT("recent", "Recent"),
    TITLE("title", "Title"),
    PROVIDER("provider", "Provider order")
}

@Serializable
enum class StreamFormat(val apiValue: String, val label: String) {
    HLS("m3u8", "HLS (.m3u8)"),
    TS("ts", "MPEG-TS (.ts)");

    fun toggled(): StreamFormat = if (this == HLS) TS else HLS
}

@Serializable
enum class VideoAspect(val label: String) {
    FIT("Fit"),
    FILL("Fill"),
    ZOOM("Zoom");

    fun next(): VideoAspect = entries[(ordinal + 1) % entries.size]
}

@Serializable
enum class PlayerBackend(val label: String) {
    MEDIA3("Built-in (Media3)"),
    VLC("External VLC")
}

@Serializable
enum class TvThemeId(val label: String) {
    GRAPHITE("Graphite"),
    CATPPUCCIN_MOCHA("Catppuccin Mocha"),
    NORD("Nord"),
    MIDNIGHT("Midnight")
}

@Serializable
data class ServerInstance(
    val instanceId: String,
    val service: String = "iptvnator",
    val apiVersion: Int = 1,
    val storage: String = "server",
    val auth: String = "none",
    val capabilities: Set<String> = emptySet()
) {
    val supportsCatalogue: Boolean get() = "xtream-catalogue-v1" in capabilities
    val supportsProfiles: Boolean get() = "profiles-v1" in capabilities
    val supportsFavorites: Boolean get() = "favorites-v1" in capabilities
    val supportsHistory: Boolean get() = "history-v1" in capabilities
    val supportsActivity: Boolean get() = "activity-v1" in capabilities
}

@Serializable
data class SourceSummary(
    val id: String,
    val title: String,
    val kind: String,
    val revision: String,
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val playlistUrl: String = "",
    val userAgent: String = ""
) {
    val isXtream: Boolean get() = kind.equals("xtream", ignoreCase = true)
    val isM3u: Boolean get() = kind.equals("m3u", ignoreCase = true)

    override fun toString(): String =
        "SourceSummary(id='$id', title='$title', kind='$kind', revision='$revision', serverUrl='${if (serverUrl.isNotBlank()) "***" else ""}', username='***', password='***')"
}

@Serializable
data class CatalogueCategory(
    val id: String,
    val name: String
)

@Serializable
data class CatalogueItem(
    val id: String,
    val name: String,
    val kind: CatalogueKind,
    val categoryId: String = "",
    val imageUrl: String = "",
    val containerExtension: String = "mp4",
    val rating: String = "",
    val added: String = "",
    val directUrl: String = ""
) {
    override fun toString(): String =
        "CatalogueItem(id='$id', name='$name', kind=$kind, categoryId='$categoryId', containerExtension='$containerExtension', rating='$rating', directUrl='${if (directUrl.isNotBlank()) "***" else ""}')"
}

@Serializable
data class CataloguePage(
    val categories: List<CatalogueCategory> = emptyList(),
    val items: List<CatalogueItem> = emptyList(),
    val page: Int = 0,
    val limit: Int = 40,
    val total: Int = 0,
    val revision: Long = 0L,
    val sourceEtag: String = ""
) {
    val hasMore: Boolean get() = (page + 1) * limit < total
}

@Serializable
data class VodDetails(
    val streamId: String,
    val name: String,
    val plot: String = "",
    val genre: String = "",
    val releaseDate: String = "",
    val rating: String = "",
    val duration: String = "",
    val posterUrl: String = "",
    val backdropUrl: String = "",
    val cast: String = "",
    val director: String = "",
    val containerExtension: String = "",
    val directSource: String = ""
)

@Serializable
data class SeasonInfo(
    val seasonNumber: Int,
    val name: String
)

@Serializable
data class EpisodeInfo(
    val id: String,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val title: String,
    val plot: String = "",
    val duration: String = "",
    val imageUrl: String = "",
    val containerExtension: String = "mp4",
    val directSource: String = ""
)

@Serializable
data class SeriesDetails(
    val seriesId: String,
    val name: String,
    val plot: String = "",
    val genre: String = "",
    val releaseDate: String = "",
    val rating: String = "",
    val posterUrl: String = "",
    val backdropUrl: String = "",
    val cast: String = "",
    val seasons: List<SeasonInfo> = emptyList(),
    val episodesBySeason: Map<Int, List<EpisodeInfo>> = emptyMap()
)

@Serializable
data class EpgEntry(
    val title: String,
    val description: String = "",
    val startEpochSec: Long = 0L,
    val endEpochSec: Long = 0L
) {
    fun progressFraction(nowEpochSec: Long): Float {
        val span = endEpochSec - startEpochSec
        if (span <= 0L) return 0f
        return ((nowEpochSec - startEpochSec).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    }
}

@Serializable
data class ProfileInfo(
    val id: String,
    val scope: String = "shared",
    val name: String,
    val colour: String = "#3b82f6",
    val hasPin: Boolean = false,
    val kids: Boolean = false,
    val sortOrder: Int = 0
)

@Serializable
data class FavoriteItem(
    val sourceId: String,
    val itemId: String,
    val kind: CatalogueKind,
    val name: String,
    val imageUrl: String = "",
    val containerExtension: String = "mp4",
    val categoryId: String = "",
    val addedAtMs: Long = 0L,
    val directUrl: String = ""
) {
    val compositeKey: String get() = "$sourceId:${kind.apiValue}:$itemId"
}

@Serializable
data class HistoryItem(
    val sourceId: String,
    val itemId: String,
    val kind: CatalogueKind,
    val name: String,
    val imageUrl: String = "",
    val containerExtension: String = "mp4",
    val seriesId: String = "",
    val watchedAtMs: Long = 0L,
    val directUrl: String = ""
) {
    val compositeKey: String get() = "$sourceId:${kind.apiValue}:$itemId"
}

@Serializable
data class PlaybackProgress(
    val sourceId: String,
    val itemId: String,
    val kind: CatalogueKind,
    val name: String = "",
    val imageUrl: String = "",
    val containerExtension: String = "mp4",
    val seriesId: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val directUrl: String = "",
    val watched: Boolean = false
) {
    val compositeKey: String get() = "$sourceId:${kind.apiValue}:$itemId"
    val fraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val isFinished: Boolean
        get() = watched || (durationMs > 0L && positionMs >= (durationMs * 0.90).toLong())
}

@Serializable
data class PlaybackTarget(
    val sourceId: String,
    val itemId: String,
    val title: String,
    val kind: CatalogueKind,
    val imageUrl: String = "",
    val containerExtension: String = "mp4",
    val seriesId: String = "",
    val startPositionMs: Long = 0L,
    val directUrl: String = ""
) {
    override fun toString(): String =
        "PlaybackTarget(sourceId='$sourceId', itemId='$itemId', title='$title', kind=$kind, containerExtension='$containerExtension', seriesId='$seriesId', startPositionMs=$startPositionMs, directUrl='${if (directUrl.isNotBlank()) "***" else ""}')"
}

@Serializable
data class AppSettings(
    val serverUrl: String = "",
    val accessToken: String = "",
    val activeSourceId: String = "",
    val activeProfileId: String = "default",
    val streamFormat: StreamFormat = StreamFormat.HLS,
    val videoAspect: VideoAspect = VideoAspect.FIT,
    val playerBackend: PlayerBackend = PlayerBackend.MEDIA3,
    val themeId: TvThemeId = TvThemeId.GRAPHITE,
    val autoFallbackFormat: Boolean = true,
    val hiddenCategories: Set<String> = emptySet()
) {
    override fun toString(): String =
        "AppSettings(serverUrl='$serverUrl', accessToken='${if (accessToken.isNotBlank()) "***" else ""}', activeSourceId='$activeSourceId', activeProfileId='$activeProfileId', streamFormat=$streamFormat, videoAspect=$videoAspect, playerBackend=$playerBackend, themeId=$themeId, autoFallbackFormat=$autoFallbackFormat)"
}

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data class Connecting(val serverUrl: String) : ConnectionState
    data class Connected(
        val serverUrl: String,
        val instance: ServerInstance,
        val activeSource: SourceSummary? = null
    ) : ConnectionState
    data class Error(val serverUrl: String, val message: String) : ConnectionState
}

package org.iptvnator.androidtv.core.storage

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import org.iptvnator.androidtv.core.model.AppSettings
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.CataloguePage
import org.iptvnator.androidtv.core.model.CatalogueSort
import org.iptvnator.androidtv.core.model.ConnectionState
import org.iptvnator.androidtv.core.model.EpgEntry
import org.iptvnator.androidtv.core.model.FavoriteItem
import org.iptvnator.androidtv.core.model.HistoryItem
import org.iptvnator.androidtv.core.model.PlaybackProgress
import org.iptvnator.androidtv.core.model.PlaybackTarget
import org.iptvnator.androidtv.core.model.ProfileInfo
import org.iptvnator.androidtv.core.model.SeriesDetails
import org.iptvnator.androidtv.core.model.ServerInstance
import org.iptvnator.androidtv.core.model.SourceSummary
import org.iptvnator.androidtv.core.model.StreamFormat
import org.iptvnator.androidtv.core.model.VodDetails

interface LibraryRepository {
    val settingsFlow: Flow<AppSettings>
    val connectionStateFlow: StateFlow<ConnectionState>
    val sourcesFlow: StateFlow<List<SourceSummary>>
    val profilesFlow: StateFlow<List<ProfileInfo>>
    val favoritesFlow: StateFlow<List<FavoriteItem>>
    val historyFlow: StateFlow<List<HistoryItem>>
    val progressMapFlow: StateFlow<Map<String, PlaybackProgress>>

    suspend fun currentSettings(): AppSettings
    suspend fun updateSettings(transform: (AppSettings) -> AppSettings)

    suspend fun connect(serverUrl: String, accessToken: String = ""): Result<ServerInstance>
    suspend fun disconnect()
    suspend fun loadSources(): Result<List<SourceSummary>>

    suspend fun loadCatalogPage(
        sourceId: String,
        kind: CatalogueKind,
        sort: CatalogueSort = CatalogueSort.PROVIDER,
        page: Int = 0,
        limit: Int = 40,
        query: String = "",
        categoryId: String = "",
        refresh: Boolean = false
    ): Result<CataloguePage>

    suspend fun loadVodDetails(sourceId: String, streamId: String): Result<VodDetails>
    suspend fun loadSeriesDetails(sourceId: String, seriesId: String): Result<SeriesDetails>
    suspend fun loadShortEpg(sourceId: String, streamId: String): Result<List<EpgEntry>>

    suspend fun buildStreamUrl(
        sourceId: String,
        target: PlaybackTarget,
        formatOverride: StreamFormat? = null
    ): Result<String>

    suspend fun loadProfiles(): Result<List<ProfileInfo>>
    suspend fun selectProfile(profileId: String, pin: String? = null): Result<ProfileInfo>

    suspend fun toggleFavorite(sourceId: String, item: CatalogueItem): Result<Boolean>
    fun isFavorite(sourceId: String, itemId: String, kind: CatalogueKind): Boolean
    suspend fun loadFavorites(sourceId: String): Result<List<FavoriteItem>>
    suspend fun loadHistory(sourceId: String): Result<List<HistoryItem>>
    suspend fun loadContinueWatching(sourceId: String): Result<List<PlaybackProgress>>

    suspend fun reportProgress(
        sourceId: String,
        target: PlaybackTarget,
        positionMs: Long,
        durationMs: Long
    )

    suspend fun recordHistory(sourceId: String, target: PlaybackTarget)
}

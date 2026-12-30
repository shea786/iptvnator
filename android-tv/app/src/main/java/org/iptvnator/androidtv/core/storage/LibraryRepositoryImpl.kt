package org.iptvnator.androidtv.core.storage

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.iptvnator.androidtv.core.model.AppSettings
import org.iptvnator.androidtv.core.model.CatalogueCategory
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
import org.iptvnator.androidtv.core.network.IptvnatorServerClient
import org.iptvnator.androidtv.core.network.M3uParser
import org.iptvnator.androidtv.core.network.SourceRevisionChangedException
import org.iptvnator.androidtv.core.network.UrlRedactor
import org.iptvnator.androidtv.core.network.XtreamDirectClient
import java.io.BufferedReader
import java.io.IOException
import java.io.StringReader

class LibraryRepositoryImpl internal constructor(
    private val preferences: AppPreferences,
    private val serverClient: IptvnatorServerClient,
    private val xtreamClient: XtreamDirectClient,
    private val ioDispatcher: CoroutineDispatcher
) : LibraryRepository {

    constructor(
        context: Context,
        preferences: AppPreferences,
        serverClient: IptvnatorServerClient = IptvnatorServerClient(),
        xtreamClient: XtreamDirectClient = XtreamDirectClient()
    ) : this(preferences, serverClient, xtreamClient, Dispatchers.IO)

    private val syncScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val localMutex = Mutex()
    private val cacheLock = Any()
    private val catalogCache = object : LinkedHashMap<CatalogKey, CacheEntry>(MAX_CACHE_PAGES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CatalogKey, CacheEntry>?): Boolean =
            size > MAX_CACHE_PAGES
    }
    private val m3uCache = mutableMapOf<String, M3uCacheEntry>()

    @Volatile private var localLoaded = false
    @Volatile private var currentInstance: ServerInstance? = null

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    private val _sources = MutableStateFlow<List<SourceSummary>>(emptyList())
    private val _profiles = MutableStateFlow<List<ProfileInfo>>(emptyList())
    private val _favorites = MutableStateFlow<List<FavoriteItem>>(emptyList())
    private val _history = MutableStateFlow<List<HistoryItem>>(emptyList())
    private val _progressMap = MutableStateFlow<Map<String, PlaybackProgress>>(emptyMap())

    override val settingsFlow: Flow<AppSettings> = preferences.settingsFlow
    override val connectionStateFlow: StateFlow<ConnectionState> = _connectionState.asStateFlow()
    override val sourcesFlow: StateFlow<List<SourceSummary>> = _sources.asStateFlow()
    override val profilesFlow: StateFlow<List<ProfileInfo>> = _profiles.asStateFlow()
    override val favoritesFlow: StateFlow<List<FavoriteItem>> = _favorites.asStateFlow()
    override val historyFlow: StateFlow<List<HistoryItem>> = _history.asStateFlow()
    override val progressMapFlow: StateFlow<Map<String, PlaybackProgress>> = _progressMap.asStateFlow()

    init {
        syncScope.launch { runCatching { ensureLocalLoaded() } }
    }

    override suspend fun currentSettings(): AppSettings = preferences.currentSettings()

    override suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        preferences.updateSettings(transform)
        val updated = preferences.currentSettings()
        val inst = currentInstance
        if (inst != null && updated.serverUrl.isNotBlank()) {
            val active = _sources.value.firstOrNull { it.id == updated.activeSourceId }
            _connectionState.value = ConnectionState.Connected(updated.serverUrl, inst, active)
        }
    }

    override suspend fun connect(serverUrl: String, accessToken: String): Result<ServerInstance> =
        withContext(ioDispatcher) {
            val trimmedToken = accessToken.trim()
            val normalizedUrl = try {
                UrlRedactor.normalizeServerUrl(serverUrl)
            } catch (e: Exception) {
                val msg = redactError(e, "Invalid server URL.")
                _connectionState.value = ConnectionState.Error(UrlRedactor.redact(serverUrl), msg)
                return@withContext Result.failure(IllegalArgumentException(msg))
            }
            _connectionState.value = ConnectionState.Connecting(normalizedUrl)
            try {
                ensureLocalLoaded()
                val instance = serverClient.getInstance(normalizedUrl, trimmedToken)
                currentInstance = instance
                clearCaches()
                preferences.updateSettings { it.copy(serverUrl = normalizedUrl, accessToken = trimmedToken) }
                val sources = serverClient.getSources(normalizedUrl, trimmedToken, instance.instanceId)
                _sources.value = sources
                val prevId = preferences.currentSettings().activeSourceId
                val activeSource = sources.firstOrNull { it.id == prevId } ?: sources.firstOrNull()
                if (activeSource?.id.orEmpty() != prevId) {
                    preferences.updateSettings { it.copy(activeSourceId = activeSource?.id.orEmpty()) }
                }
                _connectionState.value = ConnectionState.Connected(normalizedUrl, instance, activeSource)
                runCatching { loadProfiles() }
                if (activeSource != null) {
                    runCatching { loadFavorites(activeSource.id) }
                    runCatching { loadHistory(activeSource.id) }
                    runCatching { loadContinueWatching(activeSource.id) }
                }
                Result.success(instance)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = redactError(e, "Unable to connect to server.")
                _connectionState.value = ConnectionState.Error(normalizedUrl, msg)
                Result.failure(IOException(msg))
            }
        }

    override suspend fun disconnect() {
        currentInstance = null
        clearCaches()
        _sources.value = emptyList()
        _profiles.value = emptyList()
        preferences.clearServerState()
        _connectionState.value = ConnectionState.Disconnected
    }

    override suspend fun loadSources(): Result<List<SourceSummary>> = withContext(ioDispatcher) {
        runRedacted {
            val settings = preferences.currentSettings()
            require(settings.serverUrl.isNotBlank()) { "Not connected to a server." }
            val sources = serverClient.getSources(settings.serverUrl, settings.accessToken, instanceId())
            val prevRevisions = _sources.value.associate { it.id to it.revision }
            sources.forEach { src ->
                val oldRev = prevRevisions[src.id]
                if (oldRev != null && oldRev != src.revision) invalidateSource(src.id)
            }
            _sources.value = sources
            val active = sources.firstOrNull { it.id == settings.activeSourceId } ?: sources.firstOrNull()
            if (active != null && active.id != settings.activeSourceId) {
                preferences.updateSettings { it.copy(activeSourceId = active.id) }
            }
            currentInstance?.let { inst ->
                _connectionState.value = ConnectionState.Connected(settings.serverUrl, inst, active)
            }
            sources
        }
    }

    override suspend fun loadCatalogPage(
        sourceId: String,
        kind: CatalogueKind,
        sort: CatalogueSort,
        page: Int,
        limit: Int,
        query: String,
        categoryId: String,
        refresh: Boolean
    ): Result<CataloguePage> = withContext(ioDispatcher) {
        runRedacted {
            val settings = preferences.currentSettings()
            val source = resolveSource(sourceId)
            if (source.isM3u) {
                return@runRedacted loadM3uCatalogPage(source, settings, kind, sort, page, limit, query, categoryId, refresh)
            }
            if (refresh) invalidateSourceKind(sourceId, kind)
            val key = CatalogKey(sourceId, kind, sort, page, limit, query.trim(), categoryId)
            if (!refresh) {
                getCachedPage(key, source.revision)?.let { return@runRedacted it }
            }
            val result = try {
                serverClient.getCatalogPage(
                    settings.serverUrl, settings.accessToken, instanceId(), source.id,
                    source.revision, kind, sort, page, limit, query, categoryId, refresh
                )
            } catch (_: SourceRevisionChangedException) {
                invalidateSource(sourceId)
                val refreshed = loadSources().getOrThrow().firstOrNull { it.id == sourceId }
                    ?: throw IOException("Source no longer available.")
                serverClient.getCatalogPage(
                    settings.serverUrl, settings.accessToken, instanceId(), refreshed.id,
                    refreshed.revision, kind, sort, page, limit, query, categoryId, refresh
                )
            }
            val latestRev = _sources.value.firstOrNull { it.id == sourceId }?.revision ?: source.revision
            putCachedPage(key, result, latestRev)
            result
        }
    }

    override suspend fun loadVodDetails(sourceId: String, streamId: String): Result<VodDetails> =
        withContext(ioDispatcher) { runRedacted { xtreamClient.getVodInfo(resolveSource(sourceId), streamId) } }

    override suspend fun loadSeriesDetails(sourceId: String, seriesId: String): Result<SeriesDetails> =
        withContext(ioDispatcher) { runRedacted { xtreamClient.getSeriesInfo(resolveSource(sourceId), seriesId) } }

    override suspend fun loadShortEpg(sourceId: String, streamId: String): Result<List<EpgEntry>> =
        withContext(ioDispatcher) { runRedacted { xtreamClient.getShortEpg(resolveSource(sourceId), streamId) } }

    override suspend fun buildStreamUrl(
        sourceId: String,
        target: PlaybackTarget,
        formatOverride: StreamFormat?
    ): Result<String> = withContext(ioDispatcher) {
        runRedacted {
            if (target.directUrl.isNotBlank()) return@runRedacted target.directUrl.trim()
            val source = resolveSource(sourceId)
            if (source.isM3u) throw IOException("Direct stream URL is missing for M3U item.")
            val format = formatOverride ?: preferences.currentSettings().streamFormat
            xtreamClient.buildStreamUrl(source, target, format)
        }
    }

    override suspend fun loadProfiles(): Result<List<ProfileInfo>> = withContext(ioDispatcher) {
        runRedacted {
            val settings = preferences.currentSettings()
            if (settings.serverUrl.isBlank()) return@runRedacted emptyList()
            val list = serverClient.getProfiles(settings.serverUrl, settings.accessToken, instanceId())
            _profiles.value = list
            list
        }
    }

    override suspend fun selectProfile(profileId: String, pin: String?): Result<ProfileInfo> =
        withContext(ioDispatcher) {
            runRedacted {
                if (_profiles.value.isEmpty()) loadProfiles()
                val profile = _profiles.value.firstOrNull { it.id == profileId }
                    ?: throw IllegalArgumentException("Profile not found.")
                val settings = preferences.currentSettings()
                if (profile.hasPin) {
                    val code = pin?.trim().orEmpty()
                    require(code.isNotEmpty()) { "PIN is required for this profile." }
                    val unlocked = serverClient.unlockProfile(
                        settings.serverUrl, settings.accessToken, instanceId(), profile.id, code
                    )
                    if (!unlocked) throw IOException("Invalid profile PIN.")
                }
                preferences.updateSettings { it.copy(activeProfileId = profile.id) }
                if (settings.activeSourceId.isNotBlank()) {
                    syncScope.launch {
                        runCatching { loadFavorites(settings.activeSourceId) }
                        runCatching { loadHistory(settings.activeSourceId) }
                        runCatching { loadContinueWatching(settings.activeSourceId) }
                    }
                }
                profile
            }
        }

    override suspend fun toggleFavorite(sourceId: String, item: CatalogueItem): Result<Boolean> =
        withContext(ioDispatcher) {
            runRedacted {
                ensureLocalLoaded()
                val key = "$sourceId:${item.kind.apiValue}:${item.id}"
                val favItem = FavoriteItem(
                    sourceId = sourceId, itemId = item.id, kind = item.kind, name = item.name,
                    imageUrl = item.imageUrl, containerExtension = item.containerExtension,
                    categoryId = item.categoryId, addedAtMs = System.currentTimeMillis()
                )
                val added = localMutex.withLock {
                    val current = _favorites.value
                    val exists = current.any { it.compositeKey == key }
                    val updated = if (exists) current.filterNot { it.compositeKey == key } else listOf(favItem) + current
                    _favorites.value = updated
                    preferences.saveLocalFavorites(updated)
                    !exists
                }
                syncScope.launch {
                    val s = preferences.currentSettings()
                    if (s.serverUrl.isNotBlank() && instanceId().isNotBlank()) {
                        runCatching {
                            serverClient.pushFavoriteOperation(
                                s.serverUrl, s.accessToken, instanceId(), sourceId,
                                activeScope(s), preferences.getOrCreateDeviceId(), favItem, added
                            )
                        }
                    }
                }
                added
            }
        }

    override fun isFavorite(sourceId: String, itemId: String, kind: CatalogueKind): Boolean {
        val key = "$sourceId:${kind.apiValue}:$itemId"
        return _favorites.value.any { it.compositeKey == key }
    }

    override suspend fun loadFavorites(sourceId: String): Result<List<FavoriteItem>> = withContext(ioDispatcher) {
        runRedacted {
            ensureLocalLoaded()
            val s = preferences.currentSettings()
            val remote = if (s.serverUrl.isNotBlank() && instanceId().isNotBlank()) {
                runCatching {
                    serverClient.getFavorites(s.serverUrl, s.accessToken, instanceId(), sourceId, activeScope(s))
                }.getOrNull()
            } else null
            if (remote != null) {
                localMutex.withLock {
                    val localByKey = _favorites.value.associateBy { it.compositeKey }
                    val mergedSource = remote.map { rem ->
                        val local = localByKey[rem.compositeKey]
                        if (local == null) rem else rem.copy(
                            imageUrl = rem.imageUrl.ifBlank { local.imageUrl },
                            containerExtension = local.containerExtension.ifBlank { rem.containerExtension },
                            addedAtMs = if (rem.addedAtMs > 0L) rem.addedAtMs else local.addedAtMs
                        )
                    }
                    val otherSources = _favorites.value.filterNot { it.sourceId == sourceId }
                    val next = if (mergedSource.isEmpty() && localByKey.values.any { it.sourceId == sourceId }) {
                        _favorites.value
                    } else {
                        mergedSource + otherSources
                    }
                    _favorites.value = next
                    preferences.saveLocalFavorites(next)
                }
            }
            _favorites.value.filter { it.sourceId == sourceId }
        }
    }

    override suspend fun loadHistory(sourceId: String): Result<List<HistoryItem>> = withContext(ioDispatcher) {
        runRedacted {
            ensureLocalLoaded()
            val s = preferences.currentSettings()
            val remote = if (s.serverUrl.isNotBlank() && instanceId().isNotBlank()) {
                runCatching {
                    serverClient.getHistory(s.serverUrl, s.accessToken, instanceId(), sourceId, activeScope(s))
                }.getOrNull()
            } else null
            if (remote != null) {
                localMutex.withLock {
                    val mergedByKey = _history.value.associateBy { it.compositeKey }.toMutableMap()
                    remote.items.forEach { rem ->
                        val local = mergedByKey[rem.compositeKey]
                        val chosen = if (local == null || rem.watchedAtMs >= local.watchedAtMs) {
                            rem.copy(
                                imageUrl = rem.imageUrl.ifBlank { local?.imageUrl.orEmpty() },
                                containerExtension = local?.containerExtension ?: rem.containerExtension,
                                seriesId = rem.seriesId.ifBlank { local?.seriesId.orEmpty() }
                            )
                        } else local
                        mergedByKey[rem.compositeKey] = chosen
                    }
                    val next = mergedByKey.values.sortedByDescending { it.watchedAtMs }.take(MAX_HISTORY_ITEMS)
                    _history.value = next
                    preferences.saveLocalHistory(next)
                }
            }
            _history.value.filter { it.sourceId == sourceId }
        }
    }

    override suspend fun loadContinueWatching(sourceId: String): Result<List<PlaybackProgress>> =
        withContext(ioDispatcher) {
            runRedacted {
                ensureLocalLoaded()
                val s = preferences.currentSettings()
                val remote = if (s.serverUrl.isNotBlank() && instanceId().isNotBlank()) {
                    runCatching {
                        serverClient.getActivity(s.serverUrl, s.accessToken, instanceId(), sourceId, activeScope(s))
                    }.getOrNull()
                } else null
                if (remote != null) {
                    localMutex.withLock {
                        val merged = _progressMap.value.toMutableMap()
                        remote.forEach { rem ->
                            val local = merged[rem.compositeKey]
                            if (local == null || rem.updatedAtMs >= local.updatedAtMs) {
                                merged[rem.compositeKey] = rem.copy(
                                    imageUrl = rem.imageUrl.ifBlank { local?.imageUrl.orEmpty() },
                                    containerExtension = local?.containerExtension ?: rem.containerExtension
                                )
                            }
                        }
                        _progressMap.value = merged
                        preferences.saveLocalProgress(merged)
                    }
                }
                _progressMap.value.values
                    .filter { it.sourceId == sourceId && !it.isFinished && it.positionMs > 0L }
                    .sortedByDescending { it.updatedAtMs }
            }
        }

    override suspend fun reportProgress(sourceId: String, target: PlaybackTarget, positionMs: Long, durationMs: Long) {
        withContext(ioDispatcher) {
            ensureLocalLoaded()
            val progress = PlaybackProgress(
                sourceId = sourceId, itemId = target.itemId, kind = target.kind, name = target.title,
                imageUrl = target.imageUrl, containerExtension = target.containerExtension,
                seriesId = target.seriesId, positionMs = positionMs.coerceAtLeast(0L),
                durationMs = durationMs.coerceAtLeast(0L), updatedAtMs = System.currentTimeMillis()
            )
            localMutex.withLock {
                val next = _progressMap.value.toMutableMap().apply { put(progress.compositeKey, progress) }
                _progressMap.value = next
                preferences.saveLocalProgress(next)
            }
            syncScope.launch {
                val s = preferences.currentSettings()
                if (s.serverUrl.isNotBlank() && instanceId().isNotBlank()) {
                    runCatching {
                        serverClient.pushActivityOperation(
                            s.serverUrl, s.accessToken, instanceId(), sourceId,
                            activeScope(s), preferences.getOrCreateDeviceId(), progress
                        )
                    }
                }
            }
        }
    }

    override suspend fun recordHistory(sourceId: String, target: PlaybackTarget) {
        withContext(ioDispatcher) {
            ensureLocalLoaded()
            val entry = HistoryItem(
                sourceId = sourceId, itemId = target.itemId, kind = target.kind, name = target.title,
                imageUrl = target.imageUrl, containerExtension = target.containerExtension,
                seriesId = target.seriesId, watchedAtMs = System.currentTimeMillis()
            )
            localMutex.withLock {
                val next = (listOf(entry) + _history.value.filterNot { it.compositeKey == entry.compositeKey })
                    .take(MAX_HISTORY_ITEMS)
                _history.value = next
                preferences.saveLocalHistory(next)
            }
            syncScope.launch {
                val s = preferences.currentSettings()
                if (s.serverUrl.isNotBlank() && instanceId().isNotBlank()) {
                    runCatching {
                        serverClient.pushHistoryOperation(
                            s.serverUrl, s.accessToken, instanceId(), sourceId,
                            activeScope(s), preferences.getOrCreateDeviceId(), entry
                        )
                    }
                }
            }
        }
    }

    private suspend fun loadM3uCatalogPage(
        source: SourceSummary,
        settings: AppSettings,
        kind: CatalogueKind,
        sort: CatalogueSort,
        page: Int,
        limit: Int,
        query: String,
        categoryId: String,
        refresh: Boolean
    ): CataloguePage {
        val now = System.currentTimeMillis()
        val cached = if (refresh) null else synchronized(cacheLock) {
            m3uCache[source.id]?.takeIf { it.revision == source.revision && now - it.storedAtMs < CACHE_TTL_MS }
        }
        val (categories, items) = if (cached != null) {
            cached.categories to cached.items
        } else {
            val raw = when {
                source.playlistUrl.isNotBlank() -> serverClient.fetchRawText(source.playlistUrl)
                else -> serverClient.getSourceRawM3u(settings.serverUrl, settings.accessToken, instanceId(), source.id)
                    ?: throw IOException("M3U playlist content is unavailable.")
            }
            val parsed = M3uParser.parse(BufferedReader(StringReader(raw)), source.id)
            synchronized(cacheLock) {
                m3uCache[source.id] = M3uCacheEntry(source.revision, parsed.first, parsed.second, now)
            }
            parsed
        }
        return M3uParser.filterAndPaginate(categories, items, kind, sort, page, limit, query, categoryId)
    }

    private suspend fun ensureLocalLoaded() {
        if (localLoaded) return
        localMutex.withLock {
            if (localLoaded) return
            _favorites.value = preferences.loadLocalFavorites()
            _history.value = preferences.loadLocalHistory()
            _progressMap.value = preferences.loadLocalProgress()
            localLoaded = true
        }
    }

    private suspend fun resolveSource(sourceId: String): SourceSummary {
        _sources.value.firstOrNull { it.id == sourceId }?.let { return it }
        return loadSources().getOrThrow().firstOrNull { it.id == sourceId }
            ?: throw IOException("Source not found.")
    }

    private fun activeScope(settings: AppSettings): String {
        val id = settings.activeProfileId
        return if (id.isBlank() || id == "default") "shared" else _profiles.value.firstOrNull { it.id == id }?.scope ?: "shared"
    }

    private fun instanceId(): String = currentInstance?.instanceId.orEmpty()

    private fun getCachedPage(key: CatalogKey, revision: String): CataloguePage? = synchronized(cacheLock) {
        val entry = catalogCache[key] ?: return null
        if (entry.revision != revision || System.currentTimeMillis() - entry.storedAtMs >= CACHE_TTL_MS) {
            catalogCache.remove(key)
            return null
        }
        entry.page
    }

    private fun putCachedPage(key: CatalogKey, page: CataloguePage, revision: String) = synchronized(cacheLock) {
        catalogCache[key] = CacheEntry(page, revision, System.currentTimeMillis())
    }

    private fun invalidateSource(sourceId: String) = synchronized(cacheLock) {
        catalogCache.keys.removeAll { it.sourceId == sourceId }
        m3uCache.remove(sourceId)
    }

    private fun invalidateSourceKind(sourceId: String, kind: CatalogueKind) = synchronized(cacheLock) {
        catalogCache.keys.removeAll { it.sourceId == sourceId && it.kind == kind }
    }

    private fun clearCaches() = synchronized(cacheLock) {
        catalogCache.clear()
        m3uCache.clear()
    }

    private inline fun <T> runRedacted(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(IOException(redactError(e, "Request failed.")))
    }

    private fun redactError(e: Exception, fallback: String): String =
        UrlRedactor.redact(e.message?.takeIf(String::isNotBlank) ?: fallback)

    private data class CatalogKey(
        val sourceId: String,
        val kind: CatalogueKind,
        val sort: CatalogueSort,
        val page: Int,
        val limit: Int,
        val query: String,
        val categoryId: String
    )

    private data class CacheEntry(val page: CataloguePage, val revision: String, val storedAtMs: Long)
    private data class M3uCacheEntry(
        val revision: String,
        val categories: List<CatalogueCategory>,
        val items: List<CatalogueItem>,
        val storedAtMs: Long
    )

    companion object {
        private const val MAX_CACHE_PAGES = 60
        private const val CACHE_TTL_MS = 5 * 60 * 1000L
        private const val MAX_HISTORY_ITEMS = 100

        internal fun createForTest(
            preferences: AppPreferences,
            serverClient: IptvnatorServerClient = IptvnatorServerClient(),
            xtreamClient: XtreamDirectClient = XtreamDirectClient(),
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): LibraryRepositoryImpl = LibraryRepositoryImpl(preferences, serverClient, xtreamClient, ioDispatcher)
    }
}

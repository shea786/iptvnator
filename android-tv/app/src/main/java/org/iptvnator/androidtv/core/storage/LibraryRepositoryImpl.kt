package org.iptvnator.androidtv.core.storage

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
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
import org.iptvnator.androidtv.core.network.ActivitySessionState
import org.iptvnator.androidtv.core.network.IptvnatorServerClient
import org.iptvnator.androidtv.core.network.M3uParser
import org.iptvnator.androidtv.core.network.ServerApiException
import org.iptvnator.androidtv.core.network.SourceRevisionChangedException
import org.iptvnator.androidtv.core.network.UnauthorizedServerException
import org.iptvnator.androidtv.core.network.UrlRedactor
import org.iptvnator.androidtv.core.network.XtreamDirectClient
import org.iptvnator.androidtv.core.network.activitySyncKey
import org.iptvnator.androidtv.core.network.favoriteSyncKey
import org.iptvnator.androidtv.core.network.isSha256Hex
import java.io.BufferedReader
import java.io.IOException
import java.io.StringReader
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

internal inline fun <T> runSuspendCatching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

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

    private val sessionGeneration = AtomicLong(0L)
    private val scopeLock = Any()
    @Volatile private var sessionJob: CompletableJob = SupervisorJob()
    @Volatile private var syncScope: CoroutineScope = CoroutineScope(sessionJob + ioDispatcher)

    private val localMutex = Mutex()
    private val syncMutex = Mutex()
    private val catalogSemaphore = Semaphore(2)

    private val cacheLock = Any()
    private val catalogCache = object : LinkedHashMap<CatalogKey, CacheEntry>(MAX_CACHE_PAGES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CatalogKey, CacheEntry>?): Boolean =
            size > MAX_CACHE_PAGES
    }
    private val m3uCache = mutableMapOf<String, M3uCacheEntry>()

    private val inFlightM3uLock = Any()
    private val inFlightM3uLoads = mutableMapOf<String, Deferred<M3uCacheEntry>>()

    private val favoriteRevisions = ConcurrentHashMap<String, Int>()
    private val activityRevisions = ConcurrentHashMap<String, Int>()
    private val activitySessions = ConcurrentHashMap<String, ActivitySessionState>()

    @Volatile private var loadedScope: String? = null
    @Volatile private var currentInstance: ServerInstance? = null
    @Volatile private var connectedServerUrl: String = ""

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
        currentSyncScope().launch {
            runSuspendCatching { ensureLocalLoaded(activeScope(preferences.currentSettings())) }
        }
    }

    override suspend fun currentSettings(): AppSettings = preferences.currentSettings()

    override suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val previous = preferences.currentSettings()
        preferences.updateSettings(transform)
        val updated = preferences.currentSettings()
        val inst = currentInstance
        val boundUrl = connectedServerUrl
        if (inst != null &&
            boundUrl.isNotBlank() &&
            updated.serverUrl == boundUrl &&
            updated.serverUrl == previous.serverUrl
        ) {
            val active = _sources.value.firstOrNull { it.id == updated.activeSourceId }
            _connectionState.value = ConnectionState.Connected(boundUrl, inst, active)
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
            val gen = resetSessionScope()
            _connectionState.value = ConnectionState.Connecting(normalizedUrl)
            try {
                val instance = serverClient.getInstance(normalizedUrl, trimmedToken)
                ensureGenerationActive(gen)
                currentInstance = instance
                connectedServerUrl = normalizedUrl
                clearCaches()
                clearSyncMetadata()
                preferences.updateSettings { it.copy(serverUrl = normalizedUrl, accessToken = trimmedToken) }
                ensureGenerationActive(gen)
                val sources = serverClient.getSources(normalizedUrl, trimmedToken, instance.instanceId)
                ensureGenerationActive(gen)
                _sources.value = sources
                val prevId = preferences.currentSettings().activeSourceId
                val activeSource = selectDefaultSource(sources, prevId)
                if (activeSource?.id.orEmpty() != prevId) {
                    preferences.updateSettings { it.copy(activeSourceId = activeSource?.id.orEmpty()) }
                }
                ensureGenerationActive(gen)
                _connectionState.value = ConnectionState.Connected(normalizedUrl, instance, activeSource)
                runSuspendCatching { loadProfiles() }
                ensureGenerationActive(gen)
                val scope = activeScope(preferences.currentSettings())
                loadLocalForScope(scope)
                if (activeSource != null) {
                    runSuspendCatching { loadFavorites(activeSource.id) }
                    ensureGenerationActive(gen)
                    runSuspendCatching { loadHistory(activeSource.id) }
                    ensureGenerationActive(gen)
                    runSuspendCatching { loadContinueWatching(activeSource.id) }
                }
                Result.success(instance)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = redactError(e, "Unable to connect to server.")
                if (sessionGeneration.get() == gen) {
                    _connectionState.value = ConnectionState.Error(normalizedUrl, msg)
                }
                val redactedEx = when (e) {
                    is UnauthorizedServerException -> UnauthorizedServerException(msg)
                    is SourceRevisionChangedException -> SourceRevisionChangedException(e.sourceId, msg, e.statusCode)
                    is ServerApiException -> ServerApiException(e.statusCode, msg, e.errorCode)
                    else -> IOException(msg)
                }
                Result.failure(redactedEx)
            }
        }

    override suspend fun disconnect() {
        resetSessionScope()
        currentInstance = null
        connectedServerUrl = ""
        clearCaches()
        clearSyncMetadata()
        _sources.value = emptyList()
        _profiles.value = emptyList()
        localMutex.withLock {
            _favorites.value = emptyList()
            _history.value = emptyList()
            _progressMap.value = emptyMap()
            loadedScope = null
            preferences.clearServerState()
        }
        _connectionState.value = ConnectionState.Disconnected
    }

    override suspend fun loadSources(): Result<List<SourceSummary>> = withContext(ioDispatcher) {
        runRedacted {
            val gen = sessionGeneration.get()
            val settings = preferences.currentSettings()
            require(settings.serverUrl.isNotBlank()) { "Not connected to a server." }
            val sources = serverClient.getSources(settings.serverUrl, settings.accessToken, instanceId())
            ensureGenerationActive(gen)
            val prevRevisions = _sources.value.associate { it.id to it.revision }
            sources.forEach { src ->
                val oldRev = prevRevisions[src.id]
                if (oldRev != null && oldRev != src.revision) invalidateSource(src.id)
            }
            _sources.value = sources
            val active = selectDefaultSource(sources, settings.activeSourceId)
            if (active != null && active.id != settings.activeSourceId) {
                preferences.updateSettings { it.copy(activeSourceId = active.id) }
            }
            ensureGenerationActive(gen)
            val inst = currentInstance
            val boundUrl = connectedServerUrl
            if (inst != null && boundUrl.isNotBlank() && settings.serverUrl == boundUrl) {
                _connectionState.value = ConnectionState.Connected(boundUrl, inst, active)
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
                val entry = loadOrGetM3uCache(source, settings, refresh)
                return@runRedacted M3uParser.filterAndPaginate(
                    entry.categories, entry.items, kind, sort, page, limit, query, categoryId
                )
            }
            if (refresh) invalidateSourceKind(sourceId, kind)
            val key = CatalogKey(sourceId, kind, sort, page, limit, query.trim(), categoryId)
            if (!refresh) {
                getCachedPage(key, source.revision)?.let { return@runRedacted it }
            }
            val result = try {
                catalogSemaphore.withPermit {
                    serverClient.getCatalogPage(
                        settings.serverUrl, settings.accessToken, instanceId(), source.id,
                        source.revision, kind, sort, page, limit, query, categoryId, refresh
                    )
                }
            } catch (_: SourceRevisionChangedException) {
                invalidateSource(sourceId)
                val refreshed = loadSources().getOrThrow().firstOrNull { it.id == sourceId }
                    ?: throw IOException("Source no longer available.")
                catalogSemaphore.withPermit {
                    serverClient.getCatalogPage(
                        settings.serverUrl, settings.accessToken, instanceId(), refreshed.id,
                        refreshed.revision, kind, sort, page, limit, query, categoryId, refresh
                    )
                }
            }
            val latestRev = _sources.value.firstOrNull { it.id == sourceId }?.revision ?: source.revision
            putCachedPage(key, result, latestRev)
            result
        }
    }

    override suspend fun loadVodDetails(sourceId: String, streamId: String): Result<VodDetails> =
        withContext(ioDispatcher) {
            runRedacted {
                val source = resolveSource(sourceId)
                if (!source.isXtream) {
                    throw IOException("VOD details are only available for Xtream sources.")
                }
                xtreamClient.getVodInfo(source, streamId)
            }
        }

    override suspend fun loadSeriesDetails(sourceId: String, seriesId: String): Result<SeriesDetails> =
        withContext(ioDispatcher) {
            runRedacted {
                val source = resolveSource(sourceId)
                if (!source.isXtream) {
                    throw IOException("Series details are only available for Xtream sources.")
                }
                xtreamClient.getSeriesInfo(source, seriesId)
            }
        }

    override suspend fun loadShortEpg(sourceId: String, streamId: String): Result<List<EpgEntry>> =
        withContext(ioDispatcher) {
            runRedacted {
                val source = resolveSource(sourceId)
                if (!source.isXtream) return@runRedacted emptyList()
                xtreamClient.getShortEpg(source, streamId)
            }
        }

    override suspend fun buildStreamUrl(
        sourceId: String,
        target: PlaybackTarget,
        formatOverride: StreamFormat?
    ): Result<String> = withContext(ioDispatcher) {
        runRedacted {
            if (target.directUrl.isNotBlank()) return@runRedacted target.directUrl.trim()
            val settings = preferences.currentSettings()
            val source = resolveSource(sourceId)
            if (source.isM3u) {
                val entry = loadOrGetM3uCache(source, settings, refresh = false)
                val resolved = if (isSha256Hex(target.itemId)) {
                    entry.itemsByUrlHash[target.itemId.lowercase(Locale.US)]
                } else {
                    entry.items.firstOrNull { it.id == target.itemId }
                }
                val directUrl = resolved?.directUrl.orEmpty().trim()
                if (directUrl.isBlank()) throw IOException("Direct stream URL is missing for M3U item.")
                return@runRedacted directUrl
            }
            val format = formatOverride ?: settings.streamFormat
            xtreamClient.buildStreamUrl(source, target, format)
        }
    }

    override suspend fun loadProfiles(): Result<List<ProfileInfo>> = withContext(ioDispatcher) {
        runRedacted {
            val gen = sessionGeneration.get()
            val settings = preferences.currentSettings()
            if (settings.serverUrl.isBlank()) return@runRedacted emptyList()
            val list = serverClient.getProfiles(settings.serverUrl, settings.accessToken, instanceId())
            ensureGenerationActive(gen)
            _profiles.value = list
            list
        }
    }

    override suspend fun selectProfile(profileId: String, pin: String?): Result<ProfileInfo> =
        withContext(ioDispatcher) {
            runRedacted {
                val gen = sessionGeneration.get()
                if (_profiles.value.isEmpty()) loadProfiles()
                ensureGenerationActive(gen)
                val profile = _profiles.value.firstOrNull { it.id == profileId }
                    ?: throw IllegalArgumentException("Profile not found.")
                val settings = preferences.currentSettings()
                if (profile.hasPin) {
                    val code = pin?.trim().orEmpty()
                    require(code.isNotEmpty()) { "PIN is required for this profile." }
                    val unlocked = serverClient.unlockProfile(
                        settings.serverUrl, settings.accessToken, instanceId(), profile.id, code
                    )
                    ensureGenerationActive(gen)
                    if (!unlocked) throw IOException("Invalid profile PIN.")
                }
                ensureGenerationActive(gen)
                preferences.updateSettings { it.copy(activeProfileId = profile.id) }
                clearSyncMetadata()
                val nextScope = if (profile.id == "default") {
                    AppPreferences.DEFAULT_SCOPE
                } else {
                    profile.scope.ifBlank { AppPreferences.DEFAULT_SCOPE }
                }
                loadLocalForScope(nextScope)
                val activeSourceId = preferences.currentSettings().activeSourceId
                if (activeSourceId.isNotBlank()) {
                    currentSyncScope().launch {
                        if (sessionGeneration.get() != gen) return@launch
                        runSuspendCatching { loadFavorites(activeSourceId) }
                        if (sessionGeneration.get() != gen) return@launch
                        runSuspendCatching { loadHistory(activeSourceId) }
                        if (sessionGeneration.get() != gen) return@launch
                        runSuspendCatching { loadContinueWatching(activeSourceId) }
                    }
                }
                profile
            }
        }

    override suspend fun toggleFavorite(sourceId: String, item: CatalogueItem): Result<Boolean> =
        withContext(ioDispatcher) {
            runRedacted {
                val gen = sessionGeneration.get()
                val settings = preferences.currentSettings()
                val scope = activeScope(settings)
                ensureLocalLoaded(scope)
                val key = "$sourceId:${item.kind.apiValue}:${item.id}"
                var resolvedFav: FavoriteItem? = null
                val added = localMutex.withLock {
                    val current = _favorites.value
                    val existing = current.firstOrNull { it.compositeKey == key }
                    val directUrl = item.directUrl.ifBlank { existing?.directUrl.orEmpty() }
                    val favItem = FavoriteItem(
                        sourceId = sourceId,
                        itemId = item.id,
                        kind = item.kind,
                        name = item.name,
                        imageUrl = item.imageUrl.ifBlank { existing?.imageUrl.orEmpty() },
                        containerExtension = item.containerExtension.ifBlank { existing?.containerExtension ?: "mp4" },
                        categoryId = item.categoryId.ifBlank { existing?.categoryId.orEmpty() },
                        addedAtMs = System.currentTimeMillis(),
                        directUrl = directUrl
                    )
                    resolvedFav = favItem
                    val exists = existing != null
                    val updated = if (exists) current.filterNot { it.compositeKey == key } else listOf(favItem) + current
                    _favorites.value = updated
                    preferences.saveLocalFavorites(updated, scope)
                    !exists
                }
                val favToPush = resolvedFav ?: return@runRedacted added
                val instId = instanceId()
                if (settings.serverUrl.isNotBlank() && instId.isNotBlank()) {
                    val snapshot = SyncSessionSnapshot(
                        generation = gen,
                        serverUrl = settings.serverUrl,
                        accessToken = settings.accessToken,
                        instanceId = instId,
                        scope = scope,
                        deviceId = preferences.getOrCreateDeviceId()
                    )
                    val provider = providerForSource(sourceId)
                    val syncKey = favoriteSyncKey(provider, favToPush)
                    val revMapKey = syncKey?.let { "$scope|$sourceId|$it" }
                    currentSyncScope().launch {
                        syncMutex.withLock {
                            if (sessionGeneration.get() != snapshot.generation) return@withLock
                            val expectedRev = revMapKey?.let { favoriteRevisions[it] } ?: 0
                            runSuspendCatching {
                                val pushResult = serverClient.pushFavoriteOperationWithResult(
                                    snapshot.serverUrl, snapshot.accessToken, snapshot.instanceId, sourceId,
                                    snapshot.scope, snapshot.deviceId, favToPush, added, expectedRev
                                )
                                if (sessionGeneration.get() == snapshot.generation &&
                                    pushResult.revision != null && revMapKey != null
                                ) {
                                    favoriteRevisions[revMapKey] = pushResult.revision
                                }
                            }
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
            val gen = sessionGeneration.get()
            val settings = preferences.currentSettings()
            val scope = activeScope(settings)
            ensureLocalLoaded(scope)
            val instId = instanceId()
            val remote = if (settings.serverUrl.isNotBlank() && instId.isNotBlank()) {
                runSuspendCatching {
                    serverClient.getFavoritesPaged(settings.serverUrl, settings.accessToken, instId, sourceId, scope)
                }.getOrNull()
            } else null
            ensureGenerationActive(gen)
            if (remote != null) {
                remote.revisions.forEach { (key, rev) ->
                    favoriteRevisions["$scope|$sourceId|$key"] = rev
                }
                val m3uIndex = cachedM3uEntryFor(sourceId)?.itemsByUrlHash
                localMutex.withLock {
                    if (sessionGeneration.get() != gen || activeScope(preferences.currentSettings()) != scope) {
                        return@withLock
                    }
                    val existingForSource = _favorites.value.filter { it.sourceId == sourceId }
                    val localByKey = existingForSource.associateBy { it.compositeKey }
                    val localByUrlHash = existingForSource
                        .filter { it.directUrl.isNotBlank() }
                        .associateBy { M3uParser.urlHash(it.directUrl) }
                    val mergedSource = remote.items.map { rem ->
                        resolveRemoteFavorite(rem, m3uIndex, localByKey, localByUrlHash)
                    }
                    val otherSources = _favorites.value.filterNot { it.sourceId == sourceId }
                    val next = if (!remote.truncated) {
                        mergedSource + otherSources
                    } else {
                        val mergedKeys = mergedSource.map { it.compositeKey }.toSet()
                        mergedSource + existingForSource.filterNot { it.compositeKey in mergedKeys } + otherSources
                    }
                    _favorites.value = next
                    preferences.saveLocalFavorites(next, scope)
                }
            }
            _favorites.value.filter { it.sourceId == sourceId }
        }
    }

    override suspend fun loadHistory(sourceId: String): Result<List<HistoryItem>> = withContext(ioDispatcher) {
        runRedacted {
            val gen = sessionGeneration.get()
            val settings = preferences.currentSettings()
            val scope = activeScope(settings)
            ensureLocalLoaded(scope)
            val instId = instanceId()
            val remote = if (settings.serverUrl.isNotBlank() && instId.isNotBlank()) {
                runSuspendCatching {
                    serverClient.getHistory(settings.serverUrl, settings.accessToken, instId, sourceId, scope)
                }.getOrNull()
            } else null
            ensureGenerationActive(gen)
            if (remote != null) {
                val m3uIndex = cachedM3uEntryFor(sourceId)?.itemsByUrlHash
                localMutex.withLock {
                    if (sessionGeneration.get() != gen || activeScope(preferences.currentSettings()) != scope) {
                        return@withLock
                    }
                    val existingForSource = _history.value.filter { it.sourceId == sourceId }
                    val localByKey = existingForSource.associateBy { it.compositeKey }
                    val localByUrlHash = existingForSource
                        .filter { it.directUrl.isNotBlank() }
                        .associateBy { M3uParser.urlHash(it.directUrl) }
                    val mergedSource = remote.items.map { rem ->
                        resolveRemoteHistory(rem, m3uIndex, localByKey, localByUrlHash)
                    }
                    val otherSources = _history.value.filterNot { it.sourceId == sourceId }
                    val next = (mergedSource + otherSources)
                        .sortedByDescending { it.watchedAtMs }
                        .take(MAX_HISTORY_ITEMS)
                    _history.value = next
                    preferences.saveLocalHistory(next, scope)
                }
            }
            _history.value.filter { it.sourceId == sourceId }
        }
    }

    override suspend fun loadContinueWatching(sourceId: String): Result<List<PlaybackProgress>> =
        withContext(ioDispatcher) {
            runRedacted {
                val gen = sessionGeneration.get()
                val settings = preferences.currentSettings()
                val scope = activeScope(settings)
                ensureLocalLoaded(scope)
                val instId = instanceId()
                val remote = if (settings.serverUrl.isNotBlank() && instId.isNotBlank()) {
                    runSuspendCatching {
                        serverClient.getActivityPaged(settings.serverUrl, settings.accessToken, instId, sourceId, scope)
                    }.getOrNull()
                } else null
                ensureGenerationActive(gen)
                if (remote != null) {
                    remote.revisions.forEach { (key, rev) ->
                        activityRevisions["$scope|$sourceId|$key"] = rev
                    }
                    val m3uIndex = cachedM3uEntryFor(sourceId)?.itemsByUrlHash
                    localMutex.withLock {
                        if (sessionGeneration.get() != gen || activeScope(preferences.currentSettings()) != scope) {
                            return@withLock
                        }
                        val existing = _progressMap.value
                        val existingForSource = existing.values.filter { it.sourceId == sourceId }
                        val localByKey = existingForSource.associateBy { it.compositeKey }
                        val localByUrlHash = existingForSource
                            .filter { it.directUrl.isNotBlank() }
                            .associateBy { M3uParser.urlHash(it.directUrl) }
                        val mergedSource = remote.items.map { rem ->
                            resolveRemoteProgress(rem, m3uIndex, localByKey, localByUrlHash)
                        }
                        val next = if (!remote.truncated) {
                            existing.filterValues { it.sourceId != sourceId }.toMutableMap().apply {
                                mergedSource.forEach { put(it.compositeKey, it) }
                            }
                        } else {
                            existing.toMutableMap().apply {
                                mergedSource.forEach { rem ->
                                    val local = this[rem.compositeKey]
                                    if (local == null || rem.updatedAtMs >= local.updatedAtMs || rem.watched) {
                                        put(rem.compositeKey, rem)
                                    }
                                }
                            }
                        }
                        _progressMap.value = next
                        preferences.saveLocalProgress(next, scope)
                    }
                }
                _progressMap.value.values
                    .filter { it.sourceId == sourceId && !it.isFinished && it.positionMs > 0L }
                    .sortedByDescending { it.updatedAtMs }
            }
        }

    override suspend fun reportProgress(sourceId: String, target: PlaybackTarget, positionMs: Long, durationMs: Long) {
        withContext(ioDispatcher) {
            val gen = sessionGeneration.get()
            val settings = preferences.currentSettings()
            val scope = activeScope(settings)
            ensureLocalLoaded(scope)
            val key = "$sourceId:${target.kind.apiValue}:${target.itemId}"
            val progress = localMutex.withLock {
                val existing = _progressMap.value[key]
                val nextProgress = PlaybackProgress(
                    sourceId = sourceId,
                    itemId = target.itemId,
                    kind = target.kind,
                    name = target.title,
                    imageUrl = target.imageUrl.ifBlank { existing?.imageUrl.orEmpty() },
                    containerExtension = target.containerExtension.ifBlank { existing?.containerExtension ?: "mp4" },
                    seriesId = target.seriesId.ifBlank { existing?.seriesId.orEmpty() },
                    positionMs = positionMs.coerceAtLeast(0L),
                    durationMs = durationMs.coerceAtLeast(0L),
                    updatedAtMs = System.currentTimeMillis(),
                    directUrl = target.directUrl.ifBlank { existing?.directUrl.orEmpty() },
                    watched = existing?.watched == true
                )
                val next = _progressMap.value.toMutableMap().apply { put(nextProgress.compositeKey, nextProgress) }
                _progressMap.value = next
                preferences.saveLocalProgress(next, scope)
                nextProgress
            }
            val instId = instanceId()
            if (settings.serverUrl.isNotBlank() && instId.isNotBlank() && progress.kind != CatalogueKind.LIVE) {
                val snapshot = SyncSessionSnapshot(
                    generation = gen,
                    serverUrl = settings.serverUrl,
                    accessToken = settings.accessToken,
                    instanceId = instId,
                    scope = scope,
                    deviceId = preferences.getOrCreateDeviceId()
                )
                val syncKey = activitySyncKey(progress)
                val stateMapKey = syncKey?.let { "$scope|$sourceId|$it" }
                currentSyncScope().launch {
                    syncMutex.withLock {
                        if (sessionGeneration.get() != snapshot.generation) return@withLock
                        val expectedRev = stateMapKey?.let { activityRevisions[it] } ?: 0
                        val activeSession = stateMapKey?.let { activitySessions[it] }
                        runSuspendCatching {
                            val pushResult = serverClient.pushActivityOperationWithResult(
                                snapshot.serverUrl, snapshot.accessToken, snapshot.instanceId, sourceId,
                                snapshot.scope, snapshot.deviceId, progress, expectedRev, activeSession
                            )
                            if (sessionGeneration.get() == snapshot.generation && stateMapKey != null) {
                                pushResult.revision?.let { activityRevisions[stateMapKey] = it }
                                pushResult.session?.let { activitySessions[stateMapKey] = it }
                                if (pushResult.watched == true && !progress.watched) {
                                    localMutex.withLock {
                                        if (sessionGeneration.get() != snapshot.generation) return@withLock
                                        val current = _progressMap.value[progress.compositeKey] ?: return@withLock
                                        val updated = _progressMap.value.toMutableMap().apply {
                                            put(current.compositeKey, current.copy(watched = true))
                                        }
                                        _progressMap.value = updated
                                        preferences.saveLocalProgress(updated, snapshot.scope)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override suspend fun recordHistory(sourceId: String, target: PlaybackTarget) {
        withContext(ioDispatcher) {
            val gen = sessionGeneration.get()
            val settings = preferences.currentSettings()
            val scope = activeScope(settings)
            ensureLocalLoaded(scope)
            val entry = HistoryItem(
                sourceId = sourceId,
                itemId = target.itemId,
                kind = target.kind,
                name = target.title,
                imageUrl = target.imageUrl,
                containerExtension = target.containerExtension,
                seriesId = target.seriesId,
                watchedAtMs = System.currentTimeMillis(),
                directUrl = target.directUrl
            )
            localMutex.withLock {
                val next = (listOf(entry) + _history.value.filterNot { it.compositeKey == entry.compositeKey })
                    .take(MAX_HISTORY_ITEMS)
                _history.value = next
                preferences.saveLocalHistory(next, scope)
            }
            val instId = instanceId()
            if (settings.serverUrl.isNotBlank() && instId.isNotBlank()) {
                val snapshot = SyncSessionSnapshot(
                    generation = gen,
                    serverUrl = settings.serverUrl,
                    accessToken = settings.accessToken,
                    instanceId = instId,
                    scope = scope,
                    deviceId = preferences.getOrCreateDeviceId()
                )
                currentSyncScope().launch {
                    syncMutex.withLock {
                        if (sessionGeneration.get() != snapshot.generation) return@withLock
                        runSuspendCatching {
                            serverClient.pushHistoryOperation(
                                snapshot.serverUrl, snapshot.accessToken, snapshot.instanceId, sourceId,
                                snapshot.scope, snapshot.deviceId, entry
                            )
                        }
                    }
                }
            }
        }
    }

    private suspend fun loadOrGetM3uCache(
        source: SourceSummary,
        settings: AppSettings,
        refresh: Boolean
    ): M3uCacheEntry {
        val gen = sessionGeneration.get()
        val now = System.currentTimeMillis()
        if (!refresh) {
            synchronized(cacheLock) {
                m3uCache[source.id]
                    ?.takeIf { it.revision == source.revision && now - it.storedAtMs < CACHE_TTL_MS }
                    ?.let { return it }
            }
        }
        val inFlightKey = "${source.id}:${source.revision}"
        val deferred = synchronized(inFlightM3uLock) {
            if (!refresh) {
                inFlightM3uLoads[inFlightKey]?.takeIf { it.isActive }?.let { return@synchronized it }
            } else {
                inFlightM3uLoads.remove(inFlightKey)?.cancel()
            }
            val created = currentSyncScope().async {
                val (categories, items) = if (source.playlistUrl.isNotBlank()) {
                    serverClient.streamRawText(source.playlistUrl, source.userAgent) { reader ->
                        M3uParser.parse(reader, source.id)
                    }
                } else {
                    val raw = serverClient.getSourceRawM3u(
                        settings.serverUrl, settings.accessToken, instanceId(), source.id
                    ) ?: throw IOException("M3U playlist content is unavailable.")
                    BufferedReader(StringReader(raw)).use { reader ->
                        M3uParser.parse(reader, source.id)
                    }
                }
                val byHash = items
                    .filter { it.directUrl.isNotBlank() }
                    .associateBy { M3uParser.urlHash(it.directUrl) }
                val entry = M3uCacheEntry(
                    revision = source.revision,
                    categories = categories,
                    items = items,
                    itemsByUrlHash = byHash,
                    storedAtMs = System.currentTimeMillis()
                )
                if (sessionGeneration.get() == gen) {
                    synchronized(cacheLock) {
                        m3uCache.clear()
                        m3uCache[source.id] = entry
                    }
                    reconcileM3uEntries(source.id, entry, gen)
                }
                entry
            }
            inFlightM3uLoads[inFlightKey] = created
            created.invokeOnCompletion {
                synchronized(inFlightM3uLock) {
                    if (inFlightM3uLoads[inFlightKey] === created) {
                        inFlightM3uLoads.remove(inFlightKey)
                    }
                }
            }
            created
        }
        return deferred.await()
    }

    private suspend fun reconcileM3uEntries(sourceId: String, entry: M3uCacheEntry, gen: Long) {
        if (entry.itemsByUrlHash.isEmpty()) return
        val scope = activeScope(preferences.currentSettings())
        localMutex.withLock {
            if (sessionGeneration.get() != gen) return@withLock
            var favChanged = false
            val updatedFavs = _favorites.value.map { fav ->
                if (fav.sourceId == sourceId && isSha256Hex(fav.itemId)) {
                    val match = entry.itemsByUrlHash[fav.itemId.lowercase(Locale.US)]
                    if (match != null) {
                        favChanged = true
                        fav.copy(
                            itemId = match.id,
                            kind = match.kind,
                            name = if (fav.name == fav.itemId) match.name else fav.name,
                            imageUrl = fav.imageUrl.ifBlank { match.imageUrl },
                            containerExtension = match.containerExtension.ifBlank { fav.containerExtension },
                            categoryId = fav.categoryId.ifBlank { match.categoryId },
                            directUrl = match.directUrl
                        )
                    } else fav
                } else fav
            }
            if (favChanged) {
                _favorites.value = updatedFavs
                preferences.saveLocalFavorites(updatedFavs, scope)
            }

            var histChanged = false
            val updatedHistory = _history.value.map { hist ->
                if (hist.sourceId == sourceId && isSha256Hex(hist.itemId)) {
                    val match = entry.itemsByUrlHash[hist.itemId.lowercase(Locale.US)]
                    if (match != null) {
                        histChanged = true
                        hist.copy(
                            itemId = match.id,
                            kind = match.kind,
                            name = if (hist.name == hist.itemId) match.name else hist.name,
                            imageUrl = hist.imageUrl.ifBlank { match.imageUrl },
                            containerExtension = match.containerExtension.ifBlank { hist.containerExtension },
                            directUrl = match.directUrl
                        )
                    } else hist
                } else hist
            }
            if (histChanged) {
                _history.value = updatedHistory
                preferences.saveLocalHistory(updatedHistory, scope)
            }

            var progChanged = false
            val updatedProgress = mutableMapOf<String, PlaybackProgress>()
            _progressMap.value.forEach { (key, prog) ->
                if (prog.sourceId == sourceId && isSha256Hex(prog.itemId)) {
                    val match = entry.itemsByUrlHash[prog.itemId.lowercase(Locale.US)]
                    if (match != null) {
                        progChanged = true
                        val resolved = prog.copy(
                            itemId = match.id,
                            kind = match.kind,
                            name = if (prog.name == prog.itemId) match.name else prog.name,
                            imageUrl = prog.imageUrl.ifBlank { match.imageUrl },
                            containerExtension = match.containerExtension.ifBlank { prog.containerExtension },
                            directUrl = match.directUrl
                        )
                        updatedProgress[resolved.compositeKey] = resolved
                    } else {
                        updatedProgress[key] = prog
                    }
                } else {
                    updatedProgress[key] = prog
                }
            }
            if (progChanged) {
                _progressMap.value = updatedProgress
                preferences.saveLocalProgress(updatedProgress, scope)
            }
        }
    }

    private fun resolveRemoteFavorite(
        rem: FavoriteItem,
        m3uIndex: Map<String, CatalogueItem>?,
        localByKey: Map<String, FavoriteItem>,
        localByUrlHash: Map<String, FavoriteItem>
    ): FavoriteItem {
        val hashKey = if (isSha256Hex(rem.itemId)) rem.itemId.lowercase(Locale.US) else null
        val catalogMatch = hashKey?.let { m3uIndex?.get(it) }
        val localMatch = hashKey?.let { localByUrlHash[it] } ?: localByKey[rem.compositeKey]
        if (catalogMatch != null) {
            return rem.copy(
                itemId = catalogMatch.id,
                kind = catalogMatch.kind,
                name = if (rem.name == rem.itemId) catalogMatch.name else rem.name,
                imageUrl = rem.imageUrl.ifBlank { catalogMatch.imageUrl.ifBlank { localMatch?.imageUrl.orEmpty() } },
                containerExtension = catalogMatch.containerExtension.ifBlank {
                    localMatch?.containerExtension ?: rem.containerExtension
                },
                categoryId = rem.categoryId.ifBlank { catalogMatch.categoryId },
                addedAtMs = if (rem.addedAtMs > 0L) rem.addedAtMs else (localMatch?.addedAtMs ?: 0L),
                directUrl = catalogMatch.directUrl
            )
        }
        if (localMatch != null) {
            return rem.copy(
                itemId = if (hashKey != null) localMatch.itemId else rem.itemId,
                imageUrl = rem.imageUrl.ifBlank { localMatch.imageUrl },
                containerExtension = localMatch.containerExtension.ifBlank { rem.containerExtension },
                addedAtMs = if (rem.addedAtMs > 0L) rem.addedAtMs else localMatch.addedAtMs,
                directUrl = localMatch.directUrl
            )
        }
        return rem
    }

    private fun resolveRemoteHistory(
        rem: HistoryItem,
        m3uIndex: Map<String, CatalogueItem>?,
        localByKey: Map<String, HistoryItem>,
        localByUrlHash: Map<String, HistoryItem>
    ): HistoryItem {
        val hashKey = if (isSha256Hex(rem.itemId)) rem.itemId.lowercase(Locale.US) else null
        val catalogMatch = hashKey?.let { m3uIndex?.get(it) }
        val localMatch = hashKey?.let { localByUrlHash[it] } ?: localByKey[rem.compositeKey]
        if (catalogMatch != null) {
            return rem.copy(
                itemId = catalogMatch.id,
                kind = catalogMatch.kind,
                name = if (rem.name == rem.itemId) catalogMatch.name else rem.name,
                imageUrl = rem.imageUrl.ifBlank { catalogMatch.imageUrl.ifBlank { localMatch?.imageUrl.orEmpty() } },
                containerExtension = catalogMatch.containerExtension.ifBlank {
                    localMatch?.containerExtension ?: rem.containerExtension
                },
                seriesId = rem.seriesId.ifBlank { localMatch?.seriesId.orEmpty() },
                directUrl = catalogMatch.directUrl
            )
        }
        if (localMatch != null) {
            return rem.copy(
                itemId = if (hashKey != null) localMatch.itemId else rem.itemId,
                imageUrl = rem.imageUrl.ifBlank { localMatch.imageUrl },
                containerExtension = localMatch.containerExtension.ifBlank { rem.containerExtension },
                seriesId = rem.seriesId.ifBlank { localMatch.seriesId },
                directUrl = localMatch.directUrl
            )
        }
        return rem
    }

    private fun resolveRemoteProgress(
        rem: PlaybackProgress,
        m3uIndex: Map<String, CatalogueItem>?,
        localByKey: Map<String, PlaybackProgress>,
        localByUrlHash: Map<String, PlaybackProgress>
    ): PlaybackProgress {
        val hashKey = if (isSha256Hex(rem.itemId)) rem.itemId.lowercase(Locale.US) else null
        val catalogMatch = hashKey?.let { m3uIndex?.get(it) }
        val localMatch = hashKey?.let { localByUrlHash[it] } ?: localByKey[rem.compositeKey]
        if (catalogMatch != null) {
            return rem.copy(
                itemId = catalogMatch.id,
                kind = catalogMatch.kind,
                name = if (rem.name == rem.itemId) catalogMatch.name else rem.name,
                imageUrl = rem.imageUrl.ifBlank { catalogMatch.imageUrl.ifBlank { localMatch?.imageUrl.orEmpty() } },
                containerExtension = catalogMatch.containerExtension.ifBlank {
                    localMatch?.containerExtension ?: rem.containerExtension
                },
                directUrl = catalogMatch.directUrl
            )
        }
        if (localMatch != null) {
            return rem.copy(
                itemId = if (hashKey != null) localMatch.itemId else rem.itemId,
                imageUrl = rem.imageUrl.ifBlank { localMatch.imageUrl },
                containerExtension = localMatch.containerExtension.ifBlank { rem.containerExtension },
                directUrl = localMatch.directUrl
            )
        }
        return rem
    }

    private suspend fun ensureLocalLoaded(scope: String) {
        if (loadedScope == scope) return
        loadLocalForScope(scope)
    }

    private suspend fun loadLocalForScope(scope: String) {
        localMutex.withLock {
            _favorites.value = preferences.loadLocalFavorites(scope)
            _history.value = preferences.loadLocalHistory(scope)
            _progressMap.value = preferences.loadLocalProgress(scope)
            loadedScope = scope
        }
    }

    private suspend fun resolveSource(sourceId: String): SourceSummary {
        _sources.value.firstOrNull { it.id == sourceId }?.let { return it }
        return loadSources().getOrThrow().firstOrNull { it.id == sourceId }
            ?: throw IOException("Source not found.")
    }

    private fun providerForSource(sourceId: String): String =
        if (_sources.value.firstOrNull { it.id == sourceId }?.isM3u == true) "m3u" else "xtream"

    private fun selectDefaultSource(sources: List<SourceSummary>, preferredId: String): SourceSummary? {
        sources.firstOrNull { it.id == preferredId }?.let { return it }
        return sources.firstOrNull { it.isXtream }
            ?: sources.firstOrNull { it.isM3u }
            ?: sources.firstOrNull()
    }

    private fun activeScope(settings: AppSettings): String {
        val id = settings.activeProfileId
        return if (id.isBlank() || id == "default") {
            AppPreferences.DEFAULT_SCOPE
        } else {
            _profiles.value.firstOrNull { it.id == id }?.scope?.ifBlank { AppPreferences.DEFAULT_SCOPE }
                ?: AppPreferences.DEFAULT_SCOPE
        }
    }

    private fun instanceId(): String = currentInstance?.instanceId.orEmpty()

    private fun currentSyncScope(): CoroutineScope = synchronized(scopeLock) { syncScope }

    private fun resetSessionScope(): Long = synchronized(scopeLock) {
        val nextGen = sessionGeneration.incrementAndGet()
        sessionJob.cancel()
        val newJob = SupervisorJob()
        sessionJob = newJob
        syncScope = CoroutineScope(newJob + ioDispatcher)
        nextGen
    }

    private fun ensureGenerationActive(expectedGen: Long) {
        if (sessionGeneration.get() != expectedGen) {
            throw CancellationException("Session changed.")
        }
    }

    private fun cachedM3uEntryFor(sourceId: String): M3uCacheEntry? = synchronized(cacheLock) {
        m3uCache[sourceId]
    }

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

    private fun invalidateSource(sourceId: String) {
        synchronized(cacheLock) {
            catalogCache.keys.removeAll { it.sourceId == sourceId }
            m3uCache.remove(sourceId)
        }
        synchronized(inFlightM3uLock) {
            val prefix = "$sourceId:"
            val staleKeys = inFlightM3uLoads.keys.filter { it.startsWith(prefix) }
            staleKeys.forEach { inFlightM3uLoads.remove(it)?.cancel() }
        }
    }

    private fun invalidateSourceKind(sourceId: String, kind: CatalogueKind) = synchronized(cacheLock) {
        catalogCache.keys.removeAll { it.sourceId == sourceId && it.kind == kind }
    }

    private fun clearCaches() {
        synchronized(cacheLock) {
            catalogCache.clear()
            m3uCache.clear()
        }
        synchronized(inFlightM3uLock) {
            inFlightM3uLoads.values.forEach { it.cancel() }
            inFlightM3uLoads.clear()
        }
    }

    private fun clearSyncMetadata() {
        favoriteRevisions.clear()
        activityRevisions.clear()
        activitySessions.clear()
    }

    private inline fun <T> runRedacted(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: UnauthorizedServerException) {
        Result.failure(UnauthorizedServerException(redactError(e, "Unauthorized (HTTP 401).")))
    } catch (e: SourceRevisionChangedException) {
        Result.failure(
            SourceRevisionChangedException(e.sourceId, redactError(e, "Source revision changed."), e.statusCode)
        )
    } catch (e: ServerApiException) {
        Result.failure(ServerApiException(e.statusCode, redactError(e, "Server request failed."), e.errorCode))
    } catch (e: Exception) {
        Result.failure(IOException(redactError(e, "Request failed.")))
    }

    private fun redactError(e: Exception, fallback: String): String =
        UrlRedactor.redact(e.message?.takeIf(String::isNotBlank) ?: fallback)

    private data class SyncSessionSnapshot(
        val generation: Long,
        val serverUrl: String,
        val accessToken: String,
        val instanceId: String,
        val scope: String,
        val deviceId: String
    )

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
        val itemsByUrlHash: Map<String, CatalogueItem>,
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

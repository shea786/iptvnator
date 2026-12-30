package org.iptvnator.androidtv.core.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import org.iptvnator.androidtv.core.model.AppSettings
import org.iptvnator.androidtv.core.model.FavoriteItem
import org.iptvnator.androidtv.core.model.HistoryItem
import org.iptvnator.androidtv.core.model.PlaybackProgress
import org.iptvnator.androidtv.core.model.PlayerBackend
import org.iptvnator.androidtv.core.model.StreamFormat
import org.iptvnator.androidtv.core.model.TvThemeId
import org.iptvnator.androidtv.core.model.VideoAspect
import org.iptvnator.androidtv.core.network.lenientJson
import java.io.IOException
import java.util.UUID

private val Context.iptvnatorTvDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "iptvnator_tv_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

class AppPreferences internal constructor(
    private val dataStore: DataStore<Preferences>
) {
    constructor(context: Context) : this(context.applicationContext.iptvnatorTvDataStore)

    private object Keys {
        val serverUrl = stringPreferencesKey("server_url")
        val accessToken = stringPreferencesKey("access_token")
        val activeSourceId = stringPreferencesKey("active_source_id")
        val activeProfileId = stringPreferencesKey("active_profile_id")
        val streamFormat = stringPreferencesKey("stream_format")
        val videoAspect = stringPreferencesKey("video_aspect")
        val playerBackend = stringPreferencesKey("player_backend")
        val themeId = stringPreferencesKey("theme_id")
        val autoFallbackFormat = booleanPreferencesKey("auto_fallback_format")
        val hiddenCategories = stringSetPreferencesKey("hidden_categories")
        val deviceId = stringPreferencesKey("device_id")
    }

    @Volatile
    private var cachedDeviceId: String? = null

    val settingsFlow: Flow<AppSettings> = dataStore.data
        .catch { err ->
            if (err is IOException) emit(emptyPreferences()) else throw err
        }
        .map { prefs -> prefs.toAppSettings() }

    suspend fun currentSettings(): AppSettings = settingsFlow.first()

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        dataStore.edit { prefs ->
            val updated = transform(prefs.toAppSettings())
            prefs[Keys.serverUrl] = updated.serverUrl
            prefs[Keys.accessToken] = updated.accessToken
            prefs[Keys.activeSourceId] = updated.activeSourceId
            prefs[Keys.activeProfileId] = updated.activeProfileId
            prefs[Keys.streamFormat] = updated.streamFormat.name
            prefs[Keys.videoAspect] = updated.videoAspect.name
            prefs[Keys.playerBackend] = updated.playerBackend.name
            prefs[Keys.themeId] = updated.themeId.name
            prefs[Keys.autoFallbackFormat] = updated.autoFallbackFormat
            prefs[Keys.hiddenCategories] = updated.hiddenCategories
        }
    }

    suspend fun getOrCreateDeviceId(): String {
        cachedDeviceId?.let { return it }
        val existing = safePrefs()[Keys.deviceId]
        if (!existing.isNullOrBlank()) {
            cachedDeviceId = existing
            return existing
        }
        var resolved = ""
        dataStore.edit { prefs ->
            val current = prefs[Keys.deviceId]
            if (!current.isNullOrBlank()) {
                resolved = current
            } else {
                resolved = "androidtv-${UUID.randomUUID()}"
                prefs[Keys.deviceId] = resolved
            }
        }
        cachedDeviceId = resolved
        return resolved
    }

    suspend fun loadLocalFavorites(scope: String = DEFAULT_SCOPE): List<FavoriteItem> =
        readJsonList(scopedKey(FAVORITES_BASE_KEY, scope))

    suspend fun saveLocalFavorites(items: List<FavoriteItem>, scope: String = DEFAULT_SCOPE) {
        val key = scopedKey(FAVORITES_BASE_KEY, scope)
        dataStore.edit { prefs ->
            prefs[key] = lenientJson.encodeToString(items)
        }
    }

    suspend fun loadLocalHistory(scope: String = DEFAULT_SCOPE): List<HistoryItem> =
        readJsonList(scopedKey(HISTORY_BASE_KEY, scope))

    suspend fun saveLocalHistory(items: List<HistoryItem>, scope: String = DEFAULT_SCOPE) {
        val key = scopedKey(HISTORY_BASE_KEY, scope)
        dataStore.edit { prefs ->
            prefs[key] = lenientJson.encodeToString(items)
        }
    }

    suspend fun loadLocalProgress(scope: String = DEFAULT_SCOPE): Map<String, PlaybackProgress> {
        val raw = safePrefs()[scopedKey(PROGRESS_BASE_KEY, scope)] ?: return emptyMap()
        return runCatching {
            lenientJson.decodeFromString<Map<String, PlaybackProgress>>(raw)
        }.getOrDefault(emptyMap())
    }

    suspend fun saveLocalProgress(
        progress: Map<String, PlaybackProgress>,
        scope: String = DEFAULT_SCOPE
    ) {
        val bounded = if (progress.size > MAX_PERSISTED_PROGRESS) {
            progress.entries
                .sortedByDescending { it.value.updatedAtMs }
                .take(MAX_PERSISTED_PROGRESS)
                .associate { it.key to it.value }
        } else {
            progress
        }
        val key = scopedKey(PROGRESS_BASE_KEY, scope)
        dataStore.edit { prefs ->
            prefs[key] = lenientJson.encodeToString(bounded)
        }
    }

    suspend fun clearServerState() {
        dataStore.edit { prefs ->
            prefs.remove(Keys.serverUrl)
            prefs.remove(Keys.accessToken)
            prefs.remove(Keys.activeSourceId)
            prefs[Keys.activeProfileId] = "default"
            val userDataKeys = prefs.asMap().keys.filter { key ->
                val name = key.name
                name == FAVORITES_BASE_KEY || name.startsWith("${FAVORITES_BASE_KEY}_") ||
                    name == HISTORY_BASE_KEY || name.startsWith("${HISTORY_BASE_KEY}_") ||
                    name == PROGRESS_BASE_KEY || name.startsWith("${PROGRESS_BASE_KEY}_")
            }
            userDataKeys.forEach { prefs.remove(it) }
        }
    }

    private suspend fun safePrefs(): Preferences = dataStore.data
        .catch { err ->
            if (err is IOException) emit(emptyPreferences()) else throw err
        }
        .first()

    private suspend inline fun <reified T> readJsonList(key: Preferences.Key<String>): List<T> {
        val raw = safePrefs()[key] ?: return emptyList()
        return runCatching {
            lenientJson.decodeFromString<List<T>>(raw)
        }.getOrDefault(emptyList())
    }

    private fun Preferences.toAppSettings(): AppSettings = AppSettings(
        serverUrl = this[Keys.serverUrl].orEmpty(),
        accessToken = this[Keys.accessToken].orEmpty(),
        activeSourceId = this[Keys.activeSourceId].orEmpty(),
        activeProfileId = this[Keys.activeProfileId]?.ifBlank { "default" } ?: "default",
        streamFormat = parseEnum(this[Keys.streamFormat], StreamFormat.HLS),
        videoAspect = parseEnum(this[Keys.videoAspect], VideoAspect.FIT),
        playerBackend = parseEnum(this[Keys.playerBackend], PlayerBackend.MEDIA3),
        themeId = parseEnum(this[Keys.themeId], TvThemeId.GRAPHITE),
        autoFallbackFormat = this[Keys.autoFallbackFormat] ?: true,
        hiddenCategories = this[Keys.hiddenCategories].orEmpty()
    )

    private inline fun <reified E : Enum<E>> parseEnum(raw: String?, fallback: E): E {
        if (raw.isNullOrBlank()) return fallback
        return enumValues<E>().firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: fallback
    }

    companion object {
        const val DEFAULT_SCOPE = "shared"
        internal const val MAX_PERSISTED_PROGRESS = 300
        private const val FAVORITES_BASE_KEY = "favorites_json"
        private const val HISTORY_BASE_KEY = "history_json"
        private const val PROGRESS_BASE_KEY = "progress_json"
        private val unsafeScopeCharRegex = Regex("[^A-Za-z0-9_:-]")

        internal fun sanitizeScope(scope: String): String =
            scope.trim().replace(unsafeScopeCharRegex, "_")

        private fun scopedKey(base: String, scope: String): Preferences.Key<String> {
            val trimmed = scope.trim()
            return if (trimmed.isEmpty() || trimmed == DEFAULT_SCOPE) {
                stringPreferencesKey(base)
            } else {
                stringPreferencesKey("${base}_${sanitizeScope(trimmed)}")
            }
        }
    }
}

package org.iptvnator.androidtv.core.storage

import android.content.Context
import androidx.datastore.core.DataStore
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
import org.iptvnator.androidtv.core.network.lenientJson
import java.io.IOException
import java.util.UUID

private val Context.iptvnatorTvDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "iptvnator_tv_prefs"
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
        val favoritesJson = stringPreferencesKey("favorites_json")
        val historyJson = stringPreferencesKey("history_json")
        val progressJson = stringPreferencesKey("progress_json")
    }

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
        var resolved = ""
        dataStore.edit { prefs ->
            val existing = prefs[Keys.deviceId]
            if (!existing.isNullOrBlank()) {
                resolved = existing
            } else {
                resolved = "androidtv-${UUID.randomUUID()}"
                prefs[Keys.deviceId] = resolved
            }
        }
        return resolved
    }

    suspend fun loadLocalFavorites(): List<FavoriteItem> = readJsonList(Keys.favoritesJson)

    suspend fun saveLocalFavorites(items: List<FavoriteItem>) {
        dataStore.edit { prefs ->
            prefs[Keys.favoritesJson] = lenientJson.encodeToString(items)
        }
    }

    suspend fun loadLocalHistory(): List<HistoryItem> = readJsonList(Keys.historyJson)

    suspend fun saveLocalHistory(items: List<HistoryItem>) {
        dataStore.edit { prefs ->
            prefs[Keys.historyJson] = lenientJson.encodeToString(items)
        }
    }

    suspend fun loadLocalProgress(): Map<String, PlaybackProgress> {
        val raw = safePrefs().get(Keys.progressJson) ?: return emptyMap()
        return runCatching {
            lenientJson.decodeFromString<Map<String, PlaybackProgress>>(raw)
        }.getOrDefault(emptyMap())
    }

    suspend fun saveLocalProgress(progress: Map<String, PlaybackProgress>) {
        dataStore.edit { prefs ->
            prefs[Keys.progressJson] = lenientJson.encodeToString(progress)
        }
    }

    suspend fun clearServerState() {
        dataStore.edit { prefs ->
            prefs.remove(Keys.serverUrl)
            prefs.remove(Keys.accessToken)
            prefs.remove(Keys.activeSourceId)
            prefs[Keys.activeProfileId] = "default"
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
        videoAspect = parseEnum(this[Keys.videoAspect], org.iptvnator.androidtv.core.model.VideoAspect.FIT),
        playerBackend = parseEnum(this[Keys.playerBackend], PlayerBackend.MEDIA3),
        themeId = parseEnum(this[Keys.themeId], TvThemeId.GRAPHITE),
        autoFallbackFormat = this[Keys.autoFallbackFormat] ?: true,
        hiddenCategories = this[Keys.hiddenCategories].orEmpty()
    )

    private inline fun <reified E : Enum<E>> parseEnum(raw: String?, fallback: E): E {
        if (raw.isNullOrBlank()) return fallback
        return enumValues<E>().firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: fallback
    }
}

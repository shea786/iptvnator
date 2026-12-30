package org.iptvnator.androidtv.core.network

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.CataloguePage
import org.iptvnator.androidtv.core.model.CatalogueSort
import org.iptvnator.androidtv.core.model.FavoriteItem
import org.iptvnator.androidtv.core.model.HistoryItem
import org.iptvnator.androidtv.core.model.PlaybackProgress
import org.iptvnator.androidtv.core.model.ProfileInfo
import org.iptvnator.androidtv.core.model.ServerInstance
import org.iptvnator.androidtv.core.model.SourceSummary
import java.io.IOException
import java.util.concurrent.TimeUnit

open class ServerApiException(
    val statusCode: Int,
    message: String,
    val errorCode: String? = null
) : IOException(UrlRedactor.redact(message))

class SourceRevisionChangedException(
    val sourceId: String,
    message: String = "Source revision changed (HTTP 412)."
) : ServerApiException(412, message, "catalogue_source_changed")

class UnauthorizedServerException(
    message: String = "Unauthorized (HTTP 401)."
) : ServerApiException(401, message, "unauthorized")

class IptvnatorServerClient(
    private val httpClient: OkHttpClient = defaultHttpClient()
) {
    suspend fun checkHealth(serverUrl: String, accessToken: String = ""): Boolean {
        val url = "${apiRoot(serverUrl)}/health"
        val res = executeGet(url, accessToken, "")
        return res.isSuccessful
    }

    suspend fun getInstance(serverUrl: String, accessToken: String = ""): ServerInstance {
        val res = executeGet("${apiRoot(serverUrl)}/v1/instance", accessToken, "")
        requireSuccess(res)
        return parseServerInstance(res.body)
    }

    suspend fun getSources(
        serverUrl: String,
        accessToken: String = "",
        instanceId: String = ""
    ): List<SourceSummary> {
        val res = executeGet("${apiRoot(serverUrl)}/v1/sources", accessToken, instanceId)
        requireSuccess(res)
        return parseSources(res.body)
    }

    suspend fun getSourceRawM3u(
        serverUrl: String,
        accessToken: String,
        instanceId: String,
        sourceId: String
    ): String? {
        val url = "${apiRoot(serverUrl)}/v1/sources".toHttpUrl().newBuilder()
            .addPathSegment(sourceId)
            .build()
            .toString()
        val res = executeGet(url, accessToken, instanceId)
        if (!res.isSuccessful) return null
        val obj = runCatching { lenientJson.parseToJsonElement(res.body).asObjOrNull() }.getOrNull()
        return obj?.str("rawM3u")?.ifBlank { null }
    }

    suspend fun fetchRawText(url: String): String {
        val req = Request.Builder().url(url).get().build()
        val res = httpClient.newCall(req).awaitBody()
        requireSuccess(res)
        return res.body
    }

    suspend fun getCatalogPage(
        serverUrl: String,
        accessToken: String,
        instanceId: String,
        sourceId: String,
        revision: String,
        kind: CatalogueKind,
        sort: CatalogueSort = CatalogueSort.PROVIDER,
        page: Int = 0,
        limit: Int = 40,
        query: String = "",
        categoryId: String = "",
        refresh: Boolean = false
    ): CataloguePage {
        val httpUrl = "${apiRoot(serverUrl)}/v1/playlists".toHttpUrl().newBuilder()
            .addPathSegment(sourceId)
            .addPathSegment("catalog")
            .addQueryParameter("kind", kind.apiValue)
            .addQueryParameter("sort", sort.apiValue)
            .addQueryParameter("page", page.coerceAtLeast(0).toString())
            .addQueryParameter("limit", limit.coerceIn(1, 200).toString())
            .addQueryParameter("q", query.trim())
            .addQueryParameter("category", categoryId)
            .addQueryParameter("refresh", if (refresh) "1" else "0")
            .build()
        val res = executeGet(httpUrl.toString(), accessToken, instanceId, ifMatch = revision)
        if (res.code == 412) {
            val (_, msg) = extractServerError(res.body, res.code)
            throw SourceRevisionChangedException(sourceId, msg)
        }
        requireSuccess(res)
        return parseCatalogPage(res.body, kind, page, limit)
    }

    suspend fun getProfiles(
        serverUrl: String,
        accessToken: String,
        instanceId: String
    ): List<ProfileInfo> {
        val res = executeGet("${apiRoot(serverUrl)}/v1/profiles", accessToken, instanceId)
        if (res.code in toleratedUnsupportedCodes) return emptyList()
        requireSuccess(res)
        return parseProfiles(res.body)
    }

    suspend fun unlockProfile(
        serverUrl: String,
        accessToken: String,
        instanceId: String,
        profileId: String,
        pin: String
    ): Boolean {
        val url = "${apiRoot(serverUrl)}/v1/profiles".toHttpUrl().newBuilder()
            .addPathSegment(profileId)
            .addPathSegment("unlock")
            .build()
            .toString()
        val payload = buildJsonObject { put("pin", pin) }
        val res = executePost(url, accessToken, instanceId, payload)
        if (res.code in toleratedUnsupportedCodes) return true
        requireSuccess(res)
        val obj = runCatching { lenientJson.parseToJsonElement(res.body).asObjOrNull() }.getOrNull()
        return obj?.boolOrNull("unlocked") ?: true
    }

    suspend fun getFavorites(
        serverUrl: String,
        accessToken: String,
        instanceId: String,
        sourceId: String,
        scope: String = "shared"
    ): List<FavoriteItem>? = fetchPagedSync(
        baseUrl = "${apiRoot(serverUrl)}/v1/favorites/sources",
        sourceId = sourceId,
        accessToken = accessToken,
        instanceId = instanceId,
        scope = scope
    ) { body -> parseFavorites(body, sourceId) }

    suspend fun pushFavoriteOperation(
        serverUrl: String,
        accessToken: String,
        instanceId: String,
        sourceId: String,
        scope: String,
        deviceId: String,
        item: FavoriteItem,
        isMember: Boolean
    ): Boolean {
        val context = fetchSyncContext(serverUrl, accessToken, instanceId, "favorites", sourceId)
            ?: return false
        var revision = 0
        repeat(2) {
            val payload = buildFavoriteOpPayload(instanceId, scope, context, deviceId, item, isMember, revision)
                ?: return false
            val res = executePost("${apiRoot(serverUrl)}/v1/favorites/operations", accessToken, instanceId, payload)
            if (res.code in toleratedSyncCodes) return false
            if (!res.isSuccessful) return false
            val conflictRev = parseConflictRevision(res.body) ?: return true
            revision = conflictRev
        }
        return false
    }

    suspend fun getHistory(
        serverUrl: String,
        accessToken: String,
        instanceId: String,
        sourceId: String,
        scope: String = "shared"
    ): RemoteHistoryResult? {
        val url = "${apiRoot(serverUrl)}/v1/history/sources".toHttpUrl().newBuilder()
            .addPathSegment(sourceId)
            .apply { if (scope != "shared") addQueryParameter("scope", scope) }
            .build()
            .toString()
        val res = executeGet(url, accessToken, instanceId)
        if (res.code in toleratedSyncCodes || !res.isSuccessful) return null
        return runCatching { parseHistory(res.body, sourceId) }.getOrNull()
    }

    suspend fun pushHistoryOperation(
        serverUrl: String,
        accessToken: String,
        instanceId: String,
        sourceId: String,
        scope: String,
        deviceId: String,
        item: HistoryItem
    ): Boolean {
        val remote = getHistory(serverUrl, accessToken, instanceId, sourceId, scope) ?: return false
        val ctx = remote.scope ?: return false
        val payload = buildHistoryOpPayload(instanceId, scope, ctx, deviceId, item, remote.revision)
            ?: return false
        val res = executePost("${apiRoot(serverUrl)}/v1/history/operations", accessToken, instanceId, payload)
        return res.isSuccessful
    }

    suspend fun getActivity(
        serverUrl: String,
        accessToken: String,
        instanceId: String,
        sourceId: String,
        scope: String = "shared"
    ): List<PlaybackProgress>? = fetchPagedSync(
        baseUrl = "${apiRoot(serverUrl)}/v1/activity/sources",
        sourceId = sourceId,
        accessToken = accessToken,
        instanceId = instanceId,
        scope = scope
    ) { body -> parseActivity(body, sourceId) }

    suspend fun pushActivityOperation(
        serverUrl: String,
        accessToken: String,
        instanceId: String,
        sourceId: String,
        scope: String,
        deviceId: String,
        progress: PlaybackProgress
    ): Boolean {
        val context = fetchSyncContext(serverUrl, accessToken, instanceId, "activity", sourceId)
            ?: return false
        var revision = 0
        repeat(2) {
            val payload = buildActivityOpPayload(instanceId, scope, context, deviceId, progress, revision)
                ?: return false
            val res = executePost("${apiRoot(serverUrl)}/v1/activity/operations", accessToken, instanceId, payload)
            if (res.code in toleratedSyncCodes || !res.isSuccessful) return false
            val conflictRev = parseConflictRevision(res.body) ?: return true
            revision = conflictRev
        }
        return false
    }

    private suspend fun <T> fetchPagedSync(
        baseUrl: String,
        sourceId: String,
        accessToken: String,
        instanceId: String,
        scope: String,
        parser: (String) -> Pair<List<T>, String?>
    ): List<T>? {
        val collected = mutableListOf<T>()
        var cursor: String? = null
        repeat(MAX_SYNC_PAGES) {
            val url = baseUrl.toHttpUrl().newBuilder()
                .addPathSegment(sourceId)
                .addPathSegment("items")
                .apply {
                    if (scope != "shared") addQueryParameter("scope", scope)
                    if (!cursor.isNullOrBlank()) addQueryParameter("cursor", cursor)
                }
                .build()
                .toString()
            val res = executeGet(url, accessToken, instanceId)
            if (res.code in toleratedSyncCodes) return null
            if (!res.isSuccessful) return null
            val (pageItems, nextCursor) = runCatching { parser(res.body) }.getOrNull() ?: return null
            collected.addAll(pageItems)
            if (nextCursor.isNullOrBlank()) return collected
            cursor = nextCursor
        }
        return collected
    }

    private suspend fun fetchSyncContext(
        serverUrl: String,
        accessToken: String,
        instanceId: String,
        feature: String,
        sourceId: String
    ): SourceSyncContext? {
        val url = "${apiRoot(serverUrl)}/v1/$feature/sources".toHttpUrl().newBuilder()
            .addPathSegment(sourceId)
            .build()
            .toString()
        val res = executeGet(url, accessToken, instanceId)
        if (res.code in toleratedSyncCodes || !res.isSuccessful) return null
        return runCatching { parseSyncContext(res.body) }.getOrNull()
    }

    private suspend fun executeGet(
        url: String,
        accessToken: String,
        instanceId: String,
        ifMatch: String = ""
    ): HttpResult {
        val builder = Request.Builder().url(url).get()
        applyHeaders(builder, accessToken, instanceId, ifMatch)
        return httpClient.newCall(builder.build()).awaitBody()
    }

    private suspend fun executePost(
        url: String,
        accessToken: String,
        instanceId: String,
        payload: JsonObject
    ): HttpResult {
        val body = payload.toString().toRequestBody(JSON_MEDIA_TYPE)
        val builder = Request.Builder().url(url).post(body)
        applyHeaders(builder, accessToken, instanceId, "")
        return httpClient.newCall(builder.build()).awaitBody()
    }

    private fun applyHeaders(
        builder: Request.Builder,
        accessToken: String,
        instanceId: String,
        ifMatch: String
    ) {
        if (accessToken.isNotBlank()) builder.header("Authorization", "Bearer ${accessToken.trim()}")
        if (instanceId.isNotBlank()) builder.header("X-IPTVnator-Instance-Id", instanceId)
        if (ifMatch.isNotBlank()) builder.header("If-Match", ifMatch)
    }

    private fun requireSuccess(res: HttpResult) {
        if (res.isSuccessful) return
        val (code, message) = extractServerError(res.body, res.code)
        if (res.code == 401) throw UnauthorizedServerException(message)
        throw ServerApiException(res.code, message, code)
    }

    private fun apiRoot(serverUrl: String): String {
        val normalized = UrlRedactor.normalizeServerUrl(serverUrl)
        return if (normalized.endsWith("/api")) normalized else "$normalized/api"
    }

    companion object {
        private const val MAX_SYNC_PAGES = 10
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val toleratedUnsupportedCodes = setOf(404, 405, 501)
        private val toleratedSyncCodes = setOf(404, 405, 409, 501)

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}

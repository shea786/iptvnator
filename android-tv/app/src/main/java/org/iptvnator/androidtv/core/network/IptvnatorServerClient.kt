package org.iptvnator.androidtv.core.network

import kotlinx.coroutines.delay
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
import java.io.BufferedReader
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

open class ServerApiException(
    val statusCode: Int,
    message: String,
    val errorCode: String? = null
) : IOException(UrlRedactor.redact(message))

class SourceRevisionChangedException(
    val sourceId: String,
    message: String = "Source revision changed (HTTP 412).",
    statusCode: Int = 412
) : ServerApiException(statusCode, message, "catalogue_source_changed")

class UnauthorizedServerException(
    message: String = "Unauthorized (HTTP 401)."
) : ServerApiException(401, message, "unauthorized")

data class SyncPushResult(
    val success: Boolean,
    val revision: Int? = null,
    val watched: Boolean? = null,
    val session: ActivitySessionState? = null
)

class IptvnatorServerClient(
    private val httpClient: OkHttpClient = defaultHttpClient()
) {
    private val longReadHttpClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .readTimeout(120, TimeUnit.SECONDS)
            .build()
    }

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
        val res = executeGet(url, accessToken, instanceId, client = longReadHttpClient, maxBytes = MAX_M3U_STREAM_BYTES)
        if (!res.isSuccessful) return null
        val obj = runCatching { lenientJson.parseToJsonElement(res.body).asObjOrNull() }.getOrNull()
        return obj?.str("rawM3u")?.ifBlank { null }
    }

    suspend fun fetchRawText(url: String, userAgent: String = ""): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", resolveUserAgent(userAgent))
            .get()
            .build()
        val res = longReadHttpClient.newCall(req).awaitBody(MAX_M3U_STREAM_BYTES)
        requireSuccess(res)
        return res.body
    }

    suspend fun <T> streamRawText(
        url: String,
        userAgent: String = "",
        maxBytes: Long = MAX_M3U_STREAM_BYTES,
        consumer: (BufferedReader) -> T
    ): T {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", resolveUserAgent(userAgent))
            .get()
            .build()
        return longReadHttpClient.newCall(req).awaitStream(maxBytes, consumer)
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
        val safePage = page.coerceIn(0, 1_000_000)
        val safeLimit = limit.coerceIn(1, 100)
        val safeQuery = stripControlChars(query).trim().take(200)
        val safeCategory = stripControlChars(categoryId).take(128)
        val httpUrl = "${apiRoot(serverUrl)}/v1/playlists".toHttpUrl().newBuilder()
            .addPathSegment(sourceId)
            .addPathSegment("catalog")
            .addQueryParameter("kind", kind.apiValue)
            .addQueryParameter("sort", sort.apiValue)
            .addQueryParameter("page", safePage.toString())
            .addQueryParameter("limit", safeLimit.toString())
            .addQueryParameter("q", safeQuery)
            .addQueryParameter("category", safeCategory)
            .addQueryParameter("refresh", if (refresh) "1" else "0")
            .build()
            .toString()

        var attempt = 0
        while (true) {
            val res = executeGet(
                url = httpUrl,
                accessToken = accessToken,
                instanceId = instanceId,
                ifMatch = revision,
                client = longReadHttpClient
            )
            if (res.code == 503) {
                val (code, _) = extractServerError(res.body, res.code)
                if ((code == null || code == "catalogue_busy") && attempt < CATALOG_BUSY_BACKOFF_MS.size) {
                    delay(CATALOG_BUSY_BACKOFF_MS[attempt])
                    attempt++
                    continue
                }
            }
            if (res.code == 412) {
                val (_, msg) = extractServerError(res.body, res.code)
                throw SourceRevisionChangedException(sourceId, msg, 412)
            }
            if (res.code == 409) {
                val (code, msg) = extractServerError(res.body, res.code)
                if (code == "catalogue_source_changed") {
                    throw SourceRevisionChangedException(sourceId, msg, 409)
                }
                throw ServerApiException(res.code, msg, code)
            }
            requireSuccess(res)
            return parseCatalogPage(res.body, kind, safePage, safeLimit)
        }
    }

    suspend fun getProfiles(
        serverUrl: String,
        accessToken: String,
        instanceId: String
    ): List<ProfileInfo> {
        val res = executeGet("${apiRoot(serverUrl)}/v1/profiles", accessToken, instanceId)
        if (res.code in toleratedProfileListCodes) return emptyList()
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
        if (res.code == 405 || res.code == 501) return true
        if (res.code == 404) return false
        requireSuccess(res)
        val obj = runCatching { lenientJson.parseToJsonElement(res.body).asObjOrNull() }.getOrNull()
        return obj?.boolOrNull("unlocked") ?: false
    }

    suspend fun getFavoritesPaged(
        serverUrl: String,
        accessToken: String,
        instanceId: String,
        sourceId: String,
        scope: String = "shared"
    ): PagedSyncResult<FavoriteItem>? = fetchPagedSync(
        baseUrl = "${apiRoot(serverUrl)}/v1/favorites/sources",
        sourceId = sourceId,
        accessToken = accessToken,
        instanceId = instanceId,
        scope = scope
    ) { body -> parseFavoritesDetailed(body, sourceId) }

    suspend fun getFavorites(
        serverUrl: String,
        accessToken: String,
        instanceId: String,
        sourceId: String,
        scope: String = "shared"
    ): List<FavoriteItem>? = getFavoritesPaged(serverUrl, accessToken, instanceId, sourceId, scope)?.items

    suspend fun pushFavoriteOperationWithResult(
        serverUrl: String,
        accessToken: String,
        instanceId: String,
        sourceId: String,
        scope: String,
        deviceId: String,
        item: FavoriteItem,
        isMember: Boolean,
        expectedRevision: Int = 0
    ): SyncPushResult {
        val context = fetchSyncContext(serverUrl, accessToken, instanceId, "favorites", sourceId)
            ?: return SyncPushResult(false)
        var revision = expectedRevision.coerceAtLeast(0)
        repeat(2) {
            val payload = buildFavoriteOpPayload(instanceId, scope, context, deviceId, item, isMember, revision)
                ?: return SyncPushResult(false)
            val res = executePost("${apiRoot(serverUrl)}/v1/favorites/operations", accessToken, instanceId, payload)
            if (res.code in toleratedSyncCodes) return SyncPushResult(false)
            requireSuccess(res)
            val parsed = parseOperationApplyResponse(res.body)
            if (parsed == null || parsed.status.isBlank() || parsed.status == "applied") {
                return SyncPushResult(
                    success = true,
                    revision = parsed?.revision ?: (revision + 1)
                )
            }
            val conflictRev = if (parsed.status == "conflict") parsed.revision else null
            if (conflictRev != null) {
                revision = conflictRev
            } else {
                return SyncPushResult(false, revision = parsed.revision)
            }
        }
        return SyncPushResult(false)
    }

    suspend fun pushFavoriteOperation(
        serverUrl: String,
        accessToken: String,
        instanceId: String,
        sourceId: String,
        scope: String,
        deviceId: String,
        item: FavoriteItem,
        isMember: Boolean
    ): Boolean = pushFavoriteOperationWithResult(
        serverUrl, accessToken, instanceId, sourceId, scope, deviceId, item, isMember, expectedRevision = 0
    ).success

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
        if (res.code in toleratedSyncCodes) return null
        requireSuccess(res)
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
        var baseRevision = remote.revision
        repeat(2) {
            val payload = buildHistoryOpPayload(instanceId, scope, ctx, deviceId, item, baseRevision)
                ?: return false
            val res = executePost("${apiRoot(serverUrl)}/v1/history/operations", accessToken, instanceId, payload)
            if (res.code in toleratedSyncCodes) return false
            requireSuccess(res)
            val parsed = parseHistoryOpResponse(res.body) ?: return true
            if (parsed.applied) return true
            val returnedRevision = parsed.revision ?: return false
            baseRevision = returnedRevision
        }
        return false
    }

    suspend fun getActivityPaged(
        serverUrl: String,
        accessToken: String,
        instanceId: String,
        sourceId: String,
        scope: String = "shared"
    ): PagedSyncResult<PlaybackProgress>? = fetchPagedSync(
        baseUrl = "${apiRoot(serverUrl)}/v1/activity/sources",
        sourceId = sourceId,
        accessToken = accessToken,
        instanceId = instanceId,
        scope = scope
    ) { body -> parseActivityDetailed(body, sourceId) }

    suspend fun getActivity(
        serverUrl: String,
        accessToken: String,
        instanceId: String,
        sourceId: String,
        scope: String = "shared"
    ): List<PlaybackProgress>? = getActivityPaged(serverUrl, accessToken, instanceId, sourceId, scope)?.items

    suspend fun pushActivityOperationWithResult(
        serverUrl: String,
        accessToken: String,
        instanceId: String,
        sourceId: String,
        scope: String,
        deviceId: String,
        progress: PlaybackProgress,
        expectedRevision: Int = 0,
        session: ActivitySessionState? = null
    ): SyncPushResult {
        if (progress.kind == CatalogueKind.LIVE) return SyncPushResult(false)
        val context = fetchSyncContext(serverUrl, accessToken, instanceId, "activity", sourceId)
            ?: return SyncPushResult(false)
        var revision = expectedRevision.coerceAtLeast(0)
        val opsUrl = "${apiRoot(serverUrl)}/v1/activity/operations"

        if (session != null) {
            val nextSeq = session.sequence + 1
            val cpPayload = buildActivityCheckpointPayload(
                instanceId, scope, context, deviceId, progress,
                generation = session.generation, sessionId = session.sessionId, sequence = nextSeq
            ) ?: return SyncPushResult(false)
            val cpRes = executePost(opsUrl, accessToken, instanceId, cpPayload)
            if (cpRes.code in toleratedSyncCodes) return SyncPushResult(false)
            requireSuccess(cpRes)
            val cpParsed = parseOperationApplyResponse(cpRes.body)
            if (cpParsed == null || cpParsed.status.isBlank() || cpParsed.status == "applied") {
                return SyncPushResult(
                    success = true,
                    revision = cpParsed?.revision ?: (revision + 1),
                    watched = cpParsed?.watched,
                    session = session.copy(sequence = nextSeq)
                )
            }
            if (cpParsed.status == "conflict" && cpParsed.revision != null) {
                revision = cpParsed.revision
            }
        }

        val sessionId = UUID.randomUUID().toString()
        var generation: Int? = null
        var beginAttempt = 0
        while (beginAttempt < 2) {
            beginAttempt++
            val beginPayload = buildActivityBeginPayload(
                instanceId, scope, context, deviceId, progress, revision, sessionId
            ) ?: return SyncPushResult(false)
            val beginRes = executePost(opsUrl, accessToken, instanceId, beginPayload)
            if (beginRes.code in toleratedSyncCodes) return SyncPushResult(false)
            requireSuccess(beginRes)
            val beginParsed = parseOperationApplyResponse(beginRes.body)
            if (beginParsed == null || beginParsed.status.isBlank() || beginParsed.status == "applied") {
                generation = beginParsed?.generation ?: 1
                revision = beginParsed?.revision ?: (revision + 1)
                break
            }
            if (beginParsed.status == "conflict" && beginParsed.revision != null) {
                revision = beginParsed.revision
            } else {
                return SyncPushResult(false, revision = beginParsed.revision)
            }
        }
        val activeGen = generation ?: return SyncPushResult(false, revision = revision)
        val cpPayload = buildActivityCheckpointPayload(
            instanceId, scope, context, deviceId, progress,
            generation = activeGen, sessionId = sessionId, sequence = 1
        ) ?: return SyncPushResult(false, revision = revision)
        val cpRes = executePost(opsUrl, accessToken, instanceId, cpPayload)
        if (cpRes.code in toleratedSyncCodes) return SyncPushResult(false)
        requireSuccess(cpRes)
        val cpParsed = parseOperationApplyResponse(cpRes.body)
        if (cpParsed == null || cpParsed.status.isBlank() || cpParsed.status == "applied") {
            return SyncPushResult(
                success = true,
                revision = cpParsed?.revision ?: (revision + 1),
                watched = cpParsed?.watched,
                session = ActivitySessionState(sessionId = sessionId, generation = activeGen, sequence = 1)
            )
        }
        return SyncPushResult(false, revision = cpParsed.revision, watched = cpParsed.watched)
    }

    suspend fun pushActivityOperation(
        serverUrl: String,
        accessToken: String,
        instanceId: String,
        sourceId: String,
        scope: String,
        deviceId: String,
        progress: PlaybackProgress
    ): Boolean = pushActivityOperationWithResult(
        serverUrl, accessToken, instanceId, sourceId, scope, deviceId, progress,
        expectedRevision = 0, session = null
    ).success

    private suspend fun <T> fetchPagedSync(
        baseUrl: String,
        sourceId: String,
        accessToken: String,
        instanceId: String,
        scope: String,
        parser: (String) -> PagedSyncPage<T>
    ): PagedSyncResult<T>? {
        val collected = mutableListOf<T>()
        val revisions = mutableMapOf<String, Int>()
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
            requireSuccess(res)
            val page = runCatching { parser(res.body) }.getOrNull() ?: return null
            collected.addAll(page.items)
            revisions.putAll(page.revisions)
            if (page.nextCursor.isNullOrBlank()) {
                return PagedSyncResult(collected, revisions, truncated = false)
            }
            cursor = page.nextCursor
        }
        return PagedSyncResult(collected, revisions, truncated = true)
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
        if (res.code in toleratedSyncCodes) return null
        requireSuccess(res)
        return runCatching { parseSyncContext(res.body) }.getOrNull()
    }

    private suspend fun executeGet(
        url: String,
        accessToken: String,
        instanceId: String,
        ifMatch: String = "",
        client: OkHttpClient = httpClient,
        maxBytes: Long = DEFAULT_MAX_BODY_BYTES
    ): HttpResult {
        val builder = Request.Builder().url(url).get()
        applyHeaders(builder, accessToken, instanceId, ifMatch)
        return client.newCall(builder.build()).awaitBody(maxBytes)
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

    private fun stripControlChars(raw: String): String =
        raw.filter { it.code >= 32 && it.code != 127 }

    companion object {
        internal const val MAX_SYNC_PAGES = 50
        private val CATALOG_BUSY_BACKOFF_MS = longArrayOf(800L, 1600L)
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val toleratedProfileListCodes = setOf(404, 405, 501)
        private val toleratedSyncCodes = setOf(404, 405, 501)

        fun defaultHttpClient(): OkHttpClient = sharedBaseHttpClient.newBuilder().build()
    }
}

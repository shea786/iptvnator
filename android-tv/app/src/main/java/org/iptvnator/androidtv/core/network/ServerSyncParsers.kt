package org.iptvnator.androidtv.core.network

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import org.iptvnator.androidtv.core.model.CatalogueCategory
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.CataloguePage
import org.iptvnator.androidtv.core.model.FavoriteItem
import org.iptvnator.androidtv.core.model.HistoryItem
import org.iptvnator.androidtv.core.model.PlaybackProgress
import org.iptvnator.androidtv.core.model.ProfileInfo
import org.iptvnator.androidtv.core.model.ServerInstance
import org.iptvnator.androidtv.core.model.SourceSummary
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

data class SourceSyncContext(
    val sourceId: String,
    val sourceIncarnation: String,
    val provider: String
)

data class RemoteHistoryResult(
    val scope: SourceSyncContext?,
    val revision: Int,
    val items: List<HistoryItem>,
    val cleared: Int = 0
)

data class PagedSyncPage<T>(
    val items: List<T>,
    val revisions: Map<String, Int>,
    val nextCursor: String?
)

data class PagedSyncResult<T>(
    val items: List<T>,
    val revisions: Map<String, Int> = emptyMap(),
    val truncated: Boolean = false
)

data class ActivitySessionState(
    val sessionId: String,
    val generation: Int,
    val sequence: Int
)

data class OperationApplyResponse(
    val status: String,
    val reason: String = "",
    val revision: Int? = null,
    val generation: Int? = null,
    val watched: Boolean? = null
)

data class HistoryOpResponse(
    val applied: Boolean,
    val revision: Int?
)

private val positiveIntIdRegex = Regex("^[1-9][0-9]*$")
private val sha256HexRegex = Regex("^[a-fA-F0-9]{64}$")

internal fun isSha256Hex(value: String): Boolean = sha256HexRegex.matches(value)

internal fun parseServerInstance(body: String): ServerInstance {
    val obj = lenientJson.parseToJsonElement(body).asObjOrNull()
        ?: throw ServerApiException(502, "Invalid server instance payload.")
    val caps = obj.arrOrNull("capabilities")
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
        ?.toSet()
        ?: emptySet()
    return ServerInstance(
        instanceId = obj.str("instanceId"),
        service = obj.str("service").ifBlank { "iptvnator" },
        apiVersion = obj.intOrNull("apiVersion") ?: 1,
        storage = obj.str("storage").ifBlank { "server" },
        auth = obj.str("auth").ifBlank { "none" },
        capabilities = caps
    )
}

internal fun parseSources(body: String): List<SourceSummary> {
    val root = lenientJson.parseToJsonElement(body)
    val items: JsonArray = when (root) {
        is JsonObject -> root.arrOrNull("entries", "sources", "items") ?: return emptyList()
        is JsonArray -> root
        else -> return emptyList()
    }
    return items.mapNotNull { element ->
        val obj = element.asObjOrNull() ?: return@mapNotNull null
        val src = obj.objOrNull("source") ?: obj
        val id = src.str("id", "_id")
        if (id.isBlank()) return@mapNotNull null
        val rawKind = src.str("kind").lowercase(Locale.US)
        val normalizedKind = if (rawKind.startsWith("m3u")) "m3u" else rawKind.ifBlank { "xtream" }
        SourceSummary(
            id = id,
            title = src.str("title", "name").ifBlank { id },
            kind = normalizedKind,
            revision = obj.str("revision").ifBlank { src.str("revision") },
            serverUrl = src.str("serverUrl", "portalUrl"),
            username = src.str("username"),
            password = src.str("password"),
            playlistUrl = src.str("playlistUrl", "url"),
            userAgent = src.str("userAgent")
        )
    }
}

internal fun parseCatalogPage(
    body: String,
    kind: CatalogueKind,
    fallbackPage: Int,
    fallbackLimit: Int
): CataloguePage {
    val obj = lenientJson.parseToJsonElement(body).asObjOrNull()
        ?: throw ServerApiException(502, "Invalid catalog payload.")
    val categories = obj.arrOrNull("categories").orEmpty().mapNotNull { entry ->
        val cat = entry.asObjOrNull() ?: return@mapNotNull null
        val id = cat.str("id", "category_id")
        if (id.isBlank()) return@mapNotNull null
        CatalogueCategory(id = id, name = cat.str("name", "category_name").ifBlank { id })
    }
    val items = obj.arrOrNull("items").orEmpty().mapNotNull { entry ->
        parseCatalogItem(entry.asObjOrNull() ?: return@mapNotNull null, kind)
    }
    return CataloguePage(
        categories = categories,
        items = items,
        page = obj.intOrNull("page") ?: fallbackPage,
        limit = obj.intOrNull("limit") ?: fallbackLimit,
        total = obj.intOrNull("total") ?: items.size,
        revision = obj.longOrNull("revision") ?: 0L,
        sourceEtag = obj.str("sourceEtag")
    )
}

private fun parseCatalogItem(obj: JsonObject, kind: CatalogueKind): CatalogueItem? {
    val id = when (kind) {
        CatalogueKind.SERIES -> obj.str("series_id", "id", "stream_id")
        CatalogueKind.LIVE, CatalogueKind.MOVIE -> obj.str("stream_id", "id")
    }
    if (id.isBlank()) return null
    val imageUrl = when (kind) {
        CatalogueKind.LIVE -> obj.firstStringFromFieldOrArray("stream_icon", "cover")
        CatalogueKind.MOVIE -> obj.firstStringFromFieldOrArray("stream_icon", "cover")
        CatalogueKind.SERIES -> obj.firstStringFromFieldOrArray("cover", "stream_icon")
    }
    return CatalogueItem(
        id = id,
        name = obj.str("name", "title", "original_name", "o_name").ifBlank { id },
        kind = kind,
        categoryId = obj.str("category_id", "categoryId"),
        imageUrl = imageUrl,
        containerExtension = obj.str("container_extension", "containerExtension").ifBlank { "mp4" },
        rating = obj.str("rating", "rating_imdb"),
        added = obj.str("added", "last_modified"),
        directUrl = obj.str("direct_source", "directUrl")
    )
}

internal fun parseProfiles(body: String): List<ProfileInfo> {
    val root = lenientJson.parseToJsonElement(body)
    val list: JsonArray = when (root) {
        is JsonObject -> {
            if (root.boolOrNull("enabled") == false) return emptyList()
            root.arrOrNull("profiles") ?: return emptyList()
        }
        is JsonArray -> root
        else -> return emptyList()
    }
    return list.mapNotNull { entry ->
        val obj = entry.asObjOrNull() ?: return@mapNotNull null
        val id = obj.str("id")
        if (id.isBlank()) return@mapNotNull null
        ProfileInfo(
            id = id,
            scope = obj.str("scope").ifBlank { "shared" },
            name = obj.str("name").ifBlank { id },
            colour = obj.str("colour", "color").ifBlank { "#3b82f6" },
            hasPin = obj.boolOrNull("hasPin") ?: false,
            kids = obj.boolOrNull("kids") ?: false,
            sortOrder = obj.intOrNull("sortOrder") ?: 0
        )
    }.sortedBy { it.sortOrder }
}

internal fun parseSyncContext(body: String): SourceSyncContext? {
    val obj = lenientJson.parseToJsonElement(body).asObjOrNull() ?: return null
    val sourceId = obj.str("sourceId")
    val incarnation = obj.str("sourceIncarnation")
    val provider = obj.str("provider")
    if (sourceId.isBlank() || incarnation.isBlank() || provider.isBlank()) return null
    return SourceSyncContext(sourceId, incarnation, provider)
}

internal fun favoriteContentKey(content: JsonObject): String? {
    return when (content.str("provider")) {
        "xtream" -> {
            val kind = content.str("kind")
            val id = content.str("id")
            if (kind.isNotBlank() && id.isNotBlank()) "xtream|$kind|$id" else null
        }
        "m3u" -> {
            val hash = content.str("urlHash").lowercase(Locale.US)
            if (hash.isNotBlank()) "m3u|$hash" else null
        }
        else -> null
    }
}

internal fun favoriteSyncKey(provider: String, item: FavoriteItem): String? = when (provider) {
    "xtream" -> if (positiveIntIdRegex.matches(item.itemId)) {
        "xtream|${item.kind.apiValue}|${item.itemId}"
    } else null
    "m3u" -> {
        val hash = when {
            item.directUrl.isNotBlank() -> sha256Hex(item.directUrl)
            isSha256Hex(item.itemId) -> item.itemId.lowercase(Locale.US)
            else -> return null
        }
        "m3u|$hash"
    }
    else -> null
}

internal fun activityContentKey(content: JsonObject): String? {
    val provider = content.str("provider")
    val kind = content.str("kind")
    return when {
        provider == "xtream" && kind == "episode" -> {
            val seriesId = content.str("seriesId")
            val id = content.str("id")
            if (seriesId.isNotBlank() && id.isNotBlank()) "xtream|episode|$seriesId|$id" else null
        }
        provider == "xtream" && kind == "vod" -> {
            val id = content.str("id")
            if (id.isNotBlank()) "xtream|vod|$id" else null
        }
        provider == "m3u" -> {
            val hash = content.str("urlHash").lowercase(Locale.US)
            if (hash.isNotBlank()) "m3u|$hash" else null
        }
        else -> null
    }
}

internal fun activitySyncKey(progress: PlaybackProgress): String? {
    if (progress.kind == CatalogueKind.LIVE || !positiveIntIdRegex.matches(progress.itemId)) return null
    return if (progress.kind == CatalogueKind.SERIES) {
        if (!positiveIntIdRegex.matches(progress.seriesId)) null
        else "xtream|episode|${progress.seriesId}|${progress.itemId}"
    } else {
        "xtream|vod|${progress.itemId}"
    }
}

internal fun parseFavoritesDetailed(body: String, sourceId: String): PagedSyncPage<FavoriteItem> {
    val obj = lenientJson.parseToJsonElement(body).asObjOrNull()
        ?: return PagedSyncPage(emptyList(), emptyMap(), null)
    val cursor = obj.str("cursor").ifBlank { null }
    val revisions = mutableMapOf<String, Int>()
    val entries = obj.arrOrNull("entries")
    if (entries != null) {
        val mapped = entries.mapNotNull { elem ->
            val entry = elem.asObjOrNull() ?: return@mapNotNull null
            val state = entry.objOrNull("state") ?: return@mapNotNull null
            val content = entry.objOrNull("address")?.objOrNull("content") ?: return@mapNotNull null
            favoriteContentKey(content)?.let { key ->
                state.intOrNull("revision")?.let { rev -> revisions[key] = rev }
            }
            if (state.boolOrNull("member") == false) return@mapNotNull null
            val provider = content.str("provider")
            val id = if (provider == "m3u") {
                content.str("urlHash").lowercase(Locale.US)
            } else {
                content.str("id", "urlHash")
            }
            if (id.isBlank()) return@mapNotNull null
            val snap = state.objOrNull("snapshot")
            val kind = CatalogueKind.fromApi(content.str("kind").ifBlank { "live" })
            FavoriteItem(
                sourceId = entry.objOrNull("address")?.str("sourceId")?.ifBlank { sourceId } ?: sourceId,
                itemId = id,
                kind = kind,
                name = snap?.str("title").orEmpty().ifBlank { id },
                categoryId = snap?.str("categoryId").orEmpty(),
                addedAtMs = snap?.longOrNull("addedAtMs") ?: 0L
            )
        }
        return PagedSyncPage(mapped, revisions, cursor)
    }
    val flat = obj.arrOrNull("items").orEmpty().mapNotNull { elem ->
        val item = elem.asObjOrNull() ?: return@mapNotNull null
        val id = item.str("itemId", "id")
        if (id.isBlank()) return@mapNotNull null
        FavoriteItem(
            sourceId = item.str("sourceId").ifBlank { sourceId },
            itemId = id,
            kind = CatalogueKind.fromApi(item.str("kind")),
            name = item.str("name", "title").ifBlank { id },
            imageUrl = item.str("imageUrl"),
            containerExtension = item.str("containerExtension").ifBlank { "mp4" },
            categoryId = item.str("categoryId"),
            addedAtMs = item.longOrNull("addedAtMs") ?: 0L
        )
    }
    return PagedSyncPage(flat, revisions, cursor)
}

internal fun parseFavorites(body: String, sourceId: String): Pair<List<FavoriteItem>, String?> {
    val page = parseFavoritesDetailed(body, sourceId)
    return page.items to page.nextCursor
}

internal fun parseHistory(body: String, sourceId: String): RemoteHistoryResult {
    val obj = lenientJson.parseToJsonElement(body).asObjOrNull()
        ?: return RemoteHistoryResult(null, 0, emptyList(), 0)
    val scope = obj.objOrNull("scope")?.let { sc ->
        val sId = sc.str("sourceId").ifBlank { sourceId }
        val inc = sc.str("sourceIncarnation")
        val prov = sc.str("provider")
        if (inc.isNotBlank() && prov.isNotBlank()) SourceSyncContext(sId, inc, prov) else null
    }
    val state = obj.objOrNull("state")
    val revision = state?.intOrNull("revision") ?: obj.intOrNull("revision") ?: 0
    val cleared = state?.intOrNull("cleared") ?: obj.intOrNull("cleared") ?: 0
    val rawItems = state?.arrOrNull("items") ?: obj.arrOrNull("items").orEmpty()
    val items = rawItems.mapNotNull { elem ->
        val entry = elem.asObjOrNull() ?: return@mapNotNull null
        if (entry.boolOrNull("removed") == true) return@mapNotNull null
        val itemRevision = entry.intOrNull("revision")
        if ((itemRevision != null && itemRevision <= cleared) || (itemRevision == null && cleared > 0)) {
            return@mapNotNull null
        }
        val ref = entry.objOrNull("reference")
        val snap = entry.objOrNull("snapshot")
        val provider = ref?.str("provider")
        val id = if (provider == "m3u") {
            ref.str("urlHash").lowercase(Locale.US)
        } else {
            ref?.str("id", "urlHash")?.ifBlank { null } ?: entry.str("itemId", "id")
        }
        if (id.isBlank()) return@mapNotNull null
        val kindStr = ref?.str("kind")?.ifBlank { null } ?: entry.str("kind")
        val kind = CatalogueKind.fromApi(kindStr)
        val seriesId = entry.str("seriesId").ifBlank {
            if (kind == CatalogueKind.SERIES && provider != "m3u") id else ""
        }
        HistoryItem(
            sourceId = entry.str("sourceId").ifBlank { sourceId },
            itemId = id,
            kind = kind,
            name = snap?.str("title")?.ifBlank { null } ?: entry.str("name", "title").ifBlank { id },
            imageUrl = entry.str("imageUrl"),
            containerExtension = entry.str("containerExtension").ifBlank { "mp4" },
            seriesId = seriesId,
            watchedAtMs = entry.longOrNull("viewedAt", "watchedAtMs") ?: 0L
        )
    }.sortedByDescending { it.watchedAtMs }
    return RemoteHistoryResult(scope, revision, items, cleared)
}

internal fun parseActivityDetailed(body: String, sourceId: String): PagedSyncPage<PlaybackProgress> {
    val obj = lenientJson.parseToJsonElement(body).asObjOrNull()
        ?: return PagedSyncPage(emptyList(), emptyMap(), null)
    val cursor = obj.str("cursor").ifBlank { null }
    val revisions = mutableMapOf<String, Int>()
    val entries = obj.arrOrNull("entries")
    if (entries != null) {
        val mapped = entries.mapNotNull { elem ->
            val entry = elem.asObjOrNull() ?: return@mapNotNull null
            val content = entry.objOrNull("address")?.objOrNull("content") ?: return@mapNotNull null
            val state = entry.objOrNull("state") ?: return@mapNotNull null
            activityContentKey(content)?.let { key ->
                state.intOrNull("revision")?.let { rev -> revisions[key] = rev }
            }
            val watched = state.boolOrNull("watched") ?: false
            val resume = state.objOrNull("resume")
            if (resume == null && !watched) return@mapNotNull null
            val provider = content.str("provider")
            val id = if (provider == "m3u") {
                content.str("urlHash").lowercase(Locale.US)
            } else {
                content.str("id", "urlHash")
            }
            if (id.isBlank()) return@mapNotNull null
            val kind = if (content.str("kind") == "episode") CatalogueKind.SERIES else CatalogueKind.MOVIE
            val meta = state.objOrNull("positionMetadata")
            val posSec = resume?.doubleOrNull("positionSeconds") ?: 0.0
            val durSec = resume?.doubleOrNull("durationSeconds") ?: 0.0
            val updatedRaw = meta?.str("playedAt")?.ifBlank { null } ?: state.str("updatedAt")
            PlaybackProgress(
                sourceId = entry.objOrNull("address")?.str("sourceId")?.ifBlank { sourceId } ?: sourceId,
                itemId = id,
                kind = kind,
                name = meta?.str("title").orEmpty().ifBlank { id },
                seriesId = content.str("seriesId"),
                positionMs = (posSec * 1000.0).toLong().coerceAtLeast(0L),
                durationMs = (durSec * 1000.0).toLong().coerceAtLeast(0L),
                updatedAtMs = parseIsoOrDateTimeToEpochMs(updatedRaw),
                watched = watched
            )
        }
        return PagedSyncPage(mapped, revisions, cursor)
    }
    val flat = obj.arrOrNull("items").orEmpty().mapNotNull { elem ->
        val item = elem.asObjOrNull() ?: return@mapNotNull null
        val id = item.str("itemId", "id")
        if (id.isBlank()) return@mapNotNull null
        PlaybackProgress(
            sourceId = item.str("sourceId").ifBlank { sourceId },
            itemId = id,
            kind = CatalogueKind.fromApi(item.str("kind").ifBlank { "movie" }),
            name = item.str("name", "title").ifBlank { id },
            imageUrl = item.str("imageUrl"),
            containerExtension = item.str("containerExtension").ifBlank { "mp4" },
            seriesId = item.str("seriesId"),
            positionMs = item.longOrNull("positionMs") ?: 0L,
            durationMs = item.longOrNull("durationMs") ?: 0L,
            updatedAtMs = item.longOrNull("updatedAtMs") ?: 0L,
            watched = item.boolOrNull("watched") ?: false
        )
    }
    return PagedSyncPage(flat, revisions, cursor)
}

internal fun parseActivity(body: String, sourceId: String): Pair<List<PlaybackProgress>, String?> {
    val page = parseActivityDetailed(body, sourceId)
    return page.items to page.nextCursor
}

internal fun buildFavoriteReference(
    provider: String,
    kind: CatalogueKind,
    itemId: String,
    directUrl: String = ""
): JsonObject? = when (provider) {
    "xtream" -> if (!positiveIntIdRegex.matches(itemId)) null else buildJsonObject {
        put("provider", "xtream")
        put("kind", kind.apiValue)
        put("id", itemId)
    }
    "m3u" -> {
        val hash = when {
            directUrl.isNotBlank() -> sha256Hex(directUrl)
            isSha256Hex(itemId) -> itemId.lowercase(Locale.US)
            else -> return null
        }
        buildJsonObject {
            put("provider", "m3u")
            put("version", 1)
            put("urlHash", hash)
        }
    }
    else -> null
}

internal fun buildFavoriteOpPayload(
    instanceId: String,
    scope: String,
    context: SourceSyncContext,
    deviceId: String,
    item: FavoriteItem,
    isMember: Boolean,
    expectedRevision: Int
): JsonObject? {
    val ref = buildFavoriteReference(context.provider, item.kind, item.itemId, item.directUrl) ?: return null
    val title = sanitizeSnapshotTitle(item.name)
    val categoryId = sanitizeSnapshotCategoryId(item.categoryId)
    return buildJsonObject {
        put("address", buildJsonObject {
            put("instanceId", instanceId)
            put("scope", scope)
            put("sourceId", context.sourceId)
            put("sourceIncarnation", context.sourceIncarnation)
            put("content", ref)
        })
        put("operation", buildJsonObject {
            put("operationId", UUID.randomUUID().toString())
            put("deviceId", deviceId)
            put("expectedRevision", expectedRevision)
            put("member", isMember)
            if (title.isNotEmpty() || categoryId.isNotEmpty()) {
                put("snapshot", buildJsonObject {
                    if (title.isNotEmpty()) put("title", title)
                    if (categoryId.isNotEmpty()) put("categoryId", categoryId)
                })
            }
        })
    }
}

internal fun buildHistoryOpPayload(
    instanceId: String,
    scope: String,
    context: SourceSyncContext,
    deviceId: String,
    item: HistoryItem,
    baseRevision: Int
): JsonObject? {
    val refId = if (context.provider == "xtream" && item.kind == CatalogueKind.SERIES) {
        item.seriesId.ifBlank { item.itemId }
    } else {
        item.itemId
    }
    val ref = buildFavoriteReference(context.provider, item.kind, refId, item.directUrl) ?: return null
    val title = sanitizeSnapshotTitle(item.name)
    return buildJsonObject {
        put("scope", buildJsonObject {
            put("instanceId", instanceId)
            put("sourceId", context.sourceId)
            put("sourceIncarnation", context.sourceIncarnation)
            put("provider", context.provider)
            if (scope != "shared") put("personalScope", scope)
        })
        put("operation", buildJsonObject {
            put("operationId", UUID.randomUUID().toString())
            put("deviceId", deviceId)
            put("kind", "touch")
            put("baseRevision", baseRevision)
            put("viewedAt", item.watchedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis())
            put("reference", ref)
            if (title.isNotEmpty()) put("snapshot", buildJsonObject { put("title", title) })
        })
    }
}

private fun buildActivityAddressAndMeta(
    instanceId: String,
    scope: String,
    context: SourceSyncContext,
    progress: PlaybackProgress
): Pair<JsonObject, JsonObject>? {
    if (context.provider != "xtream") return null
    if (progress.kind == CatalogueKind.LIVE) return null
    if (!positiveIntIdRegex.matches(progress.itemId)) return null
    val contentNum = progress.itemId.toLongOrNull() ?: return null
    val isEpisode = progress.kind == CatalogueKind.SERIES
    val seriesNum = if (isEpisode) {
        if (!positiveIntIdRegex.matches(progress.seriesId)) return null
        progress.seriesId.toLongOrNull() ?: return null
    } else null
    val content = buildJsonObject {
        put("provider", "xtream")
        if (isEpisode) {
            put("kind", "episode")
            put("seriesId", progress.seriesId)
            put("id", progress.itemId)
        } else {
            put("kind", "vod")
            put("id", progress.itemId)
        }
    }
    val address = buildJsonObject {
        put("instanceId", instanceId)
        put("scope", scope)
        put("sourceId", context.sourceId)
        put("sourceIncarnation", context.sourceIncarnation)
        put("content", content)
    }
    val title = sanitizeSnapshotTitle(progress.name)
    val playedAtMs = progress.updatedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
    val meta = buildJsonObject {
        put("contentXtreamId", contentNum)
        if (seriesNum != null) put("seriesXtreamId", seriesNum)
        if (title.isNotEmpty()) put("title", title)
        put("playedAt", formatEpochMsIsoUtc(playedAtMs))
    }
    return address to meta
}

private fun buildActivityResumeJson(progress: PlaybackProgress): JsonObject {
    val posSec = (progress.positionMs / 1000L).coerceAtLeast(0L)
    val durSec = progress.durationMs / 1000L
    return buildJsonObject {
        put("positionSeconds", posSec)
        if (durSec > 0L) put("durationSeconds", durSec)
    }
}

internal fun buildActivityOpPayload(
    instanceId: String,
    scope: String,
    context: SourceSyncContext,
    deviceId: String,
    progress: PlaybackProgress,
    expectedRevision: Int,
    preserveWatched: Boolean = false
): JsonObject? {
    val (address, meta) = buildActivityAddressAndMeta(instanceId, scope, context, progress) ?: return null
    return buildJsonObject {
        put("address", address)
        put("operation", buildJsonObject {
            put("operationId", UUID.randomUUID().toString())
            put("deviceId", deviceId)
            put("kind", "import")
            put("expectedRevision", expectedRevision)
            put("watched", progress.isFinished || preserveWatched)
            put("resume", buildActivityResumeJson(progress))
            put("positionMetadata", meta)
        })
    }
}

internal fun buildActivityBeginPayload(
    instanceId: String,
    scope: String,
    context: SourceSyncContext,
    deviceId: String,
    progress: PlaybackProgress,
    expectedRevision: Int,
    sessionId: String
): JsonObject? {
    val (address, meta) = buildActivityAddressAndMeta(instanceId, scope, context, progress) ?: return null
    return buildJsonObject {
        put("address", address)
        put("operation", buildJsonObject {
            put("operationId", UUID.randomUUID().toString())
            put("deviceId", deviceId)
            put("kind", "begin")
            put("expectedRevision", expectedRevision)
            put("sessionId", sessionId)
            put("positionMetadata", meta)
        })
    }
}

internal fun buildActivityCheckpointPayload(
    instanceId: String,
    scope: String,
    context: SourceSyncContext,
    deviceId: String,
    progress: PlaybackProgress,
    generation: Int,
    sessionId: String,
    sequence: Int
): JsonObject? {
    val (address, meta) = buildActivityAddressAndMeta(instanceId, scope, context, progress) ?: return null
    return buildJsonObject {
        put("address", address)
        put("operation", buildJsonObject {
            put("operationId", UUID.randomUUID().toString())
            put("deviceId", deviceId)
            put("kind", "checkpoint")
            put("generation", generation)
            put("sessionId", sessionId)
            put("sequence", sequence)
            put("resume", buildActivityResumeJson(progress))
            put("positionMetadata", meta)
        })
    }
}

internal fun parseOperationApplyResponse(body: String): OperationApplyResponse? = runCatching {
    val obj = lenientJson.parseToJsonElement(body).asObjOrNull() ?: return null
    val state = obj.objOrNull("state")
    OperationApplyResponse(
        status = obj.str("status"),
        reason = obj.str("reason"),
        revision = state?.intOrNull("revision"),
        generation = state?.intOrNull("generation"),
        watched = state?.boolOrNull("watched")
    )
}.getOrNull()

internal fun parseHistoryOpResponse(body: String): HistoryOpResponse? = runCatching {
    val obj = lenientJson.parseToJsonElement(body).asObjOrNull() ?: return null
    val applied = obj.boolOrNull("applied") ?: return null
    HistoryOpResponse(
        applied = applied,
        revision = obj.objOrNull("state")?.intOrNull("revision")
    )
}.getOrNull()

internal fun parseConflictRevision(body: String): Int? =
    parseOperationApplyResponse(body)?.takeIf { it.status == "conflict" }?.revision

internal fun extractServerError(body: String, statusCode: Int): Pair<String?, String> {
    val parsed = runCatching { lenientJson.parseToJsonElement(body).asObjOrNull() }.getOrNull()
    val code = parsed?.str("code")?.ifBlank { null }
    val rawMessage = parsed?.str("message")?.ifBlank { null } ?: "Server returned HTTP $statusCode."
    return code to UrlRedactor.redact(rawMessage)
}

internal fun sanitizeSnapshotTitle(raw: String): String =
    raw.filter { it.code >= 32 && it.code != 127 }
        .replace("://", " ")
        .trim()
        .take(512)

internal fun sanitizeSnapshotCategoryId(raw: String): String =
    raw.filter { it.code >= 32 && it.code != 127 }
        .trim()
        .take(128)

internal fun sha256Hex(value: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
}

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
import java.util.UUID

data class SourceSyncContext(
    val sourceId: String,
    val sourceIncarnation: String,
    val provider: String
)

data class RemoteHistoryResult(
    val scope: SourceSyncContext?,
    val revision: Int,
    val items: List<HistoryItem>
)

private val positiveIntIdRegex = Regex("^[1-9][0-9]*$")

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
        val rawKind = src.str("kind").lowercase()
        val normalizedKind = if (rawKind.startsWith("m3u")) "m3u" else rawKind.ifBlank { "xtream" }
        SourceSummary(
            id = id,
            title = src.str("title", "name").ifBlank { id },
            kind = normalizedKind,
            revision = obj.str("revision").ifBlank { src.str("revision") },
            serverUrl = src.str("serverUrl", "portalUrl"),
            username = src.str("username"),
            password = src.str("password"),
            playlistUrl = src.str("playlistUrl", "url")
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
        revision = (obj.longOrNull("revision") ?: 0L).toInt(),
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
        is JsonObject -> root.arrOrNull("profiles") ?: return emptyList()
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

internal fun parseFavorites(body: String, sourceId: String): Pair<List<FavoriteItem>, String?> {
    val obj = lenientJson.parseToJsonElement(body).asObjOrNull() ?: return emptyList<FavoriteItem>() to null
    val cursor = obj.str("cursor").ifBlank { null }
    val entries = obj.arrOrNull("entries")
    if (entries != null) {
        val mapped = entries.mapNotNull { elem ->
            val entry = elem.asObjOrNull() ?: return@mapNotNull null
            val state = entry.objOrNull("state") ?: return@mapNotNull null
            if (state.boolOrNull("member") == false) return@mapNotNull null
            val content = entry.objOrNull("address")?.objOrNull("content") ?: return@mapNotNull null
            val id = content.str("id", "urlHash")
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
        return mapped to cursor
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
    return flat to cursor
}

internal fun parseHistory(body: String, sourceId: String): RemoteHistoryResult {
    val obj = lenientJson.parseToJsonElement(body).asObjOrNull()
        ?: return RemoteHistoryResult(null, 0, emptyList())
    val scope = obj.objOrNull("scope")?.let { sc ->
        val sId = sc.str("sourceId").ifBlank { sourceId }
        val inc = sc.str("sourceIncarnation")
        val prov = sc.str("provider")
        if (inc.isNotBlank() && prov.isNotBlank()) SourceSyncContext(sId, inc, prov) else null
    }
    val state = obj.objOrNull("state")
    val revision = state?.intOrNull("revision") ?: obj.intOrNull("revision") ?: 0
    val rawItems = state?.arrOrNull("items") ?: obj.arrOrNull("items").orEmpty()
    val items = rawItems.mapNotNull { elem ->
        val entry = elem.asObjOrNull() ?: return@mapNotNull null
        if (entry.boolOrNull("removed") == true) return@mapNotNull null
        val ref = entry.objOrNull("reference")
        val snap = entry.objOrNull("snapshot")
        val id = ref?.str("id", "urlHash")?.ifBlank { null } ?: entry.str("itemId", "id")
        if (id.isBlank()) return@mapNotNull null
        val kindStr = ref?.str("kind")?.ifBlank { null } ?: entry.str("kind")
        HistoryItem(
            sourceId = entry.str("sourceId").ifBlank { sourceId },
            itemId = id,
            kind = CatalogueKind.fromApi(kindStr),
            name = snap?.str("title")?.ifBlank { null } ?: entry.str("name", "title").ifBlank { id },
            imageUrl = entry.str("imageUrl"),
            containerExtension = entry.str("containerExtension").ifBlank { "mp4" },
            seriesId = entry.str("seriesId"),
            watchedAtMs = entry.longOrNull("viewedAt", "watchedAtMs") ?: 0L
        )
    }
    return RemoteHistoryResult(scope, revision, items)
}

internal fun parseActivity(body: String, sourceId: String): Pair<List<PlaybackProgress>, String?> {
    val obj = lenientJson.parseToJsonElement(body).asObjOrNull() ?: return emptyList<PlaybackProgress>() to null
    val cursor = obj.str("cursor").ifBlank { null }
    val entries = obj.arrOrNull("entries")
    if (entries != null) {
        val mapped = entries.mapNotNull { elem ->
            val entry = elem.asObjOrNull() ?: return@mapNotNull null
            val content = entry.objOrNull("address")?.objOrNull("content") ?: return@mapNotNull null
            val state = entry.objOrNull("state") ?: return@mapNotNull null
            val resume = state.objOrNull("resume") ?: return@mapNotNull null
            val id = content.str("id")
            if (id.isBlank()) return@mapNotNull null
            val kind = if (content.str("kind") == "episode") CatalogueKind.SERIES else CatalogueKind.MOVIE
            val meta = state.objOrNull("positionMetadata")
            val posSec = resume.doubleOrNull("positionSeconds") ?: 0.0
            val durSec = resume.doubleOrNull("durationSeconds") ?: 0.0
            val updatedRaw = meta?.str("playedAt")?.ifBlank { null } ?: state.str("updatedAt")
            PlaybackProgress(
                sourceId = entry.objOrNull("address")?.str("sourceId")?.ifBlank { sourceId } ?: sourceId,
                itemId = id,
                kind = kind,
                name = meta?.str("title").orEmpty().ifBlank { id },
                seriesId = content.str("seriesId"),
                positionMs = (posSec * 1000.0).toLong(),
                durationMs = (durSec * 1000.0).toLong(),
                updatedAtMs = parseIsoOrDateTimeToEpochMs(updatedRaw)
            )
        }
        return mapped to cursor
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
            updatedAtMs = item.longOrNull("updatedAtMs") ?: 0L
        )
    }
    return flat to cursor
}

internal fun buildFavoriteReference(provider: String, kind: CatalogueKind, itemId: String): JsonObject? =
    when (provider) {
        "xtream" -> if (!positiveIntIdRegex.matches(itemId)) null else buildJsonObject {
            put("provider", "xtream"); put("kind", kind.apiValue); put("id", itemId)
        }
        "m3u" -> buildJsonObject {
            put("provider", "m3u"); put("version", 1); put("urlHash", sha256Hex(itemId))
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
    val ref = buildFavoriteReference(context.provider, item.kind, item.itemId) ?: return null
    val title = sanitizeSnapshotTitle(item.name)
    return buildJsonObject {
        put("address", buildJsonObject {
            put("instanceId", instanceId); put("scope", scope)
            put("sourceId", context.sourceId); put("sourceIncarnation", context.sourceIncarnation)
            put("content", ref)
        })
        put("operation", buildJsonObject {
            put("operationId", UUID.randomUUID().toString()); put("deviceId", deviceId)
            put("expectedRevision", expectedRevision); put("member", isMember)
            if (title.isNotEmpty() || item.categoryId.isNotBlank()) {
                put("snapshot", buildJsonObject {
                    if (title.isNotEmpty()) put("title", title)
                    if (item.categoryId.isNotBlank()) put("categoryId", item.categoryId.take(128))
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
    val ref = buildFavoriteReference(context.provider, item.kind, item.itemId) ?: return null
    val title = sanitizeSnapshotTitle(item.name)
    return buildJsonObject {
        put("scope", buildJsonObject {
            put("instanceId", instanceId); put("sourceId", context.sourceId)
            put("sourceIncarnation", context.sourceIncarnation); put("provider", context.provider)
            if (scope != "shared") put("personalScope", scope)
        })
        put("operation", buildJsonObject {
            put("operationId", UUID.randomUUID().toString()); put("deviceId", deviceId)
            put("kind", "touch"); put("baseRevision", baseRevision)
            put("viewedAt", item.watchedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis())
            put("reference", ref)
            if (title.isNotEmpty()) put("snapshot", buildJsonObject { put("title", title) })
        })
    }
}

internal fun buildActivityOpPayload(
    instanceId: String,
    scope: String,
    context: SourceSyncContext,
    deviceId: String,
    progress: PlaybackProgress,
    expectedRevision: Int
): JsonObject? {
    if (context.provider != "xtream" || !positiveIntIdRegex.matches(progress.itemId)) return null
    val isEpisode = progress.seriesId.isNotBlank() && positiveIntIdRegex.matches(progress.seriesId)
    val content = buildJsonObject {
        put("provider", "xtream")
        if (isEpisode) {
            put("kind", "episode"); put("seriesId", progress.seriesId); put("id", progress.itemId)
        } else {
            put("kind", "vod"); put("id", progress.itemId)
        }
    }
    val contentNum = progress.itemId.toLongOrNull() ?: return null
    val title = sanitizeSnapshotTitle(progress.name)
    val playedAtMs = progress.updatedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
    return buildJsonObject {
        put("address", buildJsonObject {
            put("instanceId", instanceId); put("scope", scope)
            put("sourceId", context.sourceId); put("sourceIncarnation", context.sourceIncarnation)
            put("content", content)
        })
        put("operation", buildJsonObject {
            put("operationId", UUID.randomUUID().toString()); put("deviceId", deviceId)
            put("kind", "import"); put("expectedRevision", expectedRevision)
            put("watched", progress.isFinished)
            put("resume", buildJsonObject {
                put("positionSeconds", (progress.positionMs / 1000.0).coerceAtLeast(0.0))
                if (progress.durationMs > 0L) put("durationSeconds", progress.durationMs / 1000.0)
            })
            put("positionMetadata", buildJsonObject {
                put("contentXtreamId", contentNum)
                if (isEpisode) put("seriesXtreamId", progress.seriesId.toLong())
                if (title.isNotEmpty()) put("title", title)
                put("playedAt", formatEpochMsIsoUtc(playedAtMs))
            })
        })
    }
}

internal fun parseConflictRevision(body: String): Int? = runCatching {
    val obj = lenientJson.parseToJsonElement(body).asObjOrNull() ?: return null
    if (obj.str("status") == "conflict") obj.objOrNull("state")?.intOrNull("revision") else null
}.getOrNull()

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

internal fun sha256Hex(value: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
}

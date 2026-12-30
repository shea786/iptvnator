package org.iptvnator.androidtv.core.network

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.EpgEntry
import org.iptvnator.androidtv.core.model.EpisodeInfo
import org.iptvnator.androidtv.core.model.PlaybackTarget
import org.iptvnator.androidtv.core.model.SeasonInfo
import org.iptvnator.androidtv.core.model.SeriesDetails
import org.iptvnator.androidtv.core.model.SourceSummary
import org.iptvnator.androidtv.core.model.StreamFormat
import org.iptvnator.androidtv.core.model.VodDetails
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

class XtreamDirectClient(
    private val httpClient: OkHttpClient = defaultHttpClient()
) {
    fun buildStreamUrl(
        source: SourceSummary,
        target: PlaybackTarget,
        formatOverride: StreamFormat? = null
    ): String = Companion.buildStreamUrl(source, target, formatOverride)

    suspend fun getVodInfo(source: SourceSummary, vodId: String): VodDetails {
        val body = callPlayerApi(source, "get_vod_info", mapOf("vod_id" to vodId))
        val root = lenientJson.parseToJsonElement(body).asObjOrNull()
            ?: throw IOException("Invalid VOD details response.")
        val info = root.objOrNull("info")
        val movieData = root.objOrNull("movie_data")
        val duration = info?.str("duration").orEmpty().ifBlank {
            formatDurationSecs(info?.intOrNull("duration_secs") ?: 0)
        }
        val poster = info?.firstStringFromFieldOrArray("movie_image", "cover_big", "cover").orEmpty()
        return VodDetails(
            streamId = movieData?.str("stream_id")?.ifBlank { null } ?: vodId,
            name = info?.str("name", "o_name")?.ifBlank { null }
                ?: movieData?.str("name")?.ifBlank { null }
                ?: vodId,
            plot = info?.str("plot", "description").orEmpty(),
            genre = info?.str("genre").orEmpty(),
            releaseDate = info?.str("releasedate", "releaseDate").orEmpty(),
            rating = info?.str("rating", "rating_imdb").orEmpty(),
            duration = duration,
            posterUrl = poster,
            backdropUrl = info?.firstStringFromFieldOrArray("backdrop_path").orEmpty().ifBlank { poster },
            cast = info?.str("cast", "actors").orEmpty(),
            director = info?.str("director").orEmpty(),
            containerExtension = movieData?.str("container_extension").orEmpty(),
            directSource = movieData?.str("direct_source").orEmpty()
                .ifBlank { info?.str("direct_source").orEmpty() }
        )
    }

    suspend fun getSeriesInfo(source: SourceSummary, seriesId: String): SeriesDetails {
        val body = callPlayerApi(source, "get_series_info", mapOf("series_id" to seriesId))
        val root = lenientJson.parseToJsonElement(body).asObjOrNull()
            ?: throw IOException("Invalid series details response.")
        val info = root.objOrNull("info")
        val collectedEpisodes = linkedMapOf<Int, MutableList<EpisodeInfo>>()

        when (val episodesElem = root["episodes"]) {
            is JsonObject -> {
                episodesElem.forEach { (seasonKey, value) ->
                    val fallbackSeason = extractSeasonNumber(seasonKey)
                    collectEpisodesFromContainer(value, fallbackSeason, collectedEpisodes)
                }
            }
            is JsonArray -> {
                episodesElem.forEachIndexed { index, entry ->
                    val obj = entry.asObjOrNull()
                    if (obj != null && obj.str("id").isNotBlank()) {
                        parseEpisode(obj, fallbackSeason = null)?.let { ep ->
                            collectedEpisodes.getOrPut(ep.seasonNumber) { mutableListOf() }.add(ep)
                        }
                    } else {
                        collectEpisodesFromContainer(entry, fallbackSeason = index + 1, collectedEpisodes)
                    }
                }
            }
            else -> Unit
        }

        val episodesBySeason = collectedEpisodes
            .mapValues { (_, list) -> list.sortedBy { it.episodeNumber } }
            .toSortedMap()

        val seasonElements: Collection<JsonElement> = when (val seasonsElem = root["seasons"]) {
            is JsonArray -> seasonsElem
            is JsonObject -> seasonsElem.values
            else -> emptyList()
        }
        val parsedSeasons = seasonElements.mapNotNull { entry ->
            val obj = entry.asObjOrNull() ?: return@mapNotNull null
            val num = obj.intOrNull("season_number") ?: return@mapNotNull null
            SeasonInfo(
                seasonNumber = num,
                name = obj.str("name").ifBlank { "Season $num" }
            )
        }.associateByTo(linkedMapOf()) { it.seasonNumber }
        episodesBySeason.keys.sorted().forEach { num ->
            parsedSeasons.putIfAbsent(num, SeasonInfo(seasonNumber = num, name = "Season $num"))
        }
        val poster = info?.firstStringFromFieldOrArray("cover", "movie_image").orEmpty()
        return SeriesDetails(
            seriesId = seriesId,
            name = info?.str("name")?.ifBlank { null } ?: seriesId,
            plot = info?.str("plot", "description").orEmpty(),
            genre = info?.str("genre").orEmpty(),
            releaseDate = info?.str("releaseDate", "releasedate").orEmpty(),
            rating = info?.str("rating").orEmpty(),
            posterUrl = poster,
            backdropUrl = info?.firstStringFromFieldOrArray("backdrop_path").orEmpty().ifBlank { poster },
            cast = info?.str("cast", "actors").orEmpty(),
            seasons = parsedSeasons.values.sortedBy { it.seasonNumber },
            episodesBySeason = episodesBySeason
        )
    }

    suspend fun getShortEpg(
        source: SourceSummary,
        streamId: String,
        limit: Int = 12
    ): List<EpgEntry> {
        val params = mapOf(
            "stream_id" to streamId,
            "limit" to limit.coerceIn(1, 50).toString()
        )
        val body = callPlayerApi(source, "get_short_epg", params)
        val root = lenientJson.parseToJsonElement(body).asObjOrNull() ?: return emptyList()
        val listings: Collection<JsonElement> = when (val elem = root["epg_listings"]) {
            is JsonArray -> elem
            is JsonObject -> elem.values
            else -> return emptyList()
        }
        return listings.mapNotNull { entry ->
            val obj = entry.asObjOrNull() ?: return@mapNotNull null
            val title = decodeMaybeBase64(obj.str("title"))
            if (title.isBlank()) return@mapNotNull null
            val description = decodeMaybeBase64(obj.str("description"))
            val startSec = normalizeEpochSec(obj.longOrNull("start_timestamp"))
                ?: (parseIsoOrDateTimeToEpochMs(obj.str("start")) / 1000L)
            val endSec = normalizeEpochSec(obj.longOrNull("stop_timestamp", "end_timestamp"))
                ?: (parseIsoOrDateTimeToEpochMs(obj.str("end", "stop")) / 1000L)
            if (startSec <= 0L || endSec <= startSec) return@mapNotNull null
            EpgEntry(
                title = title,
                description = description,
                startEpochSec = startSec,
                endEpochSec = endSec
            )
        }.sortedBy { it.startEpochSec }
    }

    private fun collectEpisodesFromContainer(
        element: JsonElement,
        fallbackSeason: Int?,
        target: MutableMap<Int, MutableList<EpisodeInfo>>
    ) {
        val items: Collection<JsonElement> = when (element) {
            is JsonArray -> element
            is JsonObject -> if (element.str("id").isNotBlank()) listOf(element) else element.values
            else -> return
        }
        items.forEach { entry ->
            val epObj = entry.asObjOrNull() ?: return@forEach
            val ep = parseEpisode(epObj, fallbackSeason) ?: return@forEach
            target.getOrPut(ep.seasonNumber) { mutableListOf() }.add(ep)
        }
    }

    private fun extractSeasonNumber(seasonKey: String): Int? {
        val trimmed = seasonKey.trim()
        trimmed.toIntOrNull()?.let { return it }
        return seasonDigitsRegex.find(trimmed)?.value?.toIntOrNull()
    }

    private fun parseEpisode(obj: JsonObject, fallbackSeason: Int?): EpisodeInfo? {
        val id = obj.str("id")
        if (id.isBlank()) return null
        val epInfo = obj.objOrNull("info")
        val seasonNum = obj.intOrNull("season") ?: fallbackSeason ?: 1
        val epNum = obj.intOrNull("episode_num") ?: 0
        val duration = epInfo?.str("duration").orEmpty().ifBlank {
            formatDurationSecs(epInfo?.intOrNull("duration_secs") ?: 0)
        }
        return EpisodeInfo(
            id = id,
            seasonNumber = seasonNum,
            episodeNumber = epNum,
            title = obj.str("title").ifBlank { "Episode $epNum" },
            plot = epInfo?.str("plot", "overview").orEmpty(),
            duration = duration,
            imageUrl = epInfo?.firstStringFromFieldOrArray("movie_image", "cover").orEmpty(),
            containerExtension = obj.str("container_extension").ifBlank { "mp4" },
            directSource = obj.str("direct_source")
        )
    }

    private suspend fun callPlayerApi(
        source: SourceSummary,
        action: String,
        params: Map<String, String>
    ): String {
        val baseUrl = normalizeXtreamBaseUrl(source.serverUrl)
        require(source.username.isNotBlank()) { "Xtream username is required." }
        val httpUrl = baseUrl.toHttpUrl().newBuilder()
            .addPathSegment("player_api.php")
            .addQueryParameter("username", source.username)
            .addQueryParameter("password", source.password)
            .addQueryParameter("action", action)
            .apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }
            .build()
        val req = Request.Builder()
            .url(httpUrl)
            .header("User-Agent", resolveUserAgent(source.userAgent))
            .get()
            .build()
        val res = httpClient.newCall(req).awaitBody()
        if (!res.isSuccessful) {
            throw ServerApiException(res.code, "Xtream request ($action) failed with HTTP ${res.code}.")
        }
        return res.body
    }

    companion object {
        private val xtreamPhpSuffixRegex = Regex("(?i)/(?:get|player_api|panel_api)\\.php$")
        private val seasonDigitsRegex = Regex("\\d+")
        private val standardBase64Shape = Regex("^[A-Za-z0-9+/]+={0,2}$")
        private val urlSafeBase64Shape = Regex("^[A-Za-z0-9_-]+={0,2}$")
        private val htmlEntityRegex = Regex("&(?:#x([0-9A-Fa-f]+)|#([0-9]+)|(amp|lt|gt|quot|apos|nbsp));")

        internal fun normalizeXtreamBaseUrl(rawServerUrl: String): String =
            UrlRedactor.normalizeServerUrl(rawServerUrl)
                .replace(xtreamPhpSuffixRegex, "")
                .trimEnd('/')

        fun buildStreamUrl(
            source: SourceSummary,
            target: PlaybackTarget,
            formatOverride: StreamFormat? = null
        ): String {
            if (target.directUrl.isNotBlank()) return target.directUrl.trim()
            val baseUrl = normalizeXtreamBaseUrl(source.serverUrl)
            require(source.username.isNotBlank()) { "Xtream username is required." }
            require(target.itemId.isNotBlank()) { "Stream item id is required." }
            val prefix = when (target.kind) {
                CatalogueKind.LIVE -> "live"
                CatalogueKind.MOVIE -> "movie"
                CatalogueKind.SERIES -> "series"
            }
            val ext = when (target.kind) {
                CatalogueKind.LIVE -> (formatOverride ?: StreamFormat.HLS).apiValue
                CatalogueKind.MOVIE, CatalogueKind.SERIES ->
                    target.containerExtension.trim().trimStart('.').ifBlank { "mp4" }
            }
            return baseUrl.toHttpUrl().newBuilder()
                .addPathSegment(prefix)
                .addPathSegment(source.username)
                .addPathSegment(source.password)
                .addPathSegment("${target.itemId.trim()}.$ext")
                .build()
                .toString()
        }

        private fun normalizeEpochSec(raw: Long?): Long? {
            if (raw == null || raw <= 0L) return null
            return if (raw > 10_000_000_000L) raw / 1000L else raw
        }

        @OptIn(ExperimentalEncodingApi::class)
        internal fun decodeMaybeBase64(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val compact = trimmed.replace("\r", "").replace("\n", "")
            val hasPadding = compact.contains('=')
            val isUrlSafe = compact.contains('-') || compact.contains('_')
            val isStandardChars = compact.contains('+') || compact.contains('/')

            val canTryDecode = compact.length >= 4 &&
                compact.length % 4 != 1 &&
                !(isUrlSafe && isStandardChars) &&
                !(!hasPadding && compact.length <= 4) &&
                if (isUrlSafe) urlSafeBase64Shape.matches(compact) else standardBase64Shape.matches(compact)

            if (!canTryDecode) {
                return unescapeHtmlEntities(trimmed)
            }

            val unpadded = compact.trimEnd('=')
            val paddingCount = compact.length - unpadded.length
            if (paddingCount > 2 || unpadded.length % 4 == 1) {
                return unescapeHtmlEntities(trimmed)
            }
            val requiredPadding = when (unpadded.length % 4) {
                2 -> "=="
                3 -> "="
                else -> ""
            }
            if (hasPadding && paddingCount != requiredPadding.length) {
                return unescapeHtmlEntities(trimmed)
            }
            val padded = unpadded + requiredPadding
            val codec = if (isUrlSafe) Base64.UrlSafe else Base64.Default
            val decodedBytes = runCatching { codec.decode(padded) }.getOrNull()
                ?: return unescapeHtmlEntities(trimmed)
            if (codec.encode(decodedBytes) != padded) {
                return unescapeHtmlEntities(trimmed)
            }
            val decodedText = try {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(decodedBytes))
                    .toString()
            } catch (_: CharacterCodingException) {
                return unescapeHtmlEntities(trimmed)
            }
            val allPrintable = decodedText.isNotEmpty() && decodedText.all { ch ->
                ch == '\n' || ch == '\r' || ch == '\t' ||
                    (ch.code >= 0x20 && ch.code != 0x7F && !ch.isISOControl())
            }
            return if (allPrintable) unescapeHtmlEntities(decodedText) else unescapeHtmlEntities(trimmed)
        }

        internal fun unescapeHtmlEntities(input: String): String {
            if (!input.contains('&')) return input
            return htmlEntityRegex.replace(input) { match ->
                val hex = match.groupValues[1]
                val dec = match.groupValues[2]
                val named = match.groupValues[3]
                when {
                    hex.isNotEmpty() -> codePointToSafeString(hex.toIntOrNull(16)) ?: match.value
                    dec.isNotEmpty() -> codePointToSafeString(dec.toIntOrNull(10)) ?: match.value
                    else -> when (named) {
                        "amp" -> "&"
                        "lt" -> "<"
                        "gt" -> ">"
                        "quot" -> "\""
                        "apos" -> "'"
                        "nbsp" -> " "
                        else -> match.value
                    }
                }
            }
        }

        private fun codePointToSafeString(codePoint: Int?): String? {
            if (codePoint == null || codePoint < 0x20 || codePoint == 0x7F || !Character.isValidCodePoint(codePoint)) {
                return null
            }
            return String(Character.toChars(codePoint))
        }

        private fun formatDurationSecs(totalSeconds: Int): String {
            if (totalSeconds <= 0) return ""
            val hours = totalSeconds / 3600
            val minutes = (totalSeconds % 3600) / 60
            return when {
                hours > 0 -> "${hours}h ${minutes}m"
                minutes > 0 -> "${minutes}m"
                else -> "${totalSeconds}s"
            }
        }

        fun defaultHttpClient(): OkHttpClient = sharedBaseHttpClient.newBuilder().build()
    }
}

package org.iptvnator.androidtv.core.network

import kotlinx.serialization.json.JsonArray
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
import java.util.concurrent.TimeUnit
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
            containerExtension = movieData?.str("container_extension")?.ifBlank { null } ?: "mp4"
        )
    }

    suspend fun getSeriesInfo(source: SourceSummary, seriesId: String): SeriesDetails {
        val body = callPlayerApi(source, "get_series_info", mapOf("series_id" to seriesId))
        val root = lenientJson.parseToJsonElement(body).asObjOrNull()
            ?: throw IOException("Invalid series details response.")
        val info = root.objOrNull("info")
        val episodesBySeason = linkedMapOf<Int, List<EpisodeInfo>>()
        root.objOrNull("episodes")?.forEach { (seasonKey, value) ->
            val seasonNum = seasonKey.trim().toIntOrNull() ?: return@forEach
            val arr = value as? JsonArray ?: return@forEach
            val parsedEpisodes = arr.mapNotNull { entry ->
                parseEpisode(entry.asObjOrNull() ?: return@mapNotNull null, seasonNum)
            }.sortedBy { it.episodeNumber }
            if (parsedEpisodes.isNotEmpty()) {
                episodesBySeason[seasonNum] = parsedEpisodes
            }
        }
        val parsedSeasons = root.arrOrNull("seasons").orEmpty().mapNotNull { entry ->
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
            episodesBySeason = episodesBySeason.toSortedMap()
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
        return root.arrOrNull("epg_listings").orEmpty().mapNotNull { entry ->
            val obj = entry.asObjOrNull() ?: return@mapNotNull null
            val title = decodeMaybeBase64(obj.str("title"))
            if (title.isBlank()) return@mapNotNull null
            val description = decodeMaybeBase64(obj.str("description"))
            val startSec = obj.longOrNull("start_timestamp")
                ?: (parseIsoOrDateTimeToEpochMs(obj.str("start")) / 1000L)
            val endSec = obj.longOrNull("stop_timestamp", "end_timestamp")
                ?: (parseIsoOrDateTimeToEpochMs(obj.str("end", "stop")) / 1000L)
            EpgEntry(
                title = title,
                description = description,
                startEpochSec = startSec,
                endEpochSec = endSec
            )
        }
    }

    private fun parseEpisode(obj: JsonObject, fallbackSeason: Int): EpisodeInfo? {
        val id = obj.str("id")
        if (id.isBlank()) return null
        val epInfo = obj.objOrNull("info")
        val seasonNum = obj.intOrNull("season") ?: fallbackSeason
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
            containerExtension = obj.str("container_extension").ifBlank { "mp4" }
        )
    }

    private suspend fun callPlayerApi(
        source: SourceSummary,
        action: String,
        params: Map<String, String>
    ): String {
        val baseUrl = UrlRedactor.normalizeServerUrl(source.serverUrl)
        require(source.username.isNotBlank()) { "Xtream username is required." }
        val httpUrl = baseUrl.toHttpUrl().newBuilder()
            .addPathSegment("player_api.php")
            .addQueryParameter("username", source.username)
            .addQueryParameter("password", source.password)
            .addQueryParameter("action", action)
            .apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }
            .build()
        val req = Request.Builder().url(httpUrl).get().build()
        val res = httpClient.newCall(req).awaitBody()
        if (!res.isSuccessful) {
            throw ServerApiException(res.code, "Xtream request ($action) failed with HTTP ${res.code}.")
        }
        return res.body
    }

    companion object {
        private val base64Shape = Regex("^[A-Za-z0-9+/]+={0,2}$")

        fun buildStreamUrl(
            source: SourceSummary,
            target: PlaybackTarget,
            formatOverride: StreamFormat? = null
        ): String {
            if (target.directUrl.isNotBlank()) return target.directUrl.trim()
            val baseUrl = UrlRedactor.normalizeServerUrl(source.serverUrl)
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

        @OptIn(ExperimentalEncodingApi::class)
        internal fun decodeMaybeBase64(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            if (trimmed.length < 4 || trimmed.length % 4 != 0 || !base64Shape.matches(trimmed)) {
                return trimmed
            }
            val decodedBytes = runCatching { Base64.Default.decode(trimmed) }.getOrNull()
                ?: return trimmed
            if (Base64.Default.encode(decodedBytes) != trimmed) return trimmed
            val decodedText = try {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(decodedBytes))
                    .toString()
            } catch (_: CharacterCodingException) {
                return trimmed
            }
            val allPrintable = decodedText.all { ch ->
                ch == '\n' || ch == '\r' || ch == '\t' ||
                    (ch.code >= 0x20 && ch.code != 0x7F && !ch.isISOControl())
            }
            return if (allPrintable) decodedText else trimmed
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

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}

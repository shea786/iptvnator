package org.iptvnator.androidtv.core.network

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.PlaybackTarget
import org.iptvnator.androidtv.core.model.SourceSummary
import org.iptvnator.androidtv.core.model.StreamFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

class XtreamDirectClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: XtreamDirectClient
    private lateinit var source: SourceSummary

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = XtreamDirectClient()
        source = SourceSummary(
            id = "src-demo",
            title = "Demo",
            kind = "xtream",
            revision = "1",
            serverUrl = server.url("/").toString().trimEnd('/'),
            username = "demo",
            password = "demo"
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `buildStreamUrl handles live movie series directUrl and segment encoding`() {
        val synthetic = source.copy(serverUrl = "http://example.invalid:8080", username = "user name", password = "p/w")

        val liveHls = client.buildStreamUrl(
            synthetic, PlaybackTarget("src-demo", "100", "News", CatalogueKind.LIVE), StreamFormat.HLS
        )
        assertEquals("http://example.invalid:8080/live/user%20name/p%2Fw/100.m3u8", liveHls)

        val liveTs = client.buildStreamUrl(
            synthetic, PlaybackTarget("src-demo", "100", "News", CatalogueKind.LIVE), StreamFormat.TS
        )
        assertEquals("http://example.invalid:8080/live/user%20name/p%2Fw/100.ts", liveTs)

        val movie = client.buildStreamUrl(
            source.copy(serverUrl = "http://example.invalid"),
            PlaybackTarget("src-demo", "200", "Film", CatalogueKind.MOVIE, containerExtension = "mkv")
        )
        assertEquals("http://example.invalid/movie/demo/demo/200.mkv", movie)

        val series = client.buildStreamUrl(
            source.copy(serverUrl = "http://example.invalid"),
            PlaybackTarget("src-demo", "300", "Ep 1", CatalogueKind.SERIES, containerExtension = "")
        )
        assertEquals("http://example.invalid/series/demo/demo/300.mp4", series)

        val direct = client.buildStreamUrl(
            source,
            PlaybackTarget("src-demo", "1", "Direct", CatalogueKind.LIVE, directUrl = "http://example.invalid/stream.m3u8")
        )
        assertEquals("http://example.invalid/stream.m3u8", direct)
    }

    @Test
    fun `getVodInfo parses array backdrop and sparse info array`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "info": {
                    "name": "Demo Movie",
                    "plot": "A synthetic movie.",
                    "genre": "Drama",
                    "releasedate": "2024-05-01",
                    "rating": 7.8,
                    "duration_secs": 5460,
                    "movie_image": "http://example.invalid/poster.jpg",
                    "backdrop_path": ["http://example.invalid/backdrop.jpg"],
                    "cast": "Actor A",
                    "director": "Director B"
                  },
                  "movie_data": {"stream_id": 55, "name": "Demo Movie", "container_extension": "mkv"}
                }
                """.trimIndent()
            )
        )
        val details = client.getVodInfo(source, "55")
        val req = server.takeRequest()
        assertEquals("get_vod_info", req.requestUrl?.queryParameter("action"))
        assertEquals("55", req.requestUrl?.queryParameter("vod_id"))
        assertEquals("1h 31m", details.duration)
        assertEquals("7.8", details.rating)
        assertEquals("http://example.invalid/backdrop.jpg", details.backdropUrl)
        assertEquals("mkv", details.containerExtension)

        server.enqueue(MockResponse().setBody("""{"info": [], "movie_data": {"stream_id": "56", "name": "Fallback"}}"""))
        val sparse = client.getVodInfo(source, "56")
        assertEquals("56", sparse.streamId)
        assertEquals("Fallback", sparse.name)
        assertEquals("mp4", sparse.containerExtension)
    }

    @Test
    fun `getSeriesInfo generates fallback seasons when seasons array is empty`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "seasons": [],
                  "info": {
                    "name": "Demo Show",
                    "cover": "http://example.invalid/cover.jpg",
                    "backdrop_path": "http://example.invalid/bg.jpg",
                    "rating": "8.2"
                  },
                  "episodes": {
                    "2": [{"id": "201", "episode_num": 1, "title": "S2E1", "container_extension": "mp4", "info": []}],
                    "1": [
                      {"id": "102", "episode_num": 2, "title": "S1E2", "container_extension": "mkv", "info": {"plot": "Second", "duration_secs": 2700}},
                      {"id": "101", "episode_num": 1, "title": "S1E1", "container_extension": "mp4", "info": {"duration": "42m"}}
                    ]
                  }
                }
                """.trimIndent()
            )
        )
        val series = client.getSeriesInfo(source, "99")
        assertEquals(listOf(1, 2), series.seasons.map { it.seasonNumber })
        assertEquals(listOf("101", "102"), series.episodesBySeason[1]!!.map { it.id })
        assertEquals("45m", series.episodesBySeason[1]!![1].duration)
        assertEquals("http://example.invalid/bg.jpg", series.backdropUrl)
    }

    @OptIn(ExperimentalEncodingApi::class)
    @Test
    fun `getShortEpg decodes utf8 base64 and preserves plain text`() = runTest {
        val titleB64 = Base64.Default.encode("Evening News — Live".toByteArray(Charsets.UTF_8))
        val descB64 = Base64.Default.encode("Daily synthetic summary.".toByteArray(Charsets.UTF_8))
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "epg_listings": [
                    {
                      "title": "$titleB64",
                      "description": "$descB64",
                      "start_timestamp": "1700000000",
                      "stop_timestamp": "1700003600"
                    },
                    {
                      "title": "Live Sports",
                      "description": "News",
                      "start": "2025-01-01 20:00:00",
                      "end": "2025-01-01 21:00:00"
                    }
                  ]
                }
                """.trimIndent()
            )
        )

        val entries = client.getShortEpg(source, "100", limit = 12)
        val req = server.takeRequest()
        assertEquals("get_short_epg", req.requestUrl?.queryParameter("action"))
        assertEquals("12", req.requestUrl?.queryParameter("limit"))
        assertEquals(2, entries.size)
        assertEquals("Evening News — Live", entries[0].title)
        assertEquals("Daily synthetic summary.", entries[0].description)
        assertEquals(1700000000L, entries[0].startEpochSec)
        assertEquals(1700003600L, entries[0].endEpochSec)
        assertEquals("Live Sports", entries[1].title)
        assertEquals("News", entries[1].description)
        assertTrue(entries[1].endEpochSec > entries[1].startEpochSec)
    }
}

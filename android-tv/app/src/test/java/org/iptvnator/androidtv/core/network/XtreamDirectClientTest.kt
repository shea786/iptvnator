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
    fun `normalizes trailing player_api get and panel_api php suffixes`() = runTest {
        val base = source.serverUrl
        assertEquals(
            "$base/live/demo/demo/10.m3u8",
            client.buildStreamUrl(
                source.copy(serverUrl = "$base/player_api.php"),
                PlaybackTarget("src-demo", "10", "Ch", CatalogueKind.LIVE)
            )
        )
        assertEquals(
            "$base/movie/demo/demo/20.mkv",
            client.buildStreamUrl(
                source.copy(serverUrl = "$base/get.php"),
                PlaybackTarget("src-demo", "20", "Movie", CatalogueKind.MOVIE, containerExtension = "mkv")
            )
        )
        assertEquals(
            "$base/series/demo/demo/30.mp4",
            client.buildStreamUrl(
                source.copy(serverUrl = "$base/panel_api.php"),
                PlaybackTarget("src-demo", "30", "Ep", CatalogueKind.SERIES)
            )
        )

        server.enqueue(MockResponse().setBody("""{"info":{},"movie_data":{"stream_id":"55"}}"""))
        client.getVodInfo(source.copy(serverUrl = "$base/player_api.php", userAgent = "DemoTV/1.2"), "55")
        val req = server.takeRequest()
        assertEquals("/player_api.php", req.requestUrl?.encodedPath)
        assertEquals("DemoTV/1.2", req.getHeader("User-Agent"))
    }

    @Test
    fun `getVodInfo parses array backdrop directSource blank containerExtension and default user agent`() = runTest {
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
                  "movie_data": {
                    "stream_id": 55,
                    "name": "Demo Movie",
                    "container_extension": "mkv",
                    "direct_source": "http://example.invalid/direct/55.mkv"
                  }
                }
                """.trimIndent()
            )
        )
        val details = client.getVodInfo(source, "55")
        val req = server.takeRequest()
        assertEquals("get_vod_info", req.requestUrl?.queryParameter("action"))
        assertEquals("55", req.requestUrl?.queryParameter("vod_id"))
        assertEquals(DEFAULT_USER_AGENT, req.getHeader("User-Agent"))
        assertEquals("1h 31m", details.duration)
        assertEquals("7.8", details.rating)
        assertEquals("http://example.invalid/backdrop.jpg", details.backdropUrl)
        assertEquals("mkv", details.containerExtension)
        assertEquals("http://example.invalid/direct/55.mkv", details.directSource)

        server.enqueue(MockResponse().setBody("""{"info": [], "movie_data": {"stream_id": "56", "name": "Fallback"}}"""))
        val sparse = client.getVodInfo(source, "56")
        assertEquals("56", sparse.streamId)
        assertEquals("Fallback", sparse.name)
        assertEquals("", sparse.containerExtension)
        assertEquals("", sparse.directSource)
    }

    @Test
    fun `getSeriesInfo supports episodes as JsonArray sparse objects non numeric season keys and directSource`() = runTest {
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
                    "Season 2": {
                      "0": {"id": "201", "episode_num": 1, "title": "S2E1", "container_extension": "mp4", "direct_source": "http://example.invalid/ep/201.mp4", "info": []}
                    },
                    "specials": [
                      {"id": "301", "season": 3, "episode_num": 1, "title": "Special 1", "container_extension": "mkv"}
                    ],
                    "S01": [
                      {"id": "102", "episode_num": 2, "title": "S1E2", "container_extension": "mkv", "info": {"plot": "Second", "duration_secs": 2700}},
                      {"id": "101", "episode_num": 1, "title": "S1E1", "container_extension": "mp4", "info": {"duration": "42m"}}
                    ]
                  }
                }
                """.trimIndent()
            )
        )
        val series = client.getSeriesInfo(source, "99")
        assertEquals(listOf(1, 2, 3), series.seasons.map { it.seasonNumber })
        assertEquals(listOf("101", "102"), series.episodesBySeason[1]!!.map { it.id })
        assertEquals("45m", series.episodesBySeason[1]!![1].duration)
        assertEquals("http://example.invalid/ep/201.mp4", series.episodesBySeason[2]!!.single().directSource)
        assertEquals("301", series.episodesBySeason[3]!!.single().id)

        // Episodes as flat JsonArray
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "info": {"name": "Flat Show"},
                  "episodes": [
                    {"id": "401", "season": 1, "episode_num": 1, "title": "Ep 1"},
                    {"id": "402", "season": 2, "episode_num": 1, "title": "Ep 2"}
                  ]
                }
                """.trimIndent()
            )
        )
        val flat = client.getSeriesInfo(source, "100")
        assertEquals(listOf(1, 2), flat.seasons.map { it.seasonNumber })
        assertEquals("401", flat.episodesBySeason[1]!!.single().id)
        assertEquals("402", flat.episodesBySeason[2]!!.single().id)
    }

    @OptIn(ExperimentalEncodingApi::class)
    @Test
    fun `getShortEpg decodes mime wrapped unpadded url safe base64 entities and keeps short plain text`() = runTest {
        val rawTitle = "Evening &amp; Live &#039;Show&#039; — &quot;Demo&quot;"
        val encodedStandard = Base64.Default.encode(rawTitle.toByteArray(Charsets.UTF_8))
        val mimeWrappedUnpaddedJson = encodedStandard.trimEnd('=').chunked(12).joinToString("\\r\\n")
        val urlSafeB64 = Base64.UrlSafe.encode("Summary>>>\u00FB\u00FC &lt;Live&gt; &apos;OK&apos;".toByteArray(Charsets.UTF_8))
            .trimEnd('=')

        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "epg_listings": {
                    "b": {
                      "title": "$mimeWrappedUnpaddedJson",
                      "description": "$urlSafeB64",
                      "start_timestamp": "1700003600000",
                      "stop_timestamp": "1700007200000"
                    },
                    "a": {
                      "title": "S1E1",
                      "description": "News",
                      "start_timestamp": "0",
                      "stop_timestamp": "0",
                      "start": "2023-11-14 20:00:00",
                      "end": "2023-11-14 21:00:00"
                    },
                    "c": {
                      "title": "LIVE",
                      "description": "AAAA",
                      "start_timestamp": "1700000000",
                      "stop_timestamp": "1700001800"
                    },
                    "invalid": {
                      "title": "Broken",
                      "start_timestamp": "1700002000",
                      "stop_timestamp": "1700001000"
                    }
                  }
                }
                """.trimIndent()
            )
        )

        val entries = client.getShortEpg(source, "100", limit = 12)
        val req = server.takeRequest()
        assertEquals("get_short_epg", req.requestUrl?.queryParameter("action"))
        assertEquals("12", req.requestUrl?.queryParameter("limit"))
        assertEquals(3, entries.size)
        // Sorted ascending by startEpochSec; invalid entry dropped.
        assertTrue(entries[0].startEpochSec <= entries[1].startEpochSec)
        assertTrue(entries[1].startEpochSec <= entries[2].startEpochSec)

        val byTitle = entries.associateBy { it.title }
        val decodedEntry = byTitle["Evening & Live 'Show' — \"Demo\""]!!
        assertEquals("Summary>>>\u00FB\u00FC <Live> 'OK'", decodedEntry.description)
        assertEquals(1700003600L, decodedEntry.startEpochSec)
        assertEquals(1700007200L, decodedEntry.endEpochSec)

        val shortEntry = byTitle["S1E1"]!!
        assertEquals("News", shortEntry.description)
        assertTrue(shortEntry.endEpochSec > shortEntry.startEpochSec)

        val liveEntry = byTitle["LIVE"]!!
        assertEquals("AAAA", liveEntry.description)
    }
}

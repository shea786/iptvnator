package org.iptvnator.androidtv.core.network

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.CatalogueSort
import org.iptvnator.androidtv.core.model.FavoriteItem
import org.iptvnator.androidtv.core.model.HistoryItem
import org.iptvnator.androidtv.core.model.PlaybackProgress
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Proxy
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger

class IptvnatorServerClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: IptvnatorServerClient
    private lateinit var baseUrl: String

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        baseUrl = server.url("/").toString().trimEnd('/')
        client = IptvnatorServerClient()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `checkHealth and getInstance send bearer token and parse capabilities`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"ok"}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "instanceId": "inst-123",
                  "service": "iptvnator",
                  "apiVersion": 1,
                  "storage": "server",
                  "auth": "token",
                  "capabilities": ["xtream-catalogue-v1", "profiles-v1", "favorites-v1", "history-v1", "activity-v1"]
                }
                """.trimIndent()
            )
        )

        assertTrue(client.checkHealth(baseUrl, "tok-demo"))
        val healthReq = server.takeRequest()
        assertEquals("/api/health", healthReq.path)
        assertEquals("Bearer tok-demo", healthReq.getHeader("Authorization"))

        val instance = client.getInstance("$baseUrl/api", "tok-demo")
        val instanceReq = server.takeRequest()
        assertEquals("/api/v1/instance", instanceReq.path)
        assertEquals("inst-123", instance.instanceId)
        assertTrue(instance.supportsCatalogue)
        assertTrue(instance.supportsProfiles)
        assertTrue(instance.supportsFavorites)
        assertTrue(instance.supportsHistory)
        assertTrue(instance.supportsActivity)
    }

    @Test
    fun `getSources parses entries normalizes m3u kinds and parses userAgent`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "entries": [
                    {
                      "source": {
                        "id": "src-x",
                        "title": "Demo Xtream",
                        "kind": "xtream",
                        "serverUrl": "http://example.invalid:8080",
                        "username": "demo",
                        "password": "demo",
                        "userAgent": "CustomTV/2.0"
                      },
                      "revision": "\"rev-1\""
                    },
                    {
                      "source": {
                        "id": "src-m",
                        "title": "Demo M3U",
                        "kind": "m3u-url",
                        "url": "http://example.invalid/list.m3u"
                      },
                      "revision": "\"rev-2\""
                    }
                  ]
                }
                """.trimIndent()
            )
        )

        val sources = client.getSources(baseUrl, "tok-demo", "inst-123")
        val req = server.takeRequest()
        assertEquals("/api/v1/sources", req.path)
        assertEquals("inst-123", req.getHeader("X-IPTVnator-Instance-Id"))
        assertEquals(2, sources.size)
        assertTrue(sources[0].isXtream)
        assertEquals("\"rev-1\"", sources[0].revision)
        assertEquals("CustomTV/2.0", sources[0].userAgent)
        assertTrue(sources[1].isM3u)
        assertEquals("http://example.invalid/list.m3u", sources[1].playlistUrl)
        assertEquals("", sources[1].userAgent)
    }

    @Test
    fun `getCatalogPage sends headers parses Long revision and clamps and sanitizes params`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "categories": [{"id": "10", "name": "News"}],
                  "items": [{"stream_id": 101, "name": "Demo News", "stream_icon": "http://example.invalid/n.png", "category_id": "10"}],
                  "page": 0, "limit": 20, "total": 1, "revision": 1700000000001, "sourceEtag": "\"rev-1\""
                }
                """.trimIndent()
            )
        )
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "categories": [],
                  "items": [{"stream_id": 202, "name": "Demo Movie", "cover": "http://example.invalid/m.jpg", "container_extension": "mkv"}],
                  "page": 0, "limit": 100, "total": 1, "revision": 5
                }
                """.trimIndent()
            )
        )
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "categories": [],
                  "items": [{"series_id": 303, "name": "Demo Show", "cover": "http://example.invalid/s.jpg"}],
                  "page": 0, "limit": 20, "total": 1, "revision": 6
                }
                """.trimIndent()
            )
        )

        val live = client.getCatalogPage(
            baseUrl, "tok-demo", "inst-123", "src-x", "\"rev-1\"",
            CatalogueKind.LIVE, CatalogueSort.TITLE, 0, 20, "news", "10", refresh = true
        )
        val liveReq = server.takeRequest()
        assertEquals("inst-123", liveReq.getHeader("X-IPTVnator-Instance-Id"))
        assertEquals("\"rev-1\"", liveReq.getHeader("If-Match"))
        assertEquals("1", liveReq.requestUrl?.queryParameter("refresh"))
        assertEquals("live", liveReq.requestUrl?.queryParameter("kind"))
        assertEquals(1700000000001L, live.revision)
        assertEquals("101", live.items.single().id)
        assertEquals("http://example.invalid/n.png", live.items.single().imageUrl)

        val dirtyQuery = "a\u0007\n" + "b".repeat(250)
        val dirtyCategory = "c\u0000\u007F" + "d".repeat(160)
        val movie = client.getCatalogPage(
            baseUrl, "tok-demo", "inst-123", "src-x", "\"rev-1\"",
            CatalogueKind.MOVIE, CatalogueSort.PROVIDER, page = 5_000_000, limit = 500,
            query = dirtyQuery, categoryId = dirtyCategory
        )
        val movieReq = server.takeRequest()
        assertEquals("0", movieReq.requestUrl?.queryParameter("refresh"))
        assertEquals("1000000", movieReq.requestUrl?.queryParameter("page"))
        assertEquals("100", movieReq.requestUrl?.queryParameter("limit"))
        val sentQuery = movieReq.requestUrl?.queryParameter("q").orEmpty()
        assertEquals(200, sentQuery.length)
        assertTrue(sentQuery.none { it.code < 32 || it.code == 127 })
        val sentCategory = movieReq.requestUrl?.queryParameter("category").orEmpty()
        assertEquals(128, sentCategory.length)
        assertTrue(sentCategory.none { it.code < 32 || it.code == 127 })
        assertEquals("202", movie.items.single().id)
        assertEquals("mkv", movie.items.single().containerExtension)
        assertEquals(5L, movie.revision)

        val series = client.getCatalogPage(
            baseUrl, "tok-demo", "inst-123", "src-x", "\"rev-1\"", CatalogueKind.SERIES
        )
        assertEquals("303", series.items.single().id)
        assertEquals("http://example.invalid/s.jpg", series.items.single().imageUrl)
        assertEquals(6L, series.revision)
    }

    @Test
    fun `getCatalogPage throws SourceRevisionChangedException on 412 and 409 catalogue_source_changed`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(412)
                .setBody("""{"code":"catalogue_source_changed","message":"Verify source revision."}""")
        )
        try {
            client.getCatalogPage(baseUrl, "", "inst-123", "src-x", "\"stale\"", CatalogueKind.MOVIE)
            fail("Expected SourceRevisionChangedException for 412")
        } catch (e: SourceRevisionChangedException) {
            assertEquals(412, e.statusCode)
        }

        server.enqueue(
            MockResponse().setResponseCode(409)
                .setBody("""{"code":"catalogue_source_changed","message":"Catalogue source changed."}""")
        )
        try {
            client.getCatalogPage(baseUrl, "", "inst-123", "src-x", "\"stale\"", CatalogueKind.MOVIE)
            fail("Expected SourceRevisionChangedException for 409")
        } catch (e: SourceRevisionChangedException) {
            assertEquals(409, e.statusCode)
        }
    }

    @Test
    fun `getCatalogPage retries HTTP 503 catalogue_busy up to two times`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(503)
                .setBody("""{"code":"catalogue_busy","message":"Busy"}""")
        )
        server.enqueue(
            MockResponse().setResponseCode(503)
                .setBody("""{"code":"catalogue_busy","message":"Busy"}""")
        )
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""{"categories":[],"items":[{"stream_id":7,"name":"Ready"}],"page":0,"limit":40,"total":1,"revision":9}""")
        )
        val page = client.getCatalogPage(baseUrl, "", "inst-123", "src-x", "\"r1\"", CatalogueKind.LIVE)
        assertEquals("Ready", page.items.single().name)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun `getProfiles parses list tolerates 404 and returns empty when disabled`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "enabled": true, "revision": 2,
                  "profiles": [
                    {"id": "p2", "scope": "profile:2", "name": "Guest", "colour": "#ff0000", "hasPin": true, "kids": false, "sortOrder": 2},
                    {"id": "default", "scope": "shared", "name": "Default", "colour": "#3b82f6", "hasPin": false, "kids": false, "sortOrder": 0}
                  ]
                }
                """.trimIndent()
            )
        )
        val profiles = client.getProfiles(baseUrl, "", "inst-123")
        assertEquals(listOf("default", "p2"), profiles.map { it.id })
        assertTrue(profiles[1].hasPin)

        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "enabled": false,
                  "profiles": [{"id": "default", "scope": "shared", "name": "Default"}]
                }
                """.trimIndent()
            )
        )
        assertTrue(client.getProfiles(baseUrl, "", "inst-123").isEmpty())

        server.enqueue(MockResponse().setResponseCode(404))
        assertTrue(client.getProfiles(baseUrl, "", "inst-123").isEmpty())
    }

    @Test
    fun `unlockProfile fails closed on 404 allows 405 and 501 and checks unlocked field`() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))
        assertFalse(client.unlockProfile(baseUrl, "", "inst-123", "p2", "1234"))

        server.enqueue(MockResponse().setResponseCode(405))
        assertTrue(client.unlockProfile(baseUrl, "", "inst-123", "p2", "1234"))

        server.enqueue(MockResponse().setResponseCode(501))
        assertTrue(client.unlockProfile(baseUrl, "", "inst-123", "p2", "1234"))

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"unlocked":true}"""))
        assertTrue(client.unlockProfile(baseUrl, "", "inst-123", "p2", "1234"))

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{}"""))
        assertFalse(client.unlockProfile(baseUrl, "", "inst-123", "p2", "1234"))
    }

    @Test
    fun `sync endpoints parse server payloads tolerate 405 and throw on 409`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "entries": [
                    {
                      "address": {"instanceId":"inst-123","scope":"shared","sourceId":"src-x","sourceIncarnation":"inc-1","content":{"provider":"xtream","kind":"movie","id":"42"}},
                      "state": {"revision":1,"member":true,"snapshot":{"title":"Demo Film","categoryId":"5"}}
                    }
                  ]
                }
                """.trimIndent()
            )
        )
        val favs = client.getFavorites(baseUrl, "", "inst-123", "src-x")
        assertNotNull(favs)
        assertEquals("42", favs!!.single().itemId)
        assertEquals("Demo Film", favs.single().name)

        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "scope": {"instanceId":"inst-123","sourceId":"src-x","sourceIncarnation":"inc-1","provider":"xtream"},
                  "state": {"revision":3,"cleared":0,"items":[{"reference":{"provider":"xtream","kind":"movie","id":"42"},"snapshot":{"title":"Demo Film"},"revision":2,"removed":false,"viewedAt":1700000000000}]}
                }
                """.trimIndent()
            )
        )
        val history = client.getHistory(baseUrl, "", "inst-123", "src-x")
        assertNotNull(history)
        assertEquals(3, history!!.revision)
        assertEquals("42", history.items.single().itemId)

        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "entries": [
                    {
                      "address": {"instanceId":"inst-123","scope":"shared","sourceId":"src-x","sourceIncarnation":"inc-1","content":{"provider":"xtream","kind":"vod","id":"42"}},
                      "state": {"revision":1,"watched":false,"resume":{"positionSeconds":120,"durationSeconds":600},"positionMetadata":{"title":"Demo Film","contentXtreamId":42,"playedAt":"2026-01-01T12:00:00.000Z"}}
                    }
                  ]
                }
                """.trimIndent()
            )
        )
        val activity = client.getActivity(baseUrl, "", "inst-123", "src-x")
        assertNotNull(activity)
        assertEquals(120_000L, activity!!.single().positionMs)
        assertEquals(600_000L, activity.single().durationMs)

        server.enqueue(MockResponse().setResponseCode(501))
        assertNull(client.getFavorites(baseUrl, "", "inst-123", "src-x"))
        server.enqueue(MockResponse().setResponseCode(404))
        assertNull(client.getHistory(baseUrl, "", "inst-123", "src-x"))
        server.enqueue(MockResponse().setResponseCode(405))
        assertNull(client.getActivity(baseUrl, "", "inst-123", "src-x"))

        // 409 is no longer silently tolerated.
        server.enqueue(MockResponse().setResponseCode(409).setBody("""{"code":"instance_changed","message":"Changed"}"""))
        try {
            client.getActivity(baseUrl, "", "inst-123", "src-x")
            fail("Expected ServerApiException for 409")
        } catch (e: ServerApiException) {
            assertEquals(409, e.statusCode)
        }

        // Push failures tolerated cleanly on 404/405/501.
        server.enqueue(MockResponse().setResponseCode(405))
        assertFalse(
            client.pushFavoriteOperation(
                baseUrl, "", "inst-123", "src-x", "shared", "dev-1",
                FavoriteItem("src-x", "42", CatalogueKind.MOVIE, "Demo Film"), true
            )
        )
        server.enqueue(MockResponse().setResponseCode(404))
        assertFalse(
            client.pushHistoryOperation(
                baseUrl, "", "inst-123", "src-x", "shared", "dev-1",
                HistoryItem("src-x", "42", CatalogueKind.MOVIE, "Demo Film")
            )
        )
        server.enqueue(MockResponse().setResponseCode(501))
        assertFalse(
            client.pushActivityOperation(
                baseUrl, "", "inst-123", "src-x", "shared", "dev-1",
                PlaybackProgress("src-x", "42", CatalogueKind.MOVIE, "Demo Film", positionMs = 5000, durationMs = 10000)
            )
        )
    }

    @Test
    fun `buildActivityOpPayload emits integer seconds handles seriesId and rejects invalid kinds`() {
        val ctx = SourceSyncContext("src-x", "inc-1", "xtream")

        // LIVE rejected
        assertNull(
            buildActivityOpPayload(
                "inst-1", "shared", ctx, "dev-1",
                PlaybackProgress("src-x", "10", CatalogueKind.LIVE, "Live Ch", positionMs = 5_000, durationMs = 0),
                0
            )
        )
        // SERIES without seriesId rejected
        assertNull(
            buildActivityOpPayload(
                "inst-1", "shared", ctx, "dev-1",
                PlaybackProgress("src-x", "20", CatalogueKind.SERIES, "Ep", seriesId = "", positionMs = 5_000, durationMs = 100_000),
                0
            )
        )
        // Movie with non-round ms emits integer seconds and omits durationSeconds when <= 0
        val noDur = buildActivityOpPayload(
            "inst-1", "shared", ctx, "dev-1",
            PlaybackProgress("src-x", "42", CatalogueKind.MOVIE, "Demo Film", positionMs = 12_900, durationMs = 500),
            expectedRevision = 3
        )
        assertNotNull(noDur)
        val resumeNoDur = noDur!!["operation"]!!.jsonObject["resume"]!!.jsonObject
        val posPrimitive = resumeNoDur["positionSeconds"] as JsonPrimitive
        assertFalse(posPrimitive.isString)
        assertEquals("12", posPrimitive.content)
        assertEquals(12L, posPrimitive.longOrNull)
        assertNull(resumeNoDur["durationSeconds"])

        // Episode emits seriesXtreamId and integer durationSeconds
        val epPayload = buildActivityOpPayload(
            "inst-1", "shared", ctx, "dev-1",
            PlaybackProgress("src-x", "101", CatalogueKind.SERIES, "Ep 1", seriesId = "99", positionMs = 45_500, durationMs = 2_400_900),
            expectedRevision = 1
        )
        assertNotNull(epPayload)
        val epOp = epPayload!!["operation"]!!.jsonObject
        val epResume = epOp["resume"]!!.jsonObject
        assertEquals("45", epResume["positionSeconds"]!!.jsonPrimitive.content)
        assertEquals("2400", epResume["durationSeconds"]!!.jsonPrimitive.content)
        assertEquals("99", epOp["positionMetadata"]!!.jsonObject["seriesXtreamId"]!!.jsonPrimitive.content)
    }

    @Test
    fun `buildFavoriteOpPayload strips category control chars uses m3u directUrl hash and omits raw url`() {
        val m3uCtx = SourceSyncContext("src-m", "inc-m", "m3u")
        val directUrl = "http://example.invalid/live/demo/pass/100.m3u8"
        val item = FavoriteItem(
            sourceId = "src-m",
            itemId = "channel-id-1",
            kind = CatalogueKind.LIVE,
            name = "Demo Channel",
            categoryId = "News\u0007\n\u007FGroup",
            directUrl = directUrl
        )
        val payload = buildFavoriteOpPayload("inst-1", "shared", m3uCtx, "dev-1", item, true, 0)
        assertNotNull(payload)
        val serialized = payload.toString()
        assertFalse(serialized.contains(directUrl))
        assertEquals(
            sha256Hex(directUrl),
            payload!!["address"]!!.jsonObject["content"]!!.jsonObject["urlHash"]!!.jsonPrimitive.content
        )
        assertEquals(
            "NewsGroup",
            payload["operation"]!!.jsonObject["snapshot"]!!.jsonObject["categoryId"]!!.jsonPrimitive.content
        )

        // Without directUrl and non-hash itemId, returns null instead of hashing itemId.
        assertNull(
            buildFavoriteOpPayload(
                "inst-1", "shared", m3uCtx, "dev-1",
                item.copy(directUrl = "", itemId = "plain-id"), true, 0
            )
        )
    }

    @Test
    fun `pushFavoriteOperationWithResult retries conflict revision and returns updated revision`() = runTest {
        server.enqueue(
            MockResponse().setBody("""{"sourceId":"src-x","sourceIncarnation":"inc-1","provider":"xtream"}""")
        )
        server.enqueue(
            MockResponse().setBody("""{"status":"conflict","state":{"revision":4,"member":false}}""")
        )
        server.enqueue(
            MockResponse().setBody("""{"status":"applied","state":{"revision":5,"member":true}}""")
        )
        val result = client.pushFavoriteOperationWithResult(
            baseUrl, "", "inst-1", "src-x", "shared", "dev-1",
            FavoriteItem("src-x", "42", CatalogueKind.MOVIE, "Demo Film"), true, expectedRevision = 1
        )
        assertTrue(result.success)
        assertEquals(5, result.revision)
        server.takeRequest() // context
        val firstOp = lenientJson.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val secondOp = lenientJson.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals("1", firstOp["operation"]!!.jsonObject["expectedRevision"]!!.jsonPrimitive.content)
        assertEquals("4", secondOp["operation"]!!.jsonObject["expectedRevision"]!!.jsonPrimitive.content)
    }

    @Test
    fun `pushHistoryOperation uses seriesId for xtream series and retries once on applied false`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """{"scope":{"instanceId":"inst-1","sourceId":"src-x","sourceIncarnation":"inc-1","provider":"xtream"},"state":{"revision":2,"cleared":0,"items":[]}}"""
            )
        )
        server.enqueue(
            MockResponse().setBody("""{"applied":false,"state":{"revision":7,"cleared":5,"items":[]}}""")
        )
        server.enqueue(
            MockResponse().setBody("""{"applied":true,"state":{"revision":8,"cleared":5,"items":[]}}""")
        )
        val ok = client.pushHistoryOperation(
            baseUrl, "", "inst-1", "src-x", "shared", "dev-1",
            HistoryItem("src-x", "101", CatalogueKind.SERIES, "Episode 1", seriesId = "55", watchedAtMs = 1700000000000L)
        )
        assertTrue(ok)
        server.takeRequest() // GET history
        val req1 = lenientJson.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val req2 = lenientJson.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val op1 = req1["operation"]!!.jsonObject
        val op2 = req2["operation"]!!.jsonObject
        assertEquals("55", op1["reference"]!!.jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals("series", op1["reference"]!!.jsonObject["kind"]!!.jsonPrimitive.content)
        assertEquals("2", op1["baseRevision"]!!.jsonPrimitive.content)
        assertEquals("7", op2["baseRevision"]!!.jsonPrimitive.content)
    }

    @Test
    fun `pushActivityOperationWithResult runs begin and checkpoint and preserves watched state`() = runTest {
        server.enqueue(
            MockResponse().setBody("""{"sourceId":"src-x","sourceIncarnation":"inc-1","provider":"xtream"}""")
        )
        // Begin conflict then applied
        server.enqueue(
            MockResponse().setBody("""{"status":"conflict","reason":"revision","state":{"revision":2,"generation":2,"watched":true}}""")
        )
        server.enqueue(
            MockResponse().setBody("""{"status":"applied","state":{"revision":3,"generation":3,"watched":true}}""")
        )
        // Checkpoint applied
        server.enqueue(
            MockResponse().setBody("""{"status":"applied","state":{"revision":4,"generation":3,"watched":true}}""")
        )

        val result = client.pushActivityOperationWithResult(
            baseUrl, "", "inst-1", "src-x", "shared", "dev-1",
            PlaybackProgress("src-x", "42", CatalogueKind.MOVIE, "Demo Film", positionMs = 30_500L, durationMs = 600_900L),
            expectedRevision = 0, session = null
        )
        assertTrue(result.success)
        assertEquals(4, result.revision)
        assertEquals(true, result.watched)
        assertNotNull(result.session)
        assertEquals(3, result.session!!.generation)
        assertEquals(1, result.session!!.sequence)

        server.takeRequest() // context
        val begin1 = lenientJson.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["operation"]!!.jsonObject
        val begin2 = lenientJson.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["operation"]!!.jsonObject
        val cp = lenientJson.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["operation"]!!.jsonObject
        assertEquals("begin", begin1["kind"]!!.jsonPrimitive.content)
        assertEquals("0", begin1["expectedRevision"]!!.jsonPrimitive.content)
        assertEquals("2", begin2["expectedRevision"]!!.jsonPrimitive.content)
        assertEquals("checkpoint", cp["kind"]!!.jsonPrimitive.content)
        assertEquals("3", cp["generation"]!!.jsonPrimitive.content)
        assertEquals("1", cp["sequence"]!!.jsonPrimitive.content)
        assertEquals("30", cp["resume"]!!.jsonObject["positionSeconds"]!!.jsonPrimitive.content)
        assertEquals("600", cp["resume"]!!.jsonObject["durationSeconds"]!!.jsonPrimitive.content)
    }

    @Test
    fun `getFavoritesPaged and getActivityPaged report truncated when reaching MAX_SYNC_PAGES`() = runTest {
        val pageCounter = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val n = pageCounter.incrementAndGet()
                return if (request.path?.contains("/favorites/") == true) {
                    MockResponse().setBody(
                        """{"entries":[],"cursor":"next-$n"}"""
                    )
                } else {
                    MockResponse().setBody(
                        """{"entries":[],"cursor":"act-$n"}"""
                    )
                }
            }
        }
        val favResult = client.getFavoritesPaged(baseUrl, "", "inst-1", "src-x")
        assertNotNull(favResult)
        assertTrue(favResult!!.truncated)
        assertEquals(IptvnatorServerClient.MAX_SYNC_PAGES, pageCounter.get())

        pageCounter.set(0)
        val actResult = client.getActivityPaged(baseUrl, "", "inst-1", "src-x")
        assertNotNull(actResult)
        assertTrue(actResult!!.truncated)
        assertEquals(IptvnatorServerClient.MAX_SYNC_PAGES, pageCounter.get())
    }

    @Test
    fun `fetchRawText and streamRawText send user agent and enforce byte cap`() = runTest {
        server.enqueue(MockResponse().setBody("#EXTM3U\nhttp://example.invalid/live/1.m3u8\n"))
        server.enqueue(MockResponse().setBody("#EXTM3U\nhttp://example.invalid/live/2.m3u8\n"))
        server.enqueue(MockResponse().setBody("0123456789ABCDEF"))

        val text = client.fetchRawText("$baseUrl/list1.m3u")
        assertTrue(text.startsWith("#EXTM3U"))
        assertEquals(DEFAULT_USER_AGENT, server.takeRequest().getHeader("User-Agent"))

        val lines = client.streamRawText("$baseUrl/list2.m3u", userAgent = "MyPlayer/1.0") { reader ->
            reader.readLines()
        }
        assertEquals(2, lines.size)
        assertEquals("MyPlayer/1.0", server.takeRequest().getHeader("User-Agent"))

        try {
            client.streamRawText("$baseUrl/big.m3u", maxBytes = 8L) { it.readText() }
            fail("Expected IOException when stream exceeds cap")
        } catch (e: IOException) {
            assertTrue(e.message.orEmpty().contains("maximum allowed size"))
        }
    }

    @Test
    fun `httpsDowngradeBlocker rejects https to http redirect and allows http to https upgrade`() {
        val httpsReq = Request.Builder().url("https://example.invalid/api/v1/instance").build()
        val downgradeRes = Response.Builder()
            .request(httpsReq)
            .protocol(Protocol.HTTP_1_1)
            .code(302)
            .message("Found")
            .header("Location", "http://example.invalid/api/v1/instance")
            .body("".toResponseBody("text/plain".toMediaType()))
            .build()
        try {
            httpsDowngradeBlocker.intercept(fakeChain(httpsReq, downgradeRes))
            fail("Expected IOException on HTTPS->HTTP redirect")
        } catch (e: IOException) {
            assertTrue(e.message.orEmpty().contains("HTTPS to HTTP"))
        }

        val httpReq = Request.Builder().url("http://example.invalid/api/v1/instance").build()
        val upgradeRes = Response.Builder()
            .request(httpReq)
            .protocol(Protocol.HTTP_1_1)
            .code(302)
            .message("Found")
            .header("Location", "https://example.invalid/api/v1/instance")
            .body("".toResponseBody("text/plain".toMediaType()))
            .build()
        val passed = httpsDowngradeBlocker.intercept(fakeChain(httpReq, upgradeRes))
        assertEquals(302, passed.code)
        passed.close()
    }

    @Test
    fun `jsonExt helpers parse iso naive local and numeric timestamps and typed getters`() {
        val expectedLocal = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getDefault()
        }.parse("2025-06-15 12:30:00")!!.time
        assertEquals(expectedLocal, parseIsoOrDateTimeToEpochMs("2025-06-15 12:30:00"))

        val expectedUtc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.parse("2025-06-15T12:30:00.000Z")!!.time
        assertEquals(expectedUtc, parseIsoOrDateTimeToEpochMs("2025-06-15T12:30:00.000Z"))
        assertEquals("2025-06-15T12:30:00.000Z", formatEpochMsIsoUtc(expectedUtc))

        assertEquals(1700000000_000L, parseIsoOrDateTimeToEpochMs("1700000000"))
        assertEquals(1700000000_123L, parseIsoOrDateTimeToEpochMs("1700000000123"))
        assertEquals(0L, parseIsoOrDateTimeToEpochMs("0"))
        assertEquals(0L, parseIsoOrDateTimeToEpochMs("-10"))
        assertEquals(0L, parseIsoOrDateTimeToEpochMs("not-a-date"))

        val obj = lenientJson.parseToJsonElement(
            """{"s":"hello","i":"42","l":9000000000000,"d":"3.5","b":"1","arr":["","first","second"]}"""
        ).asObjOrNull()!!
        assertEquals("hello", obj.str("missing", "s"))
        assertEquals(42, obj.intOrNull("i"))
        assertEquals(9000000000000L, obj.longOrNull("l"))
        assertEquals(3.5, obj.doubleOrNull("d")!!, 0.0001)
        assertEquals(true, obj.boolOrNull("b"))
        assertEquals("first", obj.firstStringFromFieldOrArray("arr"))
    }

    private fun fakeChain(request: Request, response: Response): Interceptor.Chain =
        Proxy.newProxyInstance(
            Interceptor.Chain::class.java.classLoader,
            arrayOf(Interceptor.Chain::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "request" -> request
                "proceed" -> response
                else -> error("Unexpected call: ${method.name}")
            }
        } as Interceptor.Chain
}

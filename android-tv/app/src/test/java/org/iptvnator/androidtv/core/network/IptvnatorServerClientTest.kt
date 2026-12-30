package org.iptvnator.androidtv.core.network

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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
import org.junit.Before
import org.junit.Test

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
    fun `getSources parses entries and normalizes m3u kinds`() = runTest {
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
                        "password": "demo"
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
        assertTrue(sources[1].isM3u)
        assertEquals("http://example.invalid/list.m3u", sources[1].playlistUrl)
    }

    @Test
    fun `getCatalogPage sends headers and parses live movie and series items`() = runTest {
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
                  "page": 0, "limit": 20, "total": 1, "revision": 5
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
        assertEquals("101", live.items.single().id)
        assertEquals("http://example.invalid/n.png", live.items.single().imageUrl)

        val movie = client.getCatalogPage(
            baseUrl, "tok-demo", "inst-123", "src-x", "\"rev-1\"", CatalogueKind.MOVIE
        )
        assertEquals("0", server.takeRequest().requestUrl?.queryParameter("refresh"))
        assertEquals("202", movie.items.single().id)
        assertEquals("mkv", movie.items.single().containerExtension)
        assertEquals("http://example.invalid/m.jpg", movie.items.single().imageUrl)

        val series = client.getCatalogPage(
            baseUrl, "tok-demo", "inst-123", "src-x", "\"rev-1\"", CatalogueKind.SERIES
        )
        assertEquals("303", series.items.single().id)
        assertEquals("http://example.invalid/s.jpg", series.items.single().imageUrl)
    }

    @Test(expected = SourceRevisionChangedException::class)
    fun `getCatalogPage throws SourceRevisionChangedException on 412`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(412)
                .setBody("""{"code":"catalogue_source_changed","message":"Verify source revision."}""")
        )
        client.getCatalogPage(
            baseUrl, "", "inst-123", "src-x", "\"stale\"", CatalogueKind.MOVIE
        )
    }

    @Test
    fun `getProfiles parses list and tolerates 404`() = runTest {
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

        server.enqueue(MockResponse().setResponseCode(404))
        assertTrue(client.getProfiles(baseUrl, "", "inst-123").isEmpty())
    }

    @Test
    fun `sync endpoints parse server payloads and tolerate unsupported status codes`() = runTest {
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
                  "state": {"revision":3,"items":[{"reference":{"provider":"xtream","kind":"movie","id":"42"},"snapshot":{"title":"Demo Film"},"removed":false,"viewedAt":1700000000000}]}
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
                      "state": {"revision":1,"resume":{"positionSeconds":120,"durationSeconds":600},"positionMetadata":{"title":"Demo Film","contentXtreamId":42,"playedAt":"2026-01-01T12:00:00.000Z"}}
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

        // Unsupported status codes tolerated cleanly.
        server.enqueue(MockResponse().setResponseCode(501))
        assertNull(client.getFavorites(baseUrl, "", "inst-123", "src-x"))
        server.enqueue(MockResponse().setResponseCode(404))
        assertNull(client.getHistory(baseUrl, "", "inst-123", "src-x"))
        server.enqueue(MockResponse().setResponseCode(409))
        assertNull(client.getActivity(baseUrl, "", "inst-123", "src-x"))

        // Push failures tolerated cleanly.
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
}

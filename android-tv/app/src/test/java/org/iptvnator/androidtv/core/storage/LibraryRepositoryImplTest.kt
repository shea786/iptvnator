package org.iptvnator.androidtv.core.storage

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.iptvnator.androidtv.core.model.AppSettings
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.ConnectionState
import org.iptvnator.androidtv.core.model.EpgEntry
import org.iptvnator.androidtv.core.model.PlaybackProgress
import org.iptvnator.androidtv.core.model.PlaybackTarget
import org.iptvnator.androidtv.core.model.SourceSummary
import org.iptvnator.androidtv.core.network.IptvnatorServerClient
import org.iptvnator.androidtv.core.network.M3uParser
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LibraryRepositoryImplTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var baseUrl: String
    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var preferences: AppPreferences
    private lateinit var repo: LibraryRepositoryImpl

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        baseUrl = server.url("/").toString().trimEnd('/')
        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val file = tempFolder.newFile("iptvnator_test.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
            produceFile = { file }
        )
        preferences = AppPreferences(dataStore)
        repo = LibraryRepositoryImpl.createForTest(preferences)
    }

    @After
    fun tearDown() {
        dataStoreScope.cancel()
        server.shutdown()
    }

    @Test
    fun `connect loads instance sources and catalog caches then retries once on 412`() = runTest {
        val catalogCalls = AtomicInteger(0)
        val sourcesCalls = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/instance" -> MockResponse().setBody(
                    """{"instanceId":"inst-1","service":"iptvnator","apiVersion":1,"storage":"server","auth":"none","capabilities":["xtream-catalogue-v1","profiles-v1"]}"""
                )
                request.path == "/api/v1/sources" -> {
                    val rev = if (sourcesCalls.getAndIncrement() == 0) "\\\"rev-1\\\"" else "\\\"rev-2\\\""
                    MockResponse().setBody(
                        """{"entries":[{"source":{"id":"src-1","title":"Demo","kind":"xtream","serverUrl":"http://example.invalid","username":"demo","password":"demo"},"revision":"$rev"}]}"""
                    )
                }
                request.path?.startsWith("/api/v1/playlists/src-1/catalog") == true -> {
                    val call = catalogCalls.incrementAndGet()
                    when {
                        call == 1 -> MockResponse().setBody(
                            """{"categories":[],"items":[{"stream_id":10,"name":"First"}],"page":0,"limit":40,"total":1,"revision":1}"""
                        )
                        call == 2 && request.getHeader("If-Match") == "\"rev-1\"" ->
                            MockResponse().setResponseCode(412).setBody("""{"code":"catalogue_source_changed","message":"Stale"}""")
                        else -> MockResponse().setBody(
                            """{"categories":[],"items":[{"stream_id":11,"name":"Refreshed"}],"page":0,"limit":40,"total":1,"revision":2}"""
                        )
                    }
                }
                request.path == "/api/v1/profiles" -> MockResponse().setBody(
                    """{"enabled":true,"revision":1,"profiles":[{"id":"default","scope":"shared","name":"Default"},{"id":"kid","scope":"profile:kid","name":"Family"}]}"""
                )
                else -> MockResponse().setResponseCode(404)
            }
        }

        val connected = repo.connect(baseUrl, "tok-demo")
        assertTrue(connected.isSuccess)
        assertTrue(repo.connectionStateFlow.value is ConnectionState.Connected)
        assertEquals("src-1", repo.currentSettings().activeSourceId)

        val firstPage = repo.loadCatalogPage("src-1", CatalogueKind.LIVE)
        val cachedPage = repo.loadCatalogPage("src-1", CatalogueKind.LIVE)
        assertEquals("First", firstPage.getOrThrow().items.single().name)
        assertEquals("First", cachedPage.getOrThrow().items.single().name)
        assertEquals(1, catalogCalls.get())

        val refreshedPage = repo.loadCatalogPage("src-1", CatalogueKind.LIVE, refresh = true)
        assertEquals("Refreshed", refreshedPage.getOrThrow().items.single().name)
        assertEquals(3, catalogCalls.get())
        assertEquals(2, sourcesCalls.get())

        val selected = repo.selectProfile("kid")
        assertTrue(selected.isSuccess)
        assertEquals("kid", repo.currentSettings().activeProfileId)
    }

    @Test
    fun `favorites history and progress persist locally even when sync endpoints return 404`() = runTest {
        val item = CatalogueItem("42", "Demo Channel", CatalogueKind.LIVE, categoryId = "news")
        val target = PlaybackTarget("src-1", "42", "Demo Movie", CatalogueKind.MOVIE)

        assertTrue(repo.toggleFavorite("src-1", item).getOrThrow())
        assertTrue(repo.isFavorite("src-1", "42", CatalogueKind.LIVE))
        repo.recordHistory("src-1", target)
        repo.reportProgress("src-1", target, positionMs = 30_000L, durationMs = 120_000L)

        val reloaded = LibraryRepositoryImpl.createForTest(preferences)
        assertEquals("42", reloaded.loadFavorites("src-1").getOrThrow().single().itemId)
        assertEquals("42", reloaded.loadHistory("src-1").getOrThrow().single().itemId)
        assertEquals(30_000L, reloaded.loadContinueWatching("src-1").getOrThrow().single().positionMs)

        assertFalse(reloaded.toggleFavorite("src-1", item).getOrThrow())
        assertFalse(reloaded.isFavorite("src-1", "42", CatalogueKind.LIVE))
    }

    @Test
    fun `empty remote favorites clears local favorites for active source only`() = runTest {
        val item1 = CatalogueItem("10", "Source1 Fav", CatalogueKind.MOVIE)
        val item2 = CatalogueItem("20", "Source2 Fav", CatalogueKind.MOVIE)
        repo.toggleFavorite("src-1", item1)
        repo.toggleFavorite("src-2", item2)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/instance" -> MockResponse().setBody("""{"instanceId":"inst-1"}""")
                request.path == "/api/v1/sources" -> MockResponse().setBody(
                    """{"entries":[{"source":{"id":"src-1","title":"S1","kind":"xtream","serverUrl":"http://example.invalid","username":"demo","password":"demo"},"revision":"\"r1\""}]}"""
                )
                request.path?.startsWith("/api/v1/favorites/sources/src-1/items") == true ->
                    MockResponse().setBody("""{"entries":[]}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(repo.connect(baseUrl).isSuccess)
        val favs1 = repo.loadFavorites("src-1").getOrThrow()
        assertTrue(favs1.isEmpty())
        assertEquals(listOf("20"), repo.favoritesFlow.value.map { it.itemId })
    }

    @Test
    fun `truncated remote favorites skips destructive pruning`() = runTest {
        val localItem = CatalogueItem("99", "Local Kept", CatalogueKind.MOVIE)
        repo.toggleFavorite("src-1", localItem)
        val calls = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/instance" -> MockResponse().setBody("""{"instanceId":"inst-1"}""")
                request.path == "/api/v1/sources" -> MockResponse().setBody(
                    """{"entries":[{"source":{"id":"src-1","title":"S1","kind":"xtream","serverUrl":"http://example.invalid","username":"demo","password":"demo"},"revision":"\"r1\""}]}"""
                )
                request.path?.startsWith("/api/v1/favorites/sources/src-1/items") == true -> {
                    val c = calls.incrementAndGet()
                    MockResponse().setBody("""{"entries":[],"cursor":"p-$c"}""")
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(repo.connect(baseUrl).isSuccess)
        assertEquals(IptvnatorServerClient.MAX_SYNC_PAGES, calls.get())
        assertEquals(listOf("99"), repo.favoritesFlow.value.map { it.itemId })
    }

    @Test
    fun `remote history clear barrier filters older items and replaces active source slice`() = runTest {
        repo.recordHistory("src-1", PlaybackTarget("src-1", "old", "Old", CatalogueKind.MOVIE))
        repo.recordHistory("src-2", PlaybackTarget("src-2", "other", "Other", CatalogueKind.MOVIE))

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/instance" -> MockResponse().setBody("""{"instanceId":"inst-1"}""")
                request.path == "/api/v1/sources" -> MockResponse().setBody(
                    """{"entries":[{"source":{"id":"src-1","title":"S1","kind":"xtream","serverUrl":"http://example.invalid","username":"demo","password":"demo"},"revision":"\"r1\""}]}"""
                )
                request.path?.startsWith("/api/v1/history/sources/src-1") == true -> MockResponse().setBody(
                    """
                    {
                      "scope":{"instanceId":"inst-1","sourceId":"src-1","sourceIncarnation":"inc-1","provider":"xtream"},
                      "state":{
                        "revision":10,
                        "cleared":5,
                        "items":[
                          {"reference":{"provider":"xtream","kind":"movie","id":"1"},"snapshot":{"title":"Cleared"},"revision":4,"removed":false,"viewedAt":1000},
                          {"reference":{"provider":"xtream","kind":"movie","id":"2"},"snapshot":{"title":"Removed"},"revision":8,"removed":true,"viewedAt":2000},
                          {"reference":{"provider":"xtream","kind":"movie","id":"3"},"snapshot":{"title":"Fresh"},"revision":9,"removed":false,"viewedAt":3000}
                        ]
                      }
                    }
                    """.trimIndent()
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(repo.connect(baseUrl).isSuccess)
        val s1History = repo.loadHistory("src-1").getOrThrow()
        assertEquals(listOf("3"), s1History.map { it.itemId })
        assertTrue(repo.historyFlow.value.any { it.sourceId == "src-2" && it.itemId == "other" })
    }

    @Test
    fun `remote activity watched and resume null resets propagate watched and prune active source`() = runTest {
        repo.reportProgress("src-1", PlaybackTarget("src-1", "10", "To Reset", CatalogueKind.MOVIE), 50_000L, 500_000L)
        repo.reportProgress("src-2", PlaybackTarget("src-2", "20", "Other Src", CatalogueKind.MOVIE), 50_000L, 500_000L)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/instance" -> MockResponse().setBody("""{"instanceId":"inst-1"}""")
                request.path == "/api/v1/sources" -> MockResponse().setBody(
                    """{"entries":[{"source":{"id":"src-1","title":"S1","kind":"xtream","serverUrl":"http://example.invalid","username":"demo","password":"demo"},"revision":"\"r1\""}]}"""
                )
                request.path?.startsWith("/api/v1/activity/sources/src-1/items") == true -> MockResponse().setBody(
                    """
                    {
                      "entries":[
                        {
                          "address":{"instanceId":"inst-1","scope":"shared","sourceId":"src-1","sourceIncarnation":"inc-1","content":{"provider":"xtream","kind":"vod","id":"10"}},
                          "state":{"revision":3,"watched":false,"resume":null}
                        },
                        {
                          "address":{"instanceId":"inst-1","scope":"shared","sourceId":"src-1","sourceIncarnation":"inc-1","content":{"provider":"xtream","kind":"vod","id":"11"}},
                          "state":{"revision":2,"watched":true,"resume":null,"positionMetadata":{"title":"Watched Movie","playedAt":"2026-01-01T12:00:00.000Z"}}
                        },
                        {
                          "address":{"instanceId":"inst-1","scope":"shared","sourceId":"src-1","sourceIncarnation":"inc-1","content":{"provider":"xtream","kind":"vod","id":"12"}},
                          "state":{"revision":1,"watched":false,"resume":{"positionSeconds":60,"durationSeconds":600},"positionMetadata":{"title":"Active Movie","playedAt":"2026-01-01T12:05:00.000Z"}}
                        }
                      ]
                    }
                    """.trimIndent()
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(repo.connect(baseUrl).isSuccess)
        val cw = repo.loadContinueWatching("src-1").getOrThrow()
        assertEquals(listOf("12"), cw.map { it.itemId })
        assertFalse(repo.progressMapFlow.value.containsKey("src-1:movie:10"))
        assertTrue(repo.progressMapFlow.value["src-1:movie:11"]!!.watched)
        assertTrue(repo.progressMapFlow.value["src-1:movie:11"]!!.isFinished)
        assertTrue(repo.progressMapFlow.value.containsKey("src-2:movie:20"))
    }

    @Test
    fun `selectProfile isolates local storage across profiles and fails closed on 404 unlock`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/instance" -> MockResponse().setBody("""{"instanceId":"inst-1"}""")
                request.path == "/api/v1/sources" -> MockResponse().setBody(
                    """{"entries":[{"source":{"id":"src-1","title":"S1","kind":"xtream","serverUrl":"http://example.invalid","username":"demo","password":"demo"},"revision":"\"r1\""}]}"""
                )
                request.path == "/api/v1/profiles" -> MockResponse().setBody(
                    """
                    {
                      "enabled":true,
                      "profiles":[
                        {"id":"default","scope":"shared","name":"Default","hasPin":false},
                        {"id":"p2","scope":"profile:p2","name":"Profile 2","hasPin":false},
                        {"id":"locked","scope":"profile:locked","name":"Locked","hasPin":true}
                      ]
                    }
                    """.trimIndent()
                )
                request.path == "/api/v1/profiles/locked/unlock" -> MockResponse().setResponseCode(404)
                else -> MockResponse().setResponseCode(404)
            }
        }

        assertTrue(repo.connect(baseUrl).isSuccess)
        repo.toggleFavorite("src-1", CatalogueItem("1", "Shared Fav", CatalogueKind.MOVIE))
        assertEquals(listOf("1"), repo.favoritesFlow.value.map { it.itemId })

        assertTrue(repo.selectProfile("p2").isSuccess)
        assertTrue(repo.favoritesFlow.value.isEmpty())
        repo.toggleFavorite("src-1", CatalogueItem("2", "P2 Fav", CatalogueKind.MOVIE))
        assertEquals(listOf("2"), repo.favoritesFlow.value.map { it.itemId })

        assertTrue(repo.selectProfile("default").isSuccess)
        assertEquals(listOf("1"), repo.favoritesFlow.value.map { it.itemId })

        // Locked profile unlock returning 404 must fail closed.
        assertTrue(repo.selectProfile("locked", "1234").isFailure)
        assertEquals("default", repo.currentSettings().activeProfileId)
    }

    @Test
    fun `disconnect cancels in flight connect and clears local flows and persisted data`() = runTest {
        val sourcesEntered = CountDownLatch(1)
        val allowSources = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/instance" -> MockResponse().setBody("""{"instanceId":"inst-1"}""")
                "/api/v1/sources" -> {
                    sourcesEntered.countDown()
                    allowSources.await(3, TimeUnit.SECONDS)
                    MockResponse().setBody(
                        """{"entries":[{"source":{"id":"src-1","title":"S1","kind":"xtream","serverUrl":"http://example.invalid","username":"demo","password":"demo"},"revision":"\"r1\""}]}"""
                    )
                }
                else -> MockResponse().setResponseCode(404)
            }
        }

        repo.toggleFavorite("src-1", CatalogueItem("1", "Local Fav", CatalogueKind.MOVIE))
        repo.recordHistory("src-1", PlaybackTarget("src-1", "1", "Hist", CatalogueKind.MOVIE))
        repo.reportProgress("src-1", PlaybackTarget("src-1", "1", "Prog", CatalogueKind.MOVIE), 10_000L, 100_000L)

        val connectJob = launch(Dispatchers.IO) {
            runSuspendCatching { repo.connect(baseUrl) }
        }
        assertTrue(withContext(Dispatchers.IO) { sourcesEntered.await(3, TimeUnit.SECONDS) })
        repo.disconnect()
        allowSources.countDown()
        connectJob.join()

        assertEquals(ConnectionState.Disconnected, repo.connectionStateFlow.value)
        assertTrue(repo.sourcesFlow.value.isEmpty())
        assertTrue(repo.favoritesFlow.value.isEmpty())
        assertTrue(repo.historyFlow.value.isEmpty())
        assertTrue(repo.progressMapFlow.value.isEmpty())
        assertTrue(preferences.loadLocalFavorites().isEmpty())
        assertTrue(preferences.loadLocalHistory().isEmpty())
        assertTrue(preferences.loadLocalProgress().isEmpty())
    }

    @Test
    fun `m3u source coalesces concurrent cold loads keeps single active cache and resolves urlHash`() = runTest {
        val m3uDownloads = AtomicInteger(0)
        val liveUrl = "http://example.invalid/live/demo/pass/1.m3u8"
        val liveHash = M3uParser.urlHash(liveUrl)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/instance" -> MockResponse().setBody(
                    """{"instanceId":"inst-m3u","service":"iptvnator","apiVersion":1,"storage":"server","auth":"none"}"""
                )
                request.path == "/api/v1/sources" -> MockResponse().setBody(
                    """
                    {
                      "entries":[
                        {"source":{"id":"m3u-1","title":"M3U 1","kind":"m3u-url","url":"$baseUrl/list1.m3u"},"revision":"\"r1\""},
                        {"source":{"id":"m3u-2","title":"M3U 2","kind":"m3u-url","url":"$baseUrl/list2.m3u"},"revision":"\"r2\""}
                      ]
                    }
                    """.trimIndent()
                )
                request.path == "/list1.m3u" -> {
                    m3uDownloads.incrementAndGet()
                    Thread.sleep(150)
                    MockResponse().setBody("#EXTM3U\n#EXTINF:-1 tvg-id=\"ch1\" group-title=\"News\",Demo Live\n$liveUrl\n")
                }
                request.path == "/list2.m3u" -> MockResponse().setBody(
                    "#EXTM3U\n#EXTINF:-1 tvg-id=\"ch2\" group-title=\"Sports\",Sport Live\nhttp://example.invalid/live/2.m3u8\n"
                )
                request.path?.startsWith("/api/v1/favorites/sources/m3u-1/items") == true -> MockResponse().setBody(
                    """
                    {
                      "entries":[
                        {
                          "address":{"instanceId":"inst-m3u","scope":"shared","sourceId":"m3u-1","sourceIncarnation":"inc-1","content":{"provider":"m3u","version":1,"urlHash":"$liveHash"}},
                          "state":{"revision":1,"member":true,"snapshot":{"title":"Demo Live"}}
                        }
                      ]
                    }
                    """.trimIndent()
                )
                else -> MockResponse().setResponseCode(404)
            }
        }

        assertTrue(repo.connect(baseUrl).isSuccess)
        val beforeLoadFav = repo.favoritesFlow.value.single()
        assertEquals(liveHash, beforeLoadFav.itemId)

        // 3 concurrent cold loads should download /list1.m3u only once.
        val results = listOf(
            async { repo.loadCatalogPage("m3u-1", CatalogueKind.LIVE) },
            async { repo.loadCatalogPage("m3u-1", CatalogueKind.MOVIE) },
            async { repo.loadCatalogPage("m3u-1", CatalogueKind.SERIES) }
        ).awaitAll()
        assertEquals(1, results[0].getOrThrow().items.size)
        assertEquals(1, m3uDownloads.get())

        // Remote M3U favorite gets reconciled with directUrl and catalog itemId.
        val resolvedFav = repo.favoritesFlow.value.single()
        assertEquals("ch1", resolvedFav.itemId)
        assertEquals(liveUrl, resolvedFav.directUrl)

        // buildStreamUrl resolves by urlHash too.
        val streamUrl = repo.buildStreamUrl(
            "m3u-1",
            PlaybackTarget("m3u-1", liveHash, "Demo Live", CatalogueKind.LIVE)
        ).getOrThrow()
        assertEquals(liveUrl, streamUrl)

        // Loading m3u-2 replaces single active cache entry.
        val secondPage = repo.loadCatalogPage("m3u-2", CatalogueKind.LIVE).getOrThrow()
        assertEquals("Sport Live", secondPage.items.single().name)
    }

    @Test
    fun `runSuspendCatching rethrows CancellationException and catches IOException`() = runTest {
        val caught = runSuspendCatching<String> { throw IOException("net down") }
        assertTrue(caught.isFailure)
        try {
            runSuspendCatching<String> { throw CancellationException("cancelled") }
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // expected
        }
    }

    @Test
    fun `non xtream sources short circuit detail and epg lookups`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/instance" -> MockResponse().setBody("""{"instanceId":"inst-1"}""")
                "/api/v1/sources" -> MockResponse().setBody(
                    """
                    {
                      "entries":[
                        {"source":{"id":"st-1","title":"Stalker","kind":"stalker","portalUrl":"http://example.invalid"},"revision":"\"r1\""},
                        {"source":{"id":"m3u-1","title":"M3U","kind":"m3u-url","url":"$baseUrl/list.m3u"},"revision":"\"r2\""}
                      ]
                    }
                    """.trimIndent()
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(repo.connect(baseUrl).isSuccess)
        // Prefers M3U over Stalker when no Xtream source exists.
        assertEquals("m3u-1", repo.currentSettings().activeSourceId)
        assertTrue(repo.loadVodDetails("m3u-1", "1").isFailure)
        assertTrue(repo.loadSeriesDetails("m3u-1", "1").isFailure)
        assertTrue(repo.loadShortEpg("m3u-1", "1").getOrThrow().isEmpty())
    }

    @Test
    fun `default source selection prefers xtream over stalker and updateSettings does not rebind changed url`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/instance" -> MockResponse().setBody("""{"instanceId":"inst-1"}""")
                "/api/v1/sources" -> MockResponse().setBody(
                    """
                    {
                      "entries":[
                        {"source":{"id":"st-1","title":"Stalker","kind":"stalker","portalUrl":"http://example.invalid"},"revision":"\"r1\""},
                        {"source":{"id":"xt-1","title":"Xtream","kind":"xtream","serverUrl":"http://example.invalid","username":"demo","password":"demo"},"revision":"\"r2\""}
                      ]
                    }
                    """.trimIndent()
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(repo.connect(baseUrl).isSuccess)
        assertEquals("xt-1", repo.currentSettings().activeSourceId)

        val before = repo.connectionStateFlow.value as ConnectionState.Connected
        assertEquals(baseUrl, before.serverUrl)

        repo.updateSettings { it.copy(serverUrl = "http://other.example.invalid") }
        val after = repo.connectionStateFlow.value as ConnectionState.Connected
        assertEquals(baseUrl, after.serverUrl)
    }

    @Test
    fun `connect redacts sensitive query strings in error state`() = runTest {
        val result = repo.connect("http://example.invalid/live/demo/secret/100.m3u8?password=secret")
        assertTrue(result.isFailure)
        val error = repo.connectionStateFlow.value as ConnectionState.Error
        assertFalse(error.serverUrl.contains("secret"))
        assertFalse(error.message.contains("secret"))
    }

    @Test
    fun `appPreferences caches deviceId and caps persisted progress to 300 entries`() = runTest {
        val id1 = preferences.getOrCreateDeviceId()
        val id2 = preferences.getOrCreateDeviceId()
        assertTrue(id1.startsWith("androidtv-"))
        assertEquals(id1, id2)

        val many = (1..320).associate { idx ->
            val key = "src-1:movie:$idx"
            key to PlaybackProgress(
                sourceId = "src-1",
                itemId = "$idx",
                kind = CatalogueKind.MOVIE,
                positionMs = 10_000L,
                durationMs = 100_000L,
                updatedAtMs = idx.toLong()
            )
        }
        preferences.saveLocalProgress(many)
        val loaded = preferences.loadLocalProgress()
        assertEquals(AppPreferences.MAX_PERSISTED_PROGRESS, loaded.size)
        assertFalse(loaded.containsKey("src-1:movie:1"))
        assertFalse(loaded.containsKey("src-1:movie:20"))
        assertTrue(loaded.containsKey("src-1:movie:21"))
        assertTrue(loaded.containsKey("src-1:movie:320"))
    }

    @Test
    fun `models redact sensitive fields and evaluate progressFraction and isFinished`() {
        val item = CatalogueItem("1", "Demo", CatalogueKind.LIVE, directUrl = "http://example.invalid/secret-token")
        val target = PlaybackTarget("s", "1", "Demo", CatalogueKind.LIVE, directUrl = "http://example.invalid/secret-token")
        val src = SourceSummary("s", "Demo", "xtream", "1", serverUrl = "http://example.invalid", username = "u1", password = "p1")
        val settings = AppSettings(serverUrl = "http://example.invalid", accessToken = "tok-secret")

        assertFalse(item.toString().contains("secret-token"))
        assertFalse(target.toString().contains("secret-token"))
        assertFalse(src.toString().contains("p1"))
        assertFalse(settings.toString().contains("tok-secret"))

        val epg = EpgEntry("Show", startEpochSec = 100L, endEpochSec = 200L)
        assertEquals(0f, epg.progressFraction(50L), 0.001f)
        assertEquals(0.5f, epg.progressFraction(150L), 0.001f)
        assertEquals(1f, epg.progressFraction(250L), 0.001f)
        assertEquals(0f, EpgEntry("Empty", startEpochSec = 100L, endEpochSec = 100L).progressFraction(100L), 0.001f)

        assertFalse(PlaybackProgress("s", "1", CatalogueKind.MOVIE, positionMs = 89_000L, durationMs = 100_000L).isFinished)
        assertTrue(PlaybackProgress("s", "1", CatalogueKind.MOVIE, positionMs = 90_000L, durationMs = 100_000L).isFinished)
        assertTrue(PlaybackProgress("s", "1", CatalogueKind.MOVIE, positionMs = 0L, durationMs = 0L, watched = true).isFinished)
    }
}

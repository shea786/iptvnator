package org.iptvnator.androidtv.core.storage

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.iptvnator.androidtv.core.model.CatalogueItem
import org.iptvnator.androidtv.core.model.CatalogueKind
import org.iptvnator.androidtv.core.model.ConnectionState
import org.iptvnator.androidtv.core.model.PlaybackTarget
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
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

        // New repository instance backed by the same DataStore file.
        val reloaded = LibraryRepositoryImpl.createForTest(preferences)
        assertEquals("42", reloaded.loadFavorites("src-1").getOrThrow().single().itemId)
        assertEquals("42", reloaded.loadHistory("src-1").getOrThrow().single().itemId)
        assertEquals(30_000L, reloaded.loadContinueWatching("src-1").getOrThrow().single().positionMs)

        assertFalse(reloaded.toggleFavorite("src-1", item).getOrThrow())
        assertFalse(reloaded.isFavorite("src-1", "42", CatalogueKind.LIVE))
    }

    @Test
    fun `m3u source fallback parses playlist from playlistUrl`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/instance" -> MockResponse().setBody(
                    """{"instanceId":"inst-m3u","service":"iptvnator","apiVersion":1,"storage":"server","auth":"none"}"""
                )
                "/api/v1/sources" -> MockResponse().setBody(
                    """{"entries":[{"source":{"id":"m3u-1","title":"Demo M3U","kind":"m3u-url","url":"$baseUrl/list.m3u"},"revision":"\"r1\""}]}"""
                )
                "/list.m3u" -> MockResponse().setBody(
                    "#EXTM3U\n#EXTINF:-1 tvg-id=\"ch1\" group-title=\"News\",Demo Live\nhttp://example.invalid/live/1.m3u8\n"
                )
                else -> MockResponse().setResponseCode(404)
            }
        }

        assertTrue(repo.connect(baseUrl).isSuccess)
        val page = repo.loadCatalogPage("m3u-1", CatalogueKind.LIVE).getOrThrow()
        assertEquals(1, page.items.size)
        assertEquals("Demo Live", page.items.single().name)
    }

    @Test
    fun `connect redacts sensitive query strings in error state`() = runTest {
        val result = repo.connect("http://example.invalid/live/demo/secret/100.m3u8?password=secret")
        assertTrue(result.isFailure)
        val error = repo.connectionStateFlow.value as ConnectionState.Error
        assertFalse(error.serverUrl.contains("secret"))
        assertFalse(error.message.contains("secret"))
    }
}

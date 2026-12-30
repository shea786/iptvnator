package org.iptvnator.androidtv.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlRedactorTest {

    @Test
    fun `redact masks xtream query params`() {
        val raw = "http://example.invalid/player_api.php?username=demo&password=secret123&action=get_vod_info&token=tok99&access_token=acc77"
        val redacted = UrlRedactor.redact(raw)

        assertFalse(redacted.contains("demo"))
        assertFalse(redacted.contains("secret123"))
        assertFalse(redacted.contains("tok99"))
        assertFalse(redacted.contains("acc77"))
        assertTrue(redacted.contains("username=***"))
        assertTrue(redacted.contains("password=***"))
        assertTrue(redacted.contains("token=***"))
        assertTrue(redacted.contains("access_token=***"))
        assertTrue(redacted.contains("action=get_vod_info"))
    }

    @Test
    fun `redact masks marked live movie and series paths`() {
        val live = UrlRedactor.redact("http://example.invalid/live/demo/pass123/4567.m3u8")
        val movie = UrlRedactor.redact("https://example.invalid/movie/demo/pass123/890.mp4")
        val series = UrlRedactor.redact("https://example.invalid/series/demo/pass123/12.mkv?x=1")

        assertEquals("http://example.invalid/live/***/***/4567.m3u8", live)
        assertEquals("https://example.invalid/movie/***/***/890.mp4", movie)
        assertEquals("https://example.invalid/series/***/***/12.mkv?x=1", series)
    }

    @Test
    fun `redact masks markerless xtream paths`() {
        val withExt = UrlRedactor.redact("http://example.invalid:8080/demo/secret/12345.ts")
        val noExt = UrlRedactor.redact("https://example.invalid/demo/secret/67890")

        assertEquals("http://example.invalid:8080/***/***/12345.ts", withExt)
        assertEquals("https://example.invalid/***/***/67890", noExt)
    }

    @Test
    fun `redact masks embedded urls bearer tokens and userinfo`() {
        val raw = "Failed GET http://demo:pass@example.invalid/live/demo/pass/42.m3u8 with Authorization: Bearer topsecret"
        val redacted = UrlRedactor.redact(raw)

        assertFalse(redacted.contains("demo"))
        assertFalse(redacted.contains("pass"))
        assertFalse(redacted.contains("topsecret"))
        assertTrue(redacted.contains("http://***@example.invalid/live/***/***/42.m3u8"))
        assertTrue(redacted.contains("Bearer ***"))
    }

    @Test
    fun `redact leaves non-xtream api urls intact`() {
        val sources = "http://example.invalid/api/v1/sources"
        val catalog = "https://example.invalid/api/v1/playlists/src-1/catalog?kind=movie&page=0"

        assertEquals(sources, UrlRedactor.redact(sources))
        assertEquals(catalog, UrlRedactor.redact(catalog))
    }

    @Test
    fun `normalizeServerUrl prepends http and strips trailing slashes`() {
        assertEquals("http://example.invalid", UrlRedactor.normalizeServerUrl("example.invalid/"))
        assertEquals("http://example.invalid:8080", UrlRedactor.normalizeServerUrl("  example.invalid:8080///  "))
        assertEquals("https://example.invalid/iptv", UrlRedactor.normalizeServerUrl("https://example.invalid/iptv/"))
        assertEquals("http://[::1]:8080", UrlRedactor.normalizeServerUrl("[::1]:8080/"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `normalizeServerUrl rejects blank input`() {
        UrlRedactor.normalizeServerUrl("   ")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `normalizeServerUrl rejects ftp scheme`() {
        UrlRedactor.normalizeServerUrl("ftp://example.invalid")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `normalizeServerUrl rejects javascript scheme`() {
        UrlRedactor.normalizeServerUrl("javascript:alert(1)")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `normalizeServerUrl rejects embedded whitespace`() {
        UrlRedactor.normalizeServerUrl("http://example.invalid/my server")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `normalizeServerUrl rejects control characters`() {
        UrlRedactor.normalizeServerUrl("http://example.invalid\n")
    }

    @Test
    fun `redact masks api_key key pass and pwd query parameters`() {
        val raw = "http://example.invalid/api?api_key=abc123&key=k99&pass=secret1&pwd=secret2"
        val redacted = UrlRedactor.redact(raw)
        assertEquals("http://example.invalid/api?api_key=***&key=***&pass=***&pwd=***", redacted)
    }

    @Test
    fun `redact masks user apikey auth secret sig signature and mac query params`() {
        val raw = "https://example.invalid/s?user=alice&apikey=ak1&auth=au2&secret=sec3&sig=s4&signature=sig5&mac=00:1A:79:00:00:01"
        val redacted = UrlRedactor.redact(raw)
        assertEquals(
            "https://example.invalid/s?user=***&apikey=***&auth=***&secret=***&sig=***&signature=***&mac=***",
            redacted
        )
    }

    @Test
    fun `redact masks timeshift path credentials`() {
        val raw = "http://example.invalid/timeshift/demo/pass123/60/2026-01-01:12-00/456.ts"
        val redacted = UrlRedactor.redact(raw)
        assertEquals("http://example.invalid/timeshift/***/***/60/2026-01-01:12-00/456.ts", redacted)
    }

    @Test
    fun `redact masks markerless paths with subpath prefix parentheses and trailing dot`() {
        val subpath = UrlRedactor.redact("http://example.invalid/iptv/demo/secret/12345.ts")
        val parens = UrlRedactor.redact("Error (https://example.invalid/demo/secret/999.mp4).")
        val trailingDot = UrlRedactor.redact("Failed at https://example.invalid/demo/secret/777.")
        assertEquals("http://example.invalid/iptv/***/***/12345.ts", subpath)
        assertEquals("Error (https://example.invalid/***/***/999.mp4).", parens)
        assertEquals("Failed at https://example.invalid/***/***/777.", trailingDot)
    }

    @Test
    fun `redact masks authority userinfo containing at symbol in password`() {
        val raw = "http://demo:p@ss@word@example.invalid/live/demo/pass/42.m3u8"
        val redacted = UrlRedactor.redact(raw)
        assertFalse(redacted.contains("p@ss"))
        assertFalse(redacted.contains("word"))
        assertEquals("http://***@example.invalid/live/***/***/42.m3u8", redacted)
    }
}

package org.iptvnator.androidtv.core.network

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object UrlRedactor {
    private val userInfoPattern = Regex("(?i)(https?://)([^/?#\\s\"'<>]+)@")
    private val bearerPattern = Regex("(?i)(Bearer\\s+)([^\\s\"']+)")
    private val sensitiveQueryPattern = Regex(
        "(?i)([?&](?:username|user|password|pass|pwd|token|access_token|api_key|apikey|key|auth|secret|signature|sig|mac)=)([^&#\\s\"'<>\\]},;)]+)"
    )
    private val markedPathPattern = Regex(
        "(?i)(/(?:live|movie|series|timeshift)/)([^/\\s?#]+)/([^/\\s?#]+)(?=/|$|\\?|#|\\s|\"|'|<|>|\\]|\\}|,|;|\\))"
    )
    private val markerlessPathPattern = Regex(
        "(?i)(https?://[^/\\s?#]+/(?!(?:api|timeshift)/)(?:(?!timeshift/)[^/\\s?#]+/)*)([^/\\s?#]+)/([^/\\s?#]+)(/\\d+(?:\\.[A-Za-z0-9]+)?)(?=$|[?#\\s\"'<>\\]},;:).])"
    )
    private val hostPortPattern = Regex("^[^:/?#]+:\\d+(/.*)?$")
    private val ipv6HostPattern = Regex("^\\[[^\\]]+\\](:\\d+)?(/.*)?$")

    fun redact(raw: String): String {
        if (raw.isBlank()) return raw
        var result = raw
        result = userInfoPattern.replace(result) { match ->
            "${match.groupValues[1]}***@"
        }
        result = bearerPattern.replace(result) { match ->
            "${match.groupValues[1]}***"
        }
        result = sensitiveQueryPattern.replace(result) { match ->
            "${match.groupValues[1]}***"
        }
        result = markedPathPattern.replace(result) { match ->
            "${match.groupValues[1]}***/***"
        }
        result = markerlessPathPattern.replace(result) { match ->
            "${match.groupValues[1]}***/***${match.groupValues[4]}"
        }
        return result
    }

    fun normalizeServerUrl(raw: String): String {
        require(raw.none { it.code < 0x20 || it.code == 0x7F }) {
            "Server URL must not contain control characters."
        }
        val trimmed = raw.trim()
        require(trimmed.isNotEmpty()) { "Server URL is required." }
        require(trimmed.none { it.isWhitespace() }) {
            "Server URL must not contain whitespace or control characters."
        }

        val candidate = if (trimmed.contains("://")) {
            val scheme = trimmed.substringBefore("://").lowercase()
            require(scheme == "http" || scheme == "https") {
                "Server URL must use http or https."
            }
            trimmed
        } else {
            val firstSlash = trimmed.indexOf('/')
            val beforeSlash = if (firstSlash >= 0) trimmed.substring(0, firstSlash) else trimmed
            if (beforeSlash.contains(':')) {
                require(hostPortPattern.matches(trimmed) || ipv6HostPattern.matches(trimmed)) {
                    "Server URL must use http or https."
                }
            }
            "http://$trimmed"
        }

        val parsed = candidate.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid server URL.")
        require(parsed.scheme == "http" || parsed.scheme == "https") {
            "Server URL must use http or https."
        }
        require(parsed.host.isNotBlank()) { "Server URL host is required." }
        require(parsed.username.isEmpty() && parsed.password.isEmpty()) {
            "Server URL must not embed credentials."
        }
        require(parsed.encodedQuery == null && parsed.fragment == null) {
            "Server URL must not include query parameters or fragments."
        }

        return parsed.toString().trimEnd('/')
    }
}

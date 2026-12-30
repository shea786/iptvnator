package org.iptvnator.androidtv.core.network

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal const val DEFAULT_MAX_BODY_BYTES = 32L * 1024L * 1024L
internal const val MAX_M3U_STREAM_BYTES = 64L * 1024L * 1024L
internal const val DEFAULT_USER_AGENT = "IPTVnator-AndroidTV"
private const val ERROR_BODY_MAX_BYTES = 64L * 1024L

internal fun resolveUserAgent(raw: String): String =
    raw.filter { it.code in 0x20..0x7E }.trim().ifBlank { DEFAULT_USER_AGENT }

internal val httpsDowngradeBlocker: Interceptor = Interceptor { chain ->
    val request = chain.request()
    val response = chain.proceed(request)
    if (request.url.isHttps && response.isRedirect) {
        val location = response.header("Location")
        val target = if (!location.isNullOrBlank()) request.url.resolve(location) else null
        if (target != null && !target.isHttps) {
            response.close()
            throw IOException("Refused insecure redirect from HTTPS to HTTP.")
        }
    }
    response
}

internal val sharedBaseHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .addNetworkInterceptor(httpsDowngradeBlocker)
        .build()
}

internal val lenientJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
}

internal data class HttpResult(
    val code: Int,
    val isSuccessful: Boolean,
    val body: String
)

internal suspend fun Call.awaitBody(maxBytes: Long = DEFAULT_MAX_BODY_BYTES): HttpResult =
    suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation {
            runCatching { cancel() }
        }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isActive) return
                val safeMessage = UrlRedactor.redact(e.message ?: e.javaClass.simpleName)
                cont.resumeWithException(IOException(safeMessage))
            }

            override fun onResponse(call: Call, response: Response) {
                if (!cont.isActive) {
                    runCatching { response.close() }
                    return
                }
                try {
                    response.use { res ->
                        val text = res.body?.let { readBoundedText(it, maxBytes) }.orEmpty()
                        if (cont.isActive) {
                            cont.resume(HttpResult(res.code, res.isSuccessful, text))
                        }
                    }
                } catch (e: Throwable) {
                    if (cont.isActive) {
                        val safeMessage = UrlRedactor.redact(e.message ?: e.javaClass.simpleName)
                        cont.resumeWithException(IOException(safeMessage))
                    }
                    if (e is VirtualMachineError) throw e
                }
            }
        })
    }

internal suspend fun <T> Call.awaitStream(
    maxBytes: Long = MAX_M3U_STREAM_BYTES,
    consumer: (BufferedReader) -> T
): T = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation {
        runCatching { cancel() }
    }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isActive) return
            val safeMessage = UrlRedactor.redact(e.message ?: e.javaClass.simpleName)
            cont.resumeWithException(IOException(safeMessage))
        }

        override fun onResponse(call: Call, response: Response) {
            if (!cont.isActive) {
                runCatching { response.close() }
                return
            }
            try {
                response.use { res ->
                    if (!res.isSuccessful) {
                        val errBody = res.body?.let {
                            runCatching { readBoundedText(it, ERROR_BODY_MAX_BYTES) }.getOrDefault("")
                        }.orEmpty()
                        val (code, message) = extractServerError(errBody, res.code)
                        if (cont.isActive) {
                            val err = if (res.code == 401) {
                                UnauthorizedServerException(message)
                            } else {
                                ServerApiException(res.code, message, code)
                            }
                            cont.resumeWithException(err)
                        }
                        return
                    }
                    val body = res.body
                        ?: throw IOException("Stream response body is empty.")
                    val contentLength = body.contentLength()
                    if (contentLength > maxBytes) {
                        throw IOException("Stream exceeds maximum allowed size ($maxBytes bytes).")
                    }
                    val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
                    val bounded = BoundedInputStream(body.byteStream(), maxBytes)
                    val value = InputStreamReader(bounded, charset).buffered().use(consumer)
                    if (cont.isActive) {
                        cont.resume(value)
                    }
                }
            } catch (e: Throwable) {
                if (cont.isActive) {
                    val safeMessage = UrlRedactor.redact(e.message ?: e.javaClass.simpleName)
                    cont.resumeWithException(IOException(safeMessage))
                }
                if (e is VirtualMachineError) throw e
            }
        }
    })
}

private fun readBoundedText(body: ResponseBody, maxBytes: Long): String {
    val contentLength = body.contentLength()
    if (contentLength > maxBytes) {
        throw IOException("Response body exceeds maximum allowed size.")
    }
    val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var total = 0L
    body.byteStream().use { input ->
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw IOException("Response body exceeds maximum allowed size.")
            }
            out.write(buffer, 0, read)
        }
    }
    return String(out.toByteArray(), charset)
}

private class BoundedInputStream(
    input: InputStream,
    private val maxBytes: Long
) : FilterInputStream(input) {
    private var bytesRead = 0L

    override fun read(): Int {
        val value = super.read()
        if (value >= 0) {
            bytesRead++
            if (bytesRead > maxBytes) {
                throw IOException("Stream exceeds maximum allowed size ($maxBytes bytes).")
            }
        }
        return value
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val count = super.read(b, off, len)
        if (count > 0) {
            bytesRead += count
            if (bytesRead > maxBytes) {
                throw IOException("Stream exceeds maximum allowed size ($maxBytes bytes).")
            }
        }
        return count
    }
}

internal fun JsonElement?.asObjOrNull(): JsonObject? = this as? JsonObject

internal fun JsonElement?.asArrOrNull(): JsonArray? = this as? JsonArray

internal fun JsonObject.str(vararg keys: String): String {
    for (key in keys) {
        val primitive = this[key] as? JsonPrimitive ?: continue
        if (primitive is JsonNull) continue
        val content = primitive.contentOrNull
        if (!content.isNullOrEmpty()) return content
    }
    return ""
}

internal fun JsonObject.intOrNull(vararg keys: String): Int? {
    for (key in keys) {
        val primitive = this[key] as? JsonPrimitive ?: continue
        if (primitive is JsonNull) continue
        primitive.intOrNull?.let { return it }
        primitive.contentOrNull?.trim()?.toIntOrNull()?.let { return it }
        primitive.doubleOrNull?.toInt()?.let { return it }
    }
    return null
}

internal fun JsonObject.longOrNull(vararg keys: String): Long? {
    for (key in keys) {
        val primitive = this[key] as? JsonPrimitive ?: continue
        if (primitive is JsonNull) continue
        primitive.longOrNull?.let { return it }
        primitive.contentOrNull?.trim()?.toLongOrNull()?.let { return it }
        primitive.doubleOrNull?.toLong()?.let { return it }
    }
    return null
}

internal fun JsonObject.doubleOrNull(vararg keys: String): Double? {
    for (key in keys) {
        val primitive = this[key] as? JsonPrimitive ?: continue
        if (primitive is JsonNull) continue
        primitive.doubleOrNull?.let { return it }
        primitive.contentOrNull?.trim()?.toDoubleOrNull()?.let { return it }
    }
    return null
}

internal fun JsonObject.boolOrNull(vararg keys: String): Boolean? {
    for (key in keys) {
        val primitive = this[key] as? JsonPrimitive ?: continue
        if (primitive is JsonNull) continue
        primitive.booleanOrNull?.let { return it }
        when (primitive.contentOrNull?.trim()?.lowercase(Locale.US)) {
            "true", "1" -> return true
            "false", "0" -> return false
        }
    }
    return null
}

internal fun JsonObject.objOrNull(vararg keys: String): JsonObject? {
    for (key in keys) {
        val candidate = this[key] as? JsonObject ?: continue
        return candidate
    }
    return null
}

internal fun JsonObject.arrOrNull(vararg keys: String): JsonArray? {
    for (key in keys) {
        val candidate = this[key] as? JsonArray ?: continue
        return candidate
    }
    return null
}

internal fun JsonObject.firstStringFromFieldOrArray(vararg keys: String): String {
    for (key in keys) {
        when (val elem = this[key]) {
            is JsonPrimitive -> {
                if (elem !is JsonNull) {
                    val value = elem.contentOrNull
                    if (!value.isNullOrBlank()) return value
                }
            }
            is JsonArray -> {
                for (entry in elem) {
                    val value = (entry as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
                    if (!value.isNullOrBlank()) return value
                }
            }
            else -> Unit
        }
    }
    return ""
}

private val isoZonedPatterns = listOf(
    "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
    "yyyy-MM-dd'T'HH:mm:ss'Z'",
    "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
    "yyyy-MM-dd'T'HH:mm:ssXXX",
    "yyyy-MM-dd'T'HH:mm:ss.SSSZ",
    "yyyy-MM-dd'T'HH:mm:ssZ",
    "yyyy-MM-dd HH:mm:ss XXX",
    "yyyy-MM-dd HH:mm:ss Z"
)

private val naiveLocalPatterns = listOf(
    "yyyy-MM-dd HH:mm:ss",
    "yyyy-MM-dd'T'HH:mm:ss"
)

internal fun parseIsoOrDateTimeToEpochMs(raw: String): Long {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return 0L
    trimmed.toLongOrNull()?.let { numeric ->
        if (numeric <= 0L) return 0L
        return if (numeric > 10_000_000_000L) numeric else numeric * 1000L
    }
    parseWithPatterns(trimmed, isoZonedPatterns, TimeZone.getTimeZone("UTC"))?.let { return it }
    parseWithPatterns(trimmed, naiveLocalPatterns, TimeZone.getDefault())?.let { return it }
    return 0L
}

private fun parseWithPatterns(raw: String, patterns: List<String>, timeZone: TimeZone): Long? {
    for (pattern in patterns) {
        val formatter = SimpleDateFormat(pattern, Locale.US).apply {
            isLenient = false
            this.timeZone = timeZone
        }
        try {
            val parsed = formatter.parse(raw)
            if (parsed != null) return parsed.time
        } catch (_: ParseException) {
            // Try next format.
        }
    }
    return null
}

internal fun formatEpochMsIsoUtc(epochMs: Long): String {
    val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
    return formatter.format(java.util.Date(epochMs))
}

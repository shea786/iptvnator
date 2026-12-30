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
import okhttp3.Response
import java.io.IOException
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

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

internal suspend fun Call.awaitBody(): HttpResult = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation {
        runCatching { cancel() }
    }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isCancelled) return
            val safeMessage = UrlRedactor.redact(e.message ?: e.javaClass.simpleName)
            cont.resumeWithException(IOException(safeMessage))
        }

        override fun onResponse(call: Call, response: Response) {
            try {
                response.use { res ->
                    val text = res.body?.string().orEmpty()
                    cont.resume(HttpResult(res.code, res.isSuccessful, text))
                }
            } catch (e: IOException) {
                if (cont.isCancelled) return
                val safeMessage = UrlRedactor.redact(e.message ?: e.javaClass.simpleName)
                cont.resumeWithException(IOException(safeMessage))
            }
        }
    })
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

private val utcDatePatterns = listOf(
    "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
    "yyyy-MM-dd'T'HH:mm:ss'Z'",
    "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
    "yyyy-MM-dd'T'HH:mm:ssXXX",
    "yyyy-MM-dd HH:mm:ss"
)

internal fun parseIsoOrDateTimeToEpochMs(raw: String): Long {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return 0L
    trimmed.toLongOrNull()?.let { numeric ->
        return if (numeric > 10_000_000_000L) numeric else numeric * 1000L
    }
    for (pattern in utcDatePatterns) {
        val formatter = SimpleDateFormat(pattern, Locale.US).apply {
            isLenient = false
            timeZone = TimeZone.getTimeZone("UTC")
        }
        try {
            val parsed = formatter.parse(trimmed)
            if (parsed != null) return parsed.time
        } catch (_: ParseException) {
            // Try next format.
        }
    }
    return 0L
}

internal fun formatEpochMsIsoUtc(epochMs: Long): String {
    val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
    return formatter.format(java.util.Date(epochMs))
}

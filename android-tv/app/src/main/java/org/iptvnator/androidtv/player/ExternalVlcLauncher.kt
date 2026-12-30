package org.iptvnator.androidtv.player

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.net.toUri
import java.util.Locale

data class VlcIntentSpec(
    val action: String,
    val url: String,
    val mimeType: String,
    val packageName: String,
    val title: String,
    val fromStart: Boolean,
    val positionMs: Long?,
    val flags: Int
)

object ExternalVlcLauncher {
    const val VLC_PACKAGE: String = "org.videolan.vlc"
    const val VIDEO_MIME_TYPE: String = "video/*"
    const val EXTRA_TITLE: String = "title"
    const val EXTRA_FROM_START: String = "from_start"
    const val EXTRA_POSITION: String = "position"
    val ALLOWED_STREAM_SCHEMES: Set<String> = setOf("http", "https", "rtsp", "rtmp", "rtp", "udp")

    fun isAllowedStreamScheme(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed.any { it.code < 0x20 || it.code == 0x7F }) return false
        if (!trimmed.contains("://")) return false
        val scheme = trimmed.substringBefore("://")
        val rest = trimmed.substringAfter("://")
        return rest.isNotBlank() && scheme.lowercase(Locale.US) in ALLOWED_STREAM_SCHEMES
    }

    fun buildVlcIntentSpec(
        url: String,
        title: String,
        positionMs: Long = 0L,
        addNewTaskFlag: Boolean = true
    ): VlcIntentSpec = VlcIntentSpec(
        action = Intent.ACTION_VIEW,
        url = url.trim(),
        mimeType = VIDEO_MIME_TYPE,
        packageName = VLC_PACKAGE,
        title = title,
        fromStart = positionMs <= 0L,
        positionMs = positionMs.takeIf { it > 0L },
        flags = if (addNewTaskFlag) Intent.FLAG_ACTIVITY_NEW_TASK else 0
    )

    fun isVlcInstalled(context: Context): Boolean {
        val packageManager = context.packageManager
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageInfo(VLC_PACKAGE, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(VLC_PACKAGE, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    fun buildVlcIntent(
        url: String,
        title: String,
        positionMs: Long = 0L,
        addNewTaskFlag: Boolean = true
    ): Intent {
        val spec = buildVlcIntentSpec(url, title, positionMs, addNewTaskFlag)
        return Intent(spec.action).apply {
            setDataAndType(spec.url.toUri(), spec.mimeType)
            setPackage(spec.packageName)
            putExtra(EXTRA_TITLE, spec.title)
            putExtra(EXTRA_FROM_START, spec.fromStart)
            if (spec.positionMs != null) {
                putExtra(EXTRA_POSITION, spec.positionMs)
            }
            if (spec.flags != 0) {
                addFlags(spec.flags)
            }
        }
    }

    fun launch(
        context: Context,
        url: String,
        title: String,
        positionMs: Long = 0L
    ): Boolean {
        val trimmedUrl = url.trim()
        if (!isAllowedStreamScheme(trimmedUrl) || !isVlcInstalled(context)) return false
        val addNewTaskFlag = context !is Activity
        return try {
            context.startActivity(buildVlcIntent(trimmedUrl, title, positionMs, addNewTaskFlag))
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}

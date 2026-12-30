package org.iptvnator.androidtv.player

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build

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

    fun buildVlcIntentSpec(
        url: String,
        title: String,
        positionMs: Long = 0L
    ): VlcIntentSpec = VlcIntentSpec(
        action = Intent.ACTION_VIEW,
        url = url,
        mimeType = VIDEO_MIME_TYPE,
        packageName = VLC_PACKAGE,
        title = title,
        fromStart = false,
        positionMs = positionMs.takeIf { it > 0L },
        flags = Intent.FLAG_ACTIVITY_NEW_TASK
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
        positionMs: Long = 0L
    ): Intent {
        val spec = buildVlcIntentSpec(url, title, positionMs)
        return Intent(spec.action).apply {
            setDataAndType(Uri.parse(spec.url), spec.mimeType)
            setPackage(spec.packageName)
            putExtra(EXTRA_TITLE, spec.title)
            putExtra(EXTRA_FROM_START, spec.fromStart)
            if (spec.positionMs != null) {
                putExtra(EXTRA_POSITION, spec.positionMs)
            }
            addFlags(spec.flags)
        }
    }

    fun buildChooserIntent(url: String, title: String): Intent {
        val target = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(url), VIDEO_MIME_TYPE)
            putExtra(EXTRA_TITLE, title)
        }
        val chooserTitle = title.ifBlank { "Open stream with" }
        return Intent.createChooser(target, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun launch(
        context: Context,
        url: String,
        title: String,
        positionMs: Long = 0L
    ): Boolean {
        if (url.isBlank() || !isVlcInstalled(context)) return false
        return try {
            context.startActivity(buildVlcIntent(url, title, positionMs))
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}

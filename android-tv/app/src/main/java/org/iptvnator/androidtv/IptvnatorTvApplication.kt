package org.iptvnator.androidtv

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import org.iptvnator.androidtv.core.storage.AppPreferences
import org.iptvnator.androidtv.core.storage.LibraryRepository
import org.iptvnator.androidtv.core.storage.LibraryRepositoryImpl

class IptvnatorTvApplication : Application(), ImageLoaderFactory {
    val preferences: AppPreferences by lazy { AppPreferences(this) }
    val repository: LibraryRepository by lazy { LibraryRepositoryImpl(this, preferences) }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.12)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("coil_image_cache"))
                    .maxSizeBytes(64L * 1024L * 1024L)
                    .build()
            }
            .allowRgb565(true)
            .respectCacheHeaders(false)
            .okHttpClient {
                OkHttpClient.Builder()
                    .connectTimeout(6, TimeUnit.SECONDS)
                    .readTimeout(8, TimeUnit.SECONDS)
                    .build()
            }
            .build()
}

package org.iptvnator.androidtv

import android.app.Application
import org.iptvnator.androidtv.core.storage.AppPreferences
import org.iptvnator.androidtv.core.storage.LibraryRepository
import org.iptvnator.androidtv.core.storage.LibraryRepositoryImpl

class IptvnatorTvApplication : Application() {
    val preferences: AppPreferences by lazy { AppPreferences(this) }
    val repository: LibraryRepository by lazy { LibraryRepositoryImpl(this, preferences) }
}

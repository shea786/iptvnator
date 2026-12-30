package org.iptvnator.androidtv

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.iptvnator.androidtv.core.storage.LibraryRepository
import org.iptvnator.androidtv.player.ExternalVlcLauncher

class MainActivity : ComponentActivity() {
    private val repository: LibraryRepository by lazy {
        (application as IptvnatorTvApplication).repository
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        maybeConnectFromIntent(intent)
        setContent {
            IptvnatorTvApp(
                repository = repository,
                onOpenInVlc = { url, title, positionMs ->
                    ExternalVlcLauncher.launch(this, url, title, positionMs)
                },
                appVersion = BuildConfig.VERSION_NAME
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        maybeConnectFromIntent(intent)
    }

    private fun maybeConnectFromIntent(intent: Intent?) {
        if (!BuildConfig.DEBUG) return
        val serverUrl = intent?.getStringExtra(EXTRA_SERVER_URL)?.trim().orEmpty()
        if (serverUrl.isEmpty()) return
        val accessToken = intent?.getStringExtra(EXTRA_ACCESS_TOKEN)?.trim().orEmpty()
        lifecycleScope.launch {
            if (repository.currentSettings().serverUrl.isBlank()) {
                repository.connect(serverUrl, accessToken)
            }
        }
    }

    companion object {
        const val EXTRA_SERVER_URL = "server_url"
        const val EXTRA_ACCESS_TOKEN = "access_token"
    }
}

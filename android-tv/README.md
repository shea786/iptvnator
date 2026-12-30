# IPTVnator Native Android TV / Fire TV App

Native 10-foot Android TV and Amazon Fire TV Stick client built with **Kotlin**,
**Jetpack Compose for TV** (`androidx.tv:tv-material`), and **Media3 ExoPlayer**
(with external VLC fallback). It connects directly to a self-hosted IPTVnator
server (`xp`/`v1` API) so large Xtream catalogs stay fast on 1–2 GB TV sticks.

> Note: This native app lives in `android-tv/` alongside the experimental
> WebView shell (`tv-shell/`). It uses no third-party credentials or playlists.

## Features

- **Remote-first 10-foot UI:** Collapsible left Navigation Rail (`Home`,
  `Live TV`, `Movies`, `Series`, `Search`, `Favorites`, `Settings`) with clear
  focus borders and subtle focus scaling on every interactive control.
- **3-column Live TV:** Categories, paginated channel list, and a live preview
  card with short EPG (now/next) and progress bar.
- **Server-side catalog browsing:** Queries `/api/v1/playlists/:id/catalog`
  40 items at a time with category search/picker and sort chips (`Recent`,
  `Title`, `Provider order`).
- **Native playback:** Media3 ExoPlayer with memory-conscious buffering, audio
  and subtitle track selection, aspect ratio cycling (`Fit` / `Fill` / `Zoom`),
  automatic one-shot HLS <-> MPEG-TS retry for live channels, periodic resume
  checkpoints, and **Open in VLC** fallback.
- **Synced state:** Optimistic local DataStore cache paired with best-effort
  sync to server favorites, history, activity, and profiles endpoints.
- **Safe logging:** Redacts Xtream credentials from URLs and diagnostics.

## Build and test

Requires **JDK 17 or 21** and Android SDK (`compileSdk 36`, `minSdk 25` for
Fire OS 6/7/8 and Android TV 7.1+).

```sh
cd android-tv
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease
```

The release APK is written to `app/build/outputs/apk/release/app-release.apk`.
Without `ANDROID_TV_KEYSTORE_*` environment variables, it is signed with the
versioned `app/debug.keystore` so builds upgrade cleanly in place.

## Local emulator and synthetic mock server

```sh
python3 android-tv/scripts/synthetic-mock-server.py --port 14333
```

The mock server generates synthetic video/HLS loops and placeholder artwork
using `ffmpeg` and exposes the IPTVnator `/api/v1` and Xtream `player_api.php`
endpoints at `http://10.0.2.2:14333` for the Android TV emulator.

## Connect on Fire TV Stick

1. Sideload the APK with `adb install -r app-release.apk`.
2. Launch **IPTVnator TV**.
3. Enter your self-hosted IPTVnator server URL (for example
   `http://192.168.1.100:4333`) and optional access token, then select
   **Connect**.

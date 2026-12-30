# IPTVnator Native Android TV (`android-tv/`)

Native Kotlin + Jetpack Compose for TV + Media3 ExoPlayer client for Android TV
and Amazon Fire TV Stick devices. Connects to the self-hosted IPTVnator v1 API
and Xtream `player_api.php` endpoints.

## Layout

- `app/src/main/java/org/iptvnator/androidtv/core/` — models, OkHttp clients,
  URL redaction, M3U parser, DataStore preferences, and repository cache.
- `app/src/main/java/org/iptvnator/androidtv/player/` — Media3 ExoPlayer
  controller, Compose TV OSD, HLS/TS fallback, and VLC launcher.
- `app/src/main/java/org/iptvnator/androidtv/ui/` — theme, collapsible rail,
  and 10-foot D-pad screens.
- `scripts/synthetic-mock-server.py` — synthetic IPTVnator + Xtream mock server
  for emulator and automated D-pad testing.

## Rules

- Keep every screen, control, and setting reachable by D-pad alone with visible
  focus rings and no focus traps.
- Redact credentials in all URLs, logs, errors, and diagnostics.
- Use only synthetic fixtures and mock servers in tests and screenshots.
- Keep Kotlin files modular (target under 300 lines per file).

## Validation

```sh
cd android-tv
./gradlew --no-daemon :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease
```

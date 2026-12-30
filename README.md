# Alnoor Downloader

Android downloader using [yt-dlp](https://github.com/yt-dlp/yt-dlp) through
[youtubedl-android](https://github.com/yausername/youtubedl-android). Free software under GPL-3.0.

Every push to `main` builds the APKs; download them from the **Releases** page.
Download only content you have the right to save. No DRM support.

## Build

Needs JDK 17, the Android SDK (platform 34) and Gradle 8.11.1. Android 10 (API 29) or newer to run.

    gradle assembleRelease     # app/build/outputs/apk/release/
    gradle assembleDebug       # app/build/outputs/apk/debug/

In Android Studio: open this folder, let it sync, then Build > Build APK(s).

### Signing

The signing key is not part of the source. Without `signing/debug.keystore` the build is signed with the
computer's debug key, which cannot update an app installed from the Releases page. To use your own key put it at
`signing/debug.keystore` and set `ALNOOR_STORE_PASSWORD`, `ALNOOR_KEY_ALIAS` and `ALNOOR_KEY_PASSWORD`.
In GitHub Actions the same values, plus `ALNOOR_KEYSTORE_BASE64`, can be repository secrets.

## Tests

`.github/workflows/test.yml` runs the in-app tests (`app/src/androidTest`, `test/`) on Android 10 to 15 emulators.
`.github/workflows/quality.yml` runs the heavy, screen-size, random-input and timing checks.

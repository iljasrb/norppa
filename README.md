<p align="center">
  <img src="docs/logo-badge.png" alt="norppa" width="128">
</p>

<h1 align="center">norppa</h1>

<p align="center">
  A small Material 3 SoundCloud client for Android. Feed, search, likes, playlists and offline
  downloads, in a codebase small enough to read in a sitting.
</p>

## Install

Android 8 or newer (minSdk 26). There are no prebuilt releases yet — build it yourself:

```bash
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Needs JDK 17+ and the Android SDK 36.

## Caution

* **Not affiliated with SoundCloud.** norppa is an unofficial client and is not endorsed by them.
* It talks to SoundCloud's **private** `api-v2`, the same one the web player uses — not the public
  API. That is a moving target: playback and likes can break, or be rate-limited, whenever SoundCloud
  changes something. SoundCloud's Terms of Use do not cover clients like this one; you use it at your
  own risk, with your own account.
* Signing in happens on `soundcloud.com` inside a WebView, so norppa never sees your password. It
  does keep the resulting session token and cookies on the device, in unencrypted shared preferences
  (nothing a rooted-phone attacker would not already have, but worth knowing).
* No uploads, no reposts, no comment writing, no casting.

## Credits

* **resona** (https://github.com/savo-o/resona, GPL-3) — how login and api-v2 actually work, read for
  knowledge only; no code copied.
* **soundcloud/api**, its OpenAPI spec and rate-limit docs — endpoint behaviour and the quotas the app
  tries to stay inside.
* **yt-dlp's** SoundCloud extractor — stream resolution details.
* **InnerTune** and **Metrolist** — the UI idiom: dense rows, one mini player, one theme.
* Built with Jetpack Compose, Material 3, Media3, Room, Hilt and Coil.
* Logo: the seal face, by [@iljasrb](https://github.com/iljasrb).

MIT licence — see [LICENSE](LICENSE).

<p align="center">
  <img src="docs/logo-badge.png" alt="norppa" width="128">
</p>

<h1 align="center">norppa</h1>

<p align="center">
  A small Material 3 SoundCloud client for Android. Feed, search, likes, playlists and offline
  downloads, in a codebase small enough to read in a sitting.
</p>

## Releases

APKs are on the [releases page](https://github.com/iljasrb/norppa/releases) — Android 8 or newer
(minSdk 26). Every build is signed with the same key, so a newer one installs over the old with your
login and downloads intact. Pushing a tag publishes one:

```bash
git tag v0.0.2 && git push origin v0.0.2
```

The tag becomes the version name. Building by hand needs JDK 17 and the Android SDK 36:
`./gradlew :app:assembleDebug`.

## Caution

Unofficial and not affiliated with SoundCloud. It talks to their **private** `api-v2`, not the public
API, so playback can break or be throttled at any time — and SoundCloud's Terms of Use don't cover
apps like this. Your account, your risk. No uploads, reposts, comment writing or casting.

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

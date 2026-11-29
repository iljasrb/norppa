# norppa

A small, Material 3 SoundCloud client for Android. Browse your feed, like tracks, play playlists,
read comments, follow artists, and keep tracks offline — in a codebase small enough to read in a
sitting.

```
app/src/main/java/app/norppa
├── data/
│   ├── local/      Room: liked + recently played track cache
│   ├── model/      api-v2 models (only the fields norppa actually uses)
│   ├── remote/     Retrofit api-v2 client, client_id scraper, session, WebView bridge
│   └── repo/       MusicRepository (reads) · LibraryRepository (writes)
├── playback/       Media3 session, queue resolution, offline downloads
├── ui/             theme · components · screens · AppRoot
└── di/             Hilt modules
```

## How it talks to SoundCloud

SoundCloud has no usable public API for a client like this, so norppa speaks the same private
`api-v2` the soundcloud.com web player speaks. Three pieces make that work:

**1. `client_id`** — every request needs one and there is no signup. `ClientIdProvider` reads the one
the website ships: first out of the `apiClient` blob in the homepage's `window.__sc_hydration`, then
(if that ever disappears) out of the web player's JS bundles. It is cached and re-scraped when
SoundCloud rotates it (we notice through a 401/403). No id is ever hardcoded — they expire and
hardcoded ones break.

**2. Login** — a WebView opens `soundcloud.com/signin`. You sign in there, with whatever method you
normally use: password, Google, Apple, Facebook, 2FA. norppa never sees any of it. The provider
buttons hand off through `window.open()`, so the sign-in screen keeps a second WebView for it and
dismisses it on the back gesture; without that window the site has nowhere to draw and the screen
sits blank. Once the page has a session we lift two things out of it:

* the `OAuth <token>` the page's own api-v2 calls carry (or the `oauth_token` cookie),
* the session cookies, which the write path needs.

**3. Writes** — likes, playlist edits and follows are refused by SoundCloud's edge protection
(DataDome) when they arrive from a plain HTTP client, even with browser-shaped headers, because it
fingerprints the TLS stack. The same request is allowed from a real browser context, so `WebBridge`
runs them as `fetch()` inside a parked 1×1 WebView that shares the login cookies. Retrofit is the
fallback. Reads are always plain HTTP.

**Playback** — a track carries `media.transcodings`; each one is exchanged for a signed CDN URL
(`?track_authorization=…`). Progressive MP3 is almost extinct on SoundCloud now, so HLS/AAC is what
actually plays, with progressive preferred when a track still has it. Tracks gated behind Go+ come
back as `policy: "SNIP"` (30-second preview) or DRM-encrypted transcodings; those are reported as
unplayable instead of being retried forever.

## The home feed

Home is SoundCloud's own feed, not a set of shelves invented here. The page is one call —
`GET /mixed-selections?limit=20&offset=0&linked_partitioning=1` — which returns "selections", each
with its items inline. Signed in, the eleven it returns are *More of what you like*, *Recently
Played*, *Made for you* (Daily Drops, Weekly Wave), *Mixed for <you>* (Your Mix 1…10), *Albums for
you*, *New crew, suggested for you*, *Liked By* (`<user>'s Picks`), *Discover with Stations*,
*Curated by SoundCloud*, *Trending by genre* and *Artists to watch out for*.

norppa keeps eight of them (drops the two editorial-by-genre shelves and *Buzzing*) and renders each
as a card shelf: playlists get square covers, people get round avatars. Signed out, the same endpoint
serves four public selections — Curated by SoundCloud, Trending by genre, Artists to watch out for
and Winter Essentials — and guests see exactly those.

Two quirks the feed forces on you:

* Items are a mix of ordinary playlists (numeric id) and generated ones — "Your Mix 1", "Daily
  Drops", "EQUAL2's Picks", artist stations — which only exist as urns like
  `soundcloud:system-playlists:your-moods:<user>:1`. Those load from `GET /system-playlists/{urn}`
  and their `tracks` come back as bare ids, so the real tracks are then fetched from `GET /tracks?ids=`.
* `Recently played` comes from SoundCloud by default; the setting **Recently played from this device**
  swaps in the local play history, which also works offline and signed out.

The site rotates `oauth_token` every time it loads, which quietly invalidates whatever token was
captured at login. The write bridge reloads `soundcloud.com/discover`, so it re-reads `oauth_token`
from the cookie jar after each load and keeps the stored session in step — without that, every
authenticated call starts answering 401 a few minutes after signing in.

## The queue

What plays next is SoundCloud's decision, not the shelf you happened to tap. Their recommender is
`GET /tracks/{id}/related`, whose response names the model it came from (`query_urn:
soundcloud:similarsounds:<hash>`, `variant: pw2v`) and pages with `next_href`. The old station calls
(`/stations/soundcloud:system:track:{id}/next`) are 404 now, so this is the live algorithm surface.

norppa follows it, with two switches in **Settings** (gear on Home):

* **Taps start a station** (on by default) — a track tapped in a shelf, in search results or in the
  feed queues only that track plus what the recommender puts after it. Turn it off and the whole
  visible list is queued in its own order, which is what the app used to do.
* **Keep playing after a playlist** (off by default) — when a playlist, a mix or the liked list runs
  out, playback continues with similar sounds of the last track instead of stopping.

"Discover with Stations" cards on Home are stations, not track lists: tapping one plays the station's
own tracks and then keeps extending, the way the official app behaves.

Playlists, mixes, the liked list and artist pages always queue as themselves; only ad-hoc lists can
turn into a station. Eight tracks ahead of the one playing is all that is resolved and queued at first
— the rest of the list follows as playback reaches the end of the window, and the queue sheet grows
with it. Resolving a whole list up front is what the rate limits below are about. A station keeps extending itself as it reaches its last track, so it does not
run dry. One wrinkle: SoundCloud answers a lot of monetised seeds with nothing but Widevine-locked
tracks, which norppa refuses to play — so the station builder pages past them (up to three pages)
instead of handing you a one-song "station".

## The library

The Library tab is a hub, not a list: your account, then one card per collection — Liked tracks,
Playlists, Downloads — each of which opens its own page. The hub itself loads no tracks. It reads the
like count straight out of Room (which the sync already keeps newest-first) and asks api-v2 for the
playlist list, so opening the tab costs one request instead of a full like-list download. User
playlists rarely have a cover of their own, so the card borrows the first tracks' artwork; the four
covers are drawn as a 2×2 tile.

Liked tracks lives at its own route with the sort menu (newest, oldest, title, artist) and Play all;
playlists open the existing playlist screen. Both keep the tab bar, and both scroll clear of it and the
mini player through `LocalBottomInset`.

## Navigation

The player is an overlay, not a destination, and the collection pages (playlist, artist, liked tracks,
playlists, downloads, settings) are pushed onto the same `NavHost` that holds the four tabs, so the tab
bar never blinks out. Pages push with a 1/8-width slide and a cross-fade over 220 ms, and
`android:enableOnBackInvokedCallback` hands the predictive back gesture to those same transitions: a
pop follows your finger and settles when you let go, instead of snapping at the end of the gesture.

## Search

One query fans out to the three private search endpoints (tracks, users, playlists) after a 320 ms
debounce; the tabs are just views onto that one result set, so switching tabs costs no request. The
last twelve queries live in `SearchHistoryStore` (one SharedPreferences key, newest first, duplicates
moved rather than repeated): pressing search on the keyboard or tapping a history row records a query,
the X removes one, and Clear all empties the list. History is what the page shows before you type.

## Rate limits

SoundCloud counts every api-v2 call against the `client_id` it is made with, so norppa is spending the
web player's budget, not one of its own. The published numbers (see `soundcloud/api` and the Rate
Limits page) are per registered application:

| Area | Window | Limit |
| --- | --- | --- |
| Everything (`api.soundcloud.com`) | 1 minute | ~100 requests |
| Playback — `GET /tracks/:id/stream(s)` | 24 hours | 1,500 requests |
| Search | 1 hour | 3,000 requests |
| Likes (reading your like list included) | 24 hours | 500 requests |
| Downloads | 1 minute | 10 requests |

A 429 carries `X-Ratelimit-Limit`, `X-Ratelimit-Remaining`, `X-Ratelimit-Reset` (epoch seconds) and
sometimes `Retry-After`. When they are there the app reads them; api-v2 does not currently send them,
so Settings also shows what the app can measure itself — lookups this session and how many the cache
answered. What keeps the count down:

* only a window of eight tracks is resolved per play (see **The queue**), three at a time;
* a signed stream URL is cached for twenty minutes in memory *and in Room* (`stream_cache`, migration
  `1 → 2`), so a replay, a re-queue, or the same window after a restart costs nothing. Two callers
  wanting the same track share one in-flight fetch;
* the transcoding order is learned: the preset that actually resolved is tried first next time, the
  one that 404s moves down. SoundCloud ships four candidates per track, so this is the difference
  between one request and two per track;
* stream lookups go out **anonymously**: they are a public read, and a site-rotated OAuth token would
  otherwise cost a 401 plus a retry for every track. A private or Go+ track still gets its retry with
  the session it needs;
* the first 429 stops that track's other transcodings instead of multiplying the mistake, and arms a
  cool-down read from `Retry-After` / `X-Ratelimit-Reset` (capped at an hour). While it runs,
  `resolveStream` returns without a request and playback says so instead of failing silently;
* the like list is pulled at most once per half hour (up to five pages each time, against a 500/day
  budget), and a fresh sign-in forces one.

## Artwork

api-v2 always returns covers as `…-large.jpg`, which is **100×100**. The same asset is published at
several fixed suffixes, so `ArtworkUrls` picks the smallest one that still covers the pixels a layout
actually needs: 48dp rows get `-t200x200`, 148dp cards `-t500x500`, the full-screen player
`-t1080x1080`. Measured over 35 distinct covers, `-t500x500` and `-t1080x1080` resolve 35/35 while
`-original` (barely bigger) 404s for 6 of them, so it is not used.

## Offline

Downloads fill the same Media3 disk cache playback reads from, so a downloaded track plays with no
network and there is no second offline code path to keep in sync. `SimpleCache` + `DownloadManager` +
a `DownloadService`, nothing bespoke.

## Build

```bash
./gradlew :app:assembleDebug      # debug APK in app/build/outputs/apk/debug
./gradlew :app:installDebug       # needs a device
```

Requires JDK 17+ and Android SDK 36. Toolchain: AGP 8.13.2, Kotlin 2.0.21, Compose BOM 2024.12.01,
Media3 1.5.0, Room 2.6.1, Hilt 2.52 — deliberately boring versions that are known to build together.

## Status

Verified on an Android 15 emulator (API 35): the app launches, loads live api-v2 charts and genre
shelves, plays HLS streams through Media3 (session state → PLAYING, position advancing), records
recently played, searches tracks/artists/playlists, and builds in both debug and release (R8 keeps
the `kotlinx.serialization` serialisers).

Refusing to substitute a track is also verified: SoundCloud serves some tracks only as
`cbc-encrypted-hls` (Widevine). Tapping one now shows "…is DRM-protected on SoundCloud — it can't be
streamed" instead of silently starting the next playable track in the queue (which is what an earlier
build did, via a `coerceAtLeast(0)` index fallback).

Downloads are verified too: the player's download button shows live progress (observed 0 → 16 → 37 → 64
on a 2 h 14 m mix), the request carries the track JSON so the downloads screen shows title, artist and
duration instead of an id, and older requests without that blob fall back to the local track cache.

Sign-in itself is verified as far as it can be without an account: the SoundCloud form loads, "Continue
with Google" opens Google's real account page in the popup (it answers "Couldn't find this account"
for a bogus address, so the flow is live rather than blocked), back closes the popup and returns to
the form, and with the network down the screen shows `net::ERR_INTERNET_DISCONNECTED` and a Retry
button instead of a blank page. Google refuses embedded WebViews it recognises, so the login WebView
drops the `wv` marker from its user agent — that is why Google renders at all, and it is the piece
most likely to break if Google tightens the check.

**Not verified:** the signed-in half of the app — login capture, likes, playlists, follows, comments
and the download service — because that needs a real SoundCloud account. The code paths are written
against the endpoints resona and the web player use, but they are unexercised. The write bridge
(`WebBridge`) is also the component most likely to need adjusting: SoundCloud's bot protection is the
one thing you cannot test without an account.

## What it does not do

* No uploads, no reposts, no comment writing, no Chromecast, no casting.
* No lyrics (there is no SoundCloud lyrics API; every client that shows them is guessing).
* No Android Auto / Wear browse tree (`MediaSessionService`, not `MediaLibraryService`).
* Everything that touches api-v2 can break the day SoundCloud changes it. The `client_id` scraper and
  the write bridge are the two fragile spots, and both are isolated in `data/remote/`.

## Reference

API behaviour and login flow were reconstructed from
[resona](https://github.com/savo-o/resona) (GPL-3, read for knowledge only — no code copied),
SoundCloud's own [api](https://github.com/soundcloud/api) tracker, its OpenAPI spec and
[rate-limit page](https://developers.soundcloud.com/docs/api/rate-limits),
yt-dlp's SoundCloud extractor (Unlicense), and live inspection of api-v2 on 2026-11-29.
UI patterns follow InnerTune (GPL-3, patterns only) and Metrolist: 64dp rows, 48dp artwork, one mini
player, one theme, `LocalPlayerAwareWindowInsets`-style bottom insets.

Licence: MIT.

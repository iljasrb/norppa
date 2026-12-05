<p align="center">
  <img src="docs/logo-badge.png" alt="norppa" width="128">
</p>

<h1 align="center">norppa</h1>

<p align="center">
  <img src="home/screenshots/home.png" alt="Home feed" width="30%">
  <img src="home/screenshots/player.png" alt="Player" width="30%">
  <img src="home/screenshots/details.png" alt="Track details" width="30%">
</p>

<p align="center">
  A small Material 3 SoundCloud client for Android. Feed, search, likes, reposts, profiles, playlists
  and offline downloads. This is seriously a fucking beta, you can get your precious account banned!
</p>

<p align="center">
  <a href="https://github.com/iljasrb/norppa/releases">Download</a> · Android 8+
</p>

## Caution

Unofficial, not affiliated with SoundCloud. Using it may not comply with SoundCloud's Terms of Use —
your risk.

## Smart scrobbling

When on, norppa uses a parsing algorithm to extract and style the track and artist info
properly. Tracks on SoundCloud usually have bad to none track name formatting — this was
made to help with that.

The algorithm uses parsing and weights to determine the correct title and artist(s) format,
and sends advanced data fields to supported services like ListenBrainz.

What leaves follows the metadata rules the services themselves publish (Apple's style guide, Spotify's
formatting guidelines): one spelling per act, collaborators joined with `&`, plain punctuation instead of
curly quotes and em dashes, and no "OUT NOW" or download link left in a field. An artist the catalogue
spells differently from the account — `GoldenEggs` for an account called `Golden Eggs` — is written the
catalogue's way, and remembered, so the same act does not end up as two artist pages with half the plays
each.

Benchmarked offline on 138k real upload titles, the hit rate is about 98% — no user data is
used to train the model, though an opt-in for that may come in the future.

Anything the parser is unsure about is checked against MusicBrainz: whether the artist is a real
one, whether the two halves of a dash title were swapped by accident, and — when the catalogue holds
the exact recording — how it spells both of them. A confirmed recording and its artists travel to
ListenBrainz as MBIDs, so the play lands on the right thing instead of a parsed string. Requests are
spaced to the API's one-per-second limit and answers are cached, so a track is looked up once.

The feature is experimental, but I still strongly recommend enabling it.

## Credits

resona, **soundcloud/api** and yt-dlp — how login, api-v2 and streams behave. InnerTune and Metrolist
— the UI idiom. Built with Compose, Material 3, Media3, Room, Hilt and Coil. Logo by
[@iljasrb](https://github.com/iljasrb).

MIT — see [LICENSE](LICENSE).

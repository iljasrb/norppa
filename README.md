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
  A small Material 3 client for SoundCloud on Android. It gives you a feed, search, likes, reposts,
  profiles, playlists and offline downloads.
</p>

<p align="center">
  <a href="https://github.com/iljasrb/norppa/releases">Download</a> · Android 8+
</p>

## Caution

This app is unofficial and it is not affiliated with SoundCloud. It uses the private `api-v2` of
SoundCloud. That use is against the SoundCloud Terms of Use. You use your own account at your own risk.

## Smart scrobbling

Smart scrobbling uses a parsing algorithm. The algorithm extracts the track information and the artist
information, and it writes both in the correct style. Track names on SoundCloud usually have bad
formatting, or no formatting at all. The algorithm repairs that formatting.

The algorithm uses parsing and weights to find the correct title and the correct artist. It sends the
advanced data fields to services that accept them, such as ListenBrainz.

The offline parser matches artist and title on 98.2% of held-out MusicBrainz titles and 21.5% of
479 catalogue-verified SoundCloud uploads, mostly remixes and edits. The two numbers measure
different things: the MusicBrainz set is synthesised from catalogue rows in a few title templates,
while the 479 uploads are real SoundCloud titles verified against Deezer and MusicBrainz — the
second number is the one that reflects production reality. norppa does not use user data
to train the model. An opt-in for training may come in the future.

The feature is on by default and it uses the MusicBrainz API. You can turn it off in the scrobbling
settings. A scrobble that cannot be sent is saved and sent later, and the scrobble history shows what
each service answered.

## Credits

resona, **soundcloud/api** and yt-dlp — how login, api-v2 and streams behave. InnerTune and Metrolist
— the UI design approach. Built with Compose, Material 3, Media3, Room, Hilt and Coil. Logo by
[@iljasrb](https://github.com/iljasrb).

MIT — see [LICENSE](LICENSE).

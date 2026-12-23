# Third-party licences and data provenance

Norppa's own code is MIT (see `LICENSE`). Smart scrobbling takes its version taxonomy from another
specification and its artist vocabulary from a public catalogue dump. Both sources are credited here
and in the source where the work is used.

## trackparse specification — version taxonomy

`app/src/main/java/app/norppa/data/scrobble/parse/VersionLexicon.kt` follows the trackparse
specification for everything it knows about version types: the 27 types, their head words, their
modifier words, the joiners between makers, and the kinds of text that are junk rather than a credit.

- Project: trackparse, `github.com/4matic/trackparse`
- Specification version: v0.8.3
- Licence: MIT
- Copyright © 2026 Maksim Maksimov

The taxonomy was re-expressed in Kotlin; it was not vendored. `VersionLexicon.kt` holds the type
names, heads and canonical spellings as data. The reader around it is Norppa's own. No trackparse
source file is copied into this repository. The fixtures in
`app/src/test/java/app/norppa/data/scrobble/parse/` are hand-written cases in the shape of that
specification. They are not its test data.

MIT, as it applies to the specification this work derives from:

```
Permission is hereby granted, free of charge, to any person obtaining a copy of this software and
associated documentation files (the "Software"), to deal in the Software without restriction,
including without limitation the rights to use, copy, modify, merge, publish, distribute,
sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all copies or
substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT
NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM,
DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT
OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
```

## MusicBrainz — artist vocabulary, song words and the accuracy measurement

The shipped model's artist names are mined from the MusicBrainz canonical data dump. The labels that
`tools/scrobble-dataset/mb_versions.py` writes are recordings taken from the same dump.

- Data: MusicBrainz canonical data dumps, `data.metabrainz.org/pub/musicbrainz/data/fullexport/`
- Licence: CC0 1.0 Universal (public domain dedication) — <https://creativecommons.org/publicdomain/zero/1.0/>
- Project: MusicBrainz, a MetaBrainz project — <https://musicbrainz.org>

CC0 asks for no attribution. The attribution is given because the vocabulary in
`app/src/main/assets/scrobble_model.json` is derived from that data. Runtime lookups go to the public
MusicBrainz web service under its own terms. Norppa identifies itself with a versioned user agent and
a contact URL. It spaces its requests to at most one per second, honours `Retry-After`, and asks at
most ten questions for a track it has never seen. It asks once, because the answer is cached.

## SoundCloud — the corpus the model is mined from

`tools/scrobble-corpus/fetch.py` collects public charts, public search results and public artist pages
anonymously. It collects six fields per track, and nothing about any account or listener. The corpus
is not redistributed. It is fetched on the machine doing the mining. Only its reduced form (artist
names, account habits, promo phrases) reaches `scrobble_model.json`.

## Drag to reorder — sh.calvin.reorderable

The player's queue is reordered with `sh.calvin.reorderable:reorderable` 3.1.0, the Compose library for
reordering lazy lists. Its gesture handling, its scroll at the edges of the list and its placement
animation are used as they come: `QueuePane` owns the queue, the library owns the drag.

- Project: Reorderable, `github.com/Calvin-LL/Reorderable`
- Licence: Apache License 2.0
- Copyright © 2023 Calvin Liang

## Anything else

No other third-party code, data or model ships in smart scrobbling. The labeller in
`tools/scrobble-labeller/` is not in the APK and is not required to build it.

## Lyrics

Looked up while playing and kept on the device; none are shipped.

- LRCLIB, <https://lrclib.net>: lines with times. Sent the artist and title.
- Better Lyrics, <https://betterlyrics.org>: words with times, asked first unless switched off. Sent the artist,
  title, album and length. Only songs it already holds are open without a key, so a 401 is a miss.
  Its rules for other apps are at <https://docs.betterlyrics.org>.

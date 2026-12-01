# The shipped scrobble model

`app/src/main/assets/scrobble_model.json` is what smart scrobbling knows before it has seen a single
track: the artist names it recognises, the accounts whose naming habits it learned, the promo phrases
it strips. 38 KB, five tables, no code.

Nothing about the person using the app is in it. The corpus is fetched anonymously — public charts,
public search results, public artist pages — and reduced to six fields per track
(title, uploader, publisher artist, album, genre, id). Likes, playlists and history are never read.

## Rebuilding it

```sh
cd tools/scrobble-corpus
python3 fetch.py corpus.json                        # ~30k public tracks, a few minutes
cd ../..
SCROBBLE_CORPUS=tools/scrobble-corpus/corpus.json \
    ./gradlew :app:testDebugUnitTest --tests 'app.norppa.data.scrobble.ScrobbleModelMiner'
```

The miner is a unit test because that is the only place in this project where app code can run over a
file and write one: it calls `ScrobbleRules` itself, so the artifact can never drift from the rules
that read it. It skips itself when `SCROBBLE_CORPUS` is unset, so CI stays offline.

## What lands in it

| table | entries | learned from |
|---|---|---|
| `artists` | 365 | publisher credits, kept only when **two different accounts** use the name |
| `uploaders` | 896 | accounts whose released tracks agree on one artist (≥2 tracks, ≥80%) |
| `dash` | 141 | accounts whose dash prefixes name the artist (≥2, ≥80%) |
| `noise` | 205 | bracket text that recurs and never appears in a publisher artist or album |
| `decorations` | 122 | words in account names that never appear in an artist name |

The two-account rule for `artists` is the whole reason the vocabulary is small: names carried by a
single account are what make the rules read a genre word ("Slowed", "Euphoric", "Drift Phonk") as an
artist. Pruning them costs no precision and buys coverage.

## Measured on public data

30,006 tracks, 13,680 uploaders, 19,510 with a publisher credit. Split by uploader — 2,931 held-out
tracks from 1,368 accounts the model has never seen — and scored only on labels that do not name the
remixer in the title (the convention wants the original artist there):

| | covered | precision vs publisher labels |
|---|---|---|
| no model at all | 2,113 / 2,931 (72.1%) | 712 / 753 = 94.6% |
| with the mined model | 2,156 / 2,931 (73.6%) | 714 / 753 = 94.8% |

On the phone the app adds per-account habits from mixes and stations it sees, and never touches the
vocabulary: what you listen to cannot change which names are recognised.

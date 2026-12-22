# The shipped scrobble model

`app/src/main/assets/scrobble_model.json` is what smart scrobbling knows before it has seen a single
track: the artist names it recognises, and the words an account adds to its own name. No code, and
nothing it does not read: a table that no longer decides a reading is deleted, not shipped.

Nothing about the person using the app is in it. The corpus is fetched anonymously — public charts,
public search results, public artist pages — and reduced to a few fields per track
(title, uploader, release info, genre, length, id). Likes, playlists and history are never read.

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
| `artists` | ~49k | publisher credits from the corpus, plus the MusicBrainz dump, kept only when **two different accounts** use the name |
| `decorations` | 113 | words in account names that never appear in an artist name |
| `weights` | 0 or 20 | a fitted orientation table, when one ships |

The two-account rule is what keeps a genre word ("Slowed", "Euphoric", "Drift Phonk") out of the
vocabulary. It is not enough on its own: the list is 690 KB raw and about 270 KB inside the APK, which
is the largest single thing in the app. Trimming it means re-running the miner with a higher bar, which
needs the corpus — `fetch.py` rebuilds it in a few minutes.

## Measuring the reading

```sh
python3 label.py corpus.json gold.jsonl             # asks Deezer what it files under each ISRC
SCROBBLE_GOLD=gold.jsonl SCROBBLE_MISSES=misses.tsv \
    ./gradlew :app:testDebugUnitTest --tests '*CatalogueLabelsEvalTest'
```

It prints the share of uploads whose act and title are both what the catalogue has, and writes the
misses of the `dev` half to read. Work on that half only; the `test` half is what to believe.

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

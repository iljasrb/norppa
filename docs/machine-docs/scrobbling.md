# Smart scrobbling

`RecordingResolver` shares artist and title decisions across the player, lyrics and submissions.
SoundCloud lists retain the original upload. `TrackNormalizer` applies corrections, parsing and
catalogue evidence. `Scrobbler` counts listening time and `ScrobbleOutbox` delivers submissions.

## Measurement

The harness is `app/src/test/.../parse/ScrobbleEvalTest.kt`. The code skips both halves unless the corpora
are on disk, so CI stays offline:

```
SCROBBLE_LABELS=/path/labels/mb_version.jsonl \
SCROBBLE_REPORT=/tmp/scrobble-eval.txt \
SCROBBLE_FAILURES=/tmp/failures.jsonl \
    ./gradlew :app:testDebugUnitTest --tests '*ScrobbleEvalTest'
```

The label format is one JSON object per row. `input` is the upload as SoundCloud shows it: title, uploader,
publisher artist, album and genre. `gold` is the scrobble that the row should produce. `split` is `train`
or `test`. `tools/scrobble-dataset/mb_versions.py` writes the rows that come from MusicBrainz. The
SoundCloud corpus supplies the rest. The gold rules are the contract that the parser is measured against:

- several acts joined with `" & "`. A featured act sits in the artist field as `Artist feat. X` only when
  the upload title typed `feat.` in the plain text of the credit. A bracket that only names a guest stays
  in the title;
- a version credit stays in the title as `(A & B Remix)`, with one canonical type word;
- a remix, edit or rework of a released track belongs to the original act. A bootleg, mashup, flip or
  unofficial edit belongs to the version maker. A chain of versions belongs to the maker of the last
  stage;
- promo noise, platform decorations, track numbers and quality tags are not part of the title.

Harness knobs:

- `SCROBBLE_LABEL_LIMIT` caps the rows explicitly. Without it, the code streams the whole file.
- `SCROBBLE_REPORT` is the accuracy report. `SCROBBLE_FAILURES` is every wrong row with the evidence that
  produced it, and every parser fix aims at it.
- `SCROBBLE_WEIGHTS_IN` scores a fitted table on the same held-out rows as the shipped one.

On the full held-out split of `mb_version.jsonl` (138 605 rows), the shipped parser measures artist field
exact 98.6 %, credit as a set 98.6 %, title exact 99.3 % and both exact 98.2 %. The same rows with smart
scrobbling off give 50.4 % artist and 3.1 % both. That difference is the worth of the feature. The runs are
in `measurements/`. `eval-v6.txt` and `eval-v5.txt` are earlier parser runs.
`silver-v6.txt` is the same parser on the verified uploads. `eval-v4-fixes.txt` is the parser before the
upload metadata rules were read as rules. `eval-v4-final.txt` is the parser before the
read-it-as-typed fixes. `eval-v4-fitted.txt` uses the fitted weight table on the older parser. `eval-v1…v3`
are older passes.

The offline parser scores 63.5% exact artist and 21.3% exact artist and title on the 479
catalogue-verified SoundCloud uploads in `silver_sc.jsonl`. With the same album and genre
inputs, the earlier parser scores 60.5% and 21.1%. These figures cover the parser on a subset
selected mostly for edits and remixes. Catalogue lookups are tested separately against scripted
responses.

## What the reading costs

The parser is the only CPU-bound work that the app does for each track, and the app asks it about a title
for each card. The code therefore measures it and does not assume it.
`app/src/test/.../parse/ParseThroughputTest.kt` reads a deterministic corpus of 32 400 titles built from
the shapes that uploads have, and reports the best of five passes:

```
./gradlew :app:testDebugUnitTest --tests '*ParseThroughputTest' -i
```

| stage | before | after |
|---|---|---|
| `TitleParser.parse`, whole title | 202 µs | 51 µs |
| `TitleParser.analyse`, every hypothesis scored | 103 µs | 31 µs |
| `VersionReader.read` | 84 µs | 14 µs |
| `Text.fold` | 5.8 µs | 0.9 µs |
| `Text.tidy` | 2.6 µs | 1.7 µs |
| `SpanScanner.scan` | 2.1 µs | 2.3 µs |

The three stages that moved were the three that were quadratic or that used many regexes:

- `Text.fold` was four regex passes, an NFD normalise and a split for each call, and every hypothesis
  scores with this function. It is now one pass over the code points over an ASCII table. It skips the
  normalise and the lowercase when the name is ASCII, and nearly every name is ASCII.
  `FoldEquivalenceTest` keeps the old pipeline as the definition. It asserts that the new pipeline agrees
  on every BMP code point, alone and inside a word, and on the shipped vocabulary and 20 000 random
  strings.
- `VersionReader` asked each of the ~200 spellings of the lexicon in turn whether the bracket held it: two
  hundred scans of thirty characters for each bracket. `parse/PhraseIndex.kt` is an automaton over the same
  spellings, so one scan finds them all. `PhraseIndexTest` pins it to the scan that it replaced, offset for
  offset, including the overlapping matches and the case folding.
- the code recompiled `Text.collapse` and the two empty-bracket regexes in `TitleParser` for each call. The
  collapse is a scan now, and the regexes are companions.

`SpanScanner` did not move, and that is the useful part of the table. It is a single pass already, and the
remaining time is spread over a dozen small regexes in the span rules and the naming rules, and is not
concentrated anywhere. The corpus is the same for every row. The numbers belong to the test JVM and not to
a phone. An ART build is the same order of magnitude, and this document does not measure it.

## What is still wrong

The remaining artist-field errors are not orientation errors, because orientation is near saturation. They
are ownership errors and rendering errors. On the full split, the buckets and their sizes are: "took the
account" 1 200, "lost a credit" 518, "version spelled differently" 513, "picked the wrong side" 292,
"refused the account" 177, "took the publisher" 37.

Some cases cannot be fixed locally, and in those the act is not in the title at all. A cleared remix of
another act's record uploads as `Troy (John Creamer & Stephane K Remix)`, and only the catalogue can say
whose record it is. The known heuristic edges are: the vocabulary (`Vienna` and `Respect` exist as acts, so
a title side that happens to be one of them looks like a known name); the version canonicalisation, which
rewrites some spellings that the release keeps; the listening-time sampling window, which drops listening time when the
player delivers position updates late; and the weights themselves. The weights were hand-set against the
buckets above, and they are the one part of the parser that no real-upload corpus has ever been fitted on.

The app does not ship these items: the ML labeller in `tools/scrobble-labeller/` (its bar is in its
`TRAINING.md`), per-account training on user data, and the music state in the timeline rail, which does not
yet show where the audio disagreed with the parse. The app sends waiting scrobbles only while its process
is alive. A play that waits goes out at the next start of the app, not from the background.

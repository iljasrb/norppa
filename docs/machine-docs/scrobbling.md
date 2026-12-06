# Smart scrobbling

How an upload title becomes a scrobble, which rules the code enforces, and how the result is measured.
This describes the code as it stands; git history holds how it got here.

## The pipeline

An upload is read in four stages. The first three are pure Kotlin with no Android types and no clock, so
the same code runs on the phone, in a unit test and in the corpus miner; the fourth is the only one that
touches the network.

1. `parse/SpanScanner.kt` cuts the title into spans — bare text, groups (parens, brackets, CJK, quotes,
   stars) and separators (dash, pipe, slash) — without interpreting any of them.
2. `parse/VersionReader.kt` + `parse/VersionLexicon.kt` decide which groups are version credits, what
   type they are, who they name, and which are junk.
3. `parse/TitleParser.kt` forms every plausible reading of the title (each side as the act, the dash
   flipped, no act at all), scores them, picks the winner, decides ownership, and renders the artist
   and title.
4. `MusicBrainzDialogue.kt` may correct the reading against the public catalogue, inside a fixed
   request and time budget.

Before the catalogue is asked, `TrackNormalizer` writes over the reading whatever the *spelling memory*
already knows about the act (`canonical_artist` in Room). What leaves is then put through `Naming.kt`,
which is the only stage that cares how an artist or a title is written rather than what it says: one
way of joining collaborations, plain punctuation, no advertising. Both stages are described below.

`Scrobbler.kt` turns playback into scrobbles; `AudioscrobblerClient.kt`, `ListenBrainzClient.kt` and
`MusicBrainzClient.kt` are the wire; `TrackNormalizer.kt` holds the lookup cache, the spelling memory
and the per-account model the parser reads; `Naming.kt` is the last pass over the finished strings.

## Reading rules

Separators:

- only a spaced `" - "` is an artist/title dash; `"Maker- Song"` and `"Maker(DJ)"` stay whole;
- `–`, `—` and `|` separate whether spaced or not;
- `·` and `•` separate only when spaced — unspaced they are part of the word (`Ad·ver·sary`, `P·A·L`);
- `" / "` separates only when spaced, and doubles as a credit-list joiner, so a medley keeps the
  separator it was typed with (`Dissident / Why Go / Deep`);
- `and` is never a credit separator: it is how acts spell themselves (`Florence and the Machine`).

Spacing and punctuation:

- a piece is joined back with the spacing that was typed; the scanner carries it per span, and no
  heuristic invents spaces, so `B(if)tek`, `(həd) p.e.` and `「A」~「B」` survive;
- a piece mid-title keeps its punctuation; only the finished title is tidied at its own edges.

Groups:

- a group that names a version is a version before anything calls it junk, whatever promo word it
  also carries (`(Exclusive Remix)`, `(Promo Only clean Edit)`);
- a group that merely names a guest stays in the title (`Cardigan (feat. Lil Durk)`), while a `feat.`
  marker typed in the act side's own plain text moves the guest into the artist field
  (`Noisia ft. Foreign Beggars - Song` → `Noisia feat. Foreign Beggars`);
- a group of two or three digits, a quality tag or a chord is junk track metadata (`[01]`, `(320)`,
  `[Am]`); a year, a part number, an episode id or a single letter is part of the title
  (`(1861)`, `(Take 3)`, `[ASOT 593]`, `Mutate(d)`);
- emoji are the pictograph planes plus the BMP marks that are never typography; `★ ☆ ♡ ♪ ✷` and the
  arrows are letters of somebody's name and are kept.

Version credits:

- the type is the rightmost version word in the group, longest phrase first (`vip mix` before `vip`);
- the text in front of the head is the maker; when the head starts the group, the maker is what follows
  it (`Remix by Maker`);
- take words (`kick`, `radio`, `extended`, `special`, the abbreviations `inst`, `ext`, `orig`, `ver`,
  `edt`) describe the take and never name anyone;
- abbreviations are not expanded: `(Inst. Mix)` is not rewritten to `(Instrumental. Mix)`;
- a maker keeps its initial (`Tape B`, `Nicky G`, `Stephane K`) and a leading dash (`-Press 2`);
- a chain inside one group (`A Remix / B Edit`) is two stages, and a part with no head of its own is
  the maker of the part that follows.

Ownership — whose artist page the scrobble lands on:

- a chain of two or more stages belongs to whoever made the last one;
- one stage belongs to the original act when the version is cleared (remix, edit, rework, VIP, …) and
  to the version maker when nobody could have cleared it (bootleg, mashup, flip, blend);
- an act's own upload keeps the act even when the title carries a mix of it: corroboration by the
  account or the release credit is what makes it theirs;
- the release credit wins when it lists several acts and names the dash side, since a scrobble to one
  of them loses an act the label states;
- with no act anywhere in the title, the order of last resort is the release credit minus the version
  maker, then the account, then the maker;
- decorations are cut only from names of more than two words, and a mined decoration only when nothing
  corroborates the name as typed — `The Velvet Underground` and `Alternative TV` stay whole.

## Scoring

Every reading is scored from a feature map of raw indicator values; weights are applied once, at the
sum, so the same map can be read by the UI and dotted by the trainer. `parse/ScrobbleWeights.kt` holds
the hand-set table that ships, and the bundled `scrobble_model.json` carries `weights: {}` on purpose.

A fitted table does exist (`measurements/weights-v4-fit.txt`, written by the fitting half of
`ScrobbleEvalTest` to `SCROBBLE_WEIGHTS_OUT`, and it can be put in the APK by re-mining the asset with
`SCROBBLE_FITTED_WEIGHTS`). It is not shipped, because it is fitted on MusicBrainz gold and does not
carry to the distribution the app actually sees:

| table | full split, artist / title / both | 479 real SoundCloud uploads, artist / title / both |
|---|---|---|
| hand-set (ships) | 98.4 % / 99.2 % / 98.0 % | **59.3 % / 31.1 % / 21.3 %** |
| fitted | **98.7 % / 99.5 % / 98.3 %** | 57.2 % / 30.1 % / 20.9 % |

`measurements/eval-v4-fixes.txt`, `eval-v4-fixes-fitted.txt`, `eval-silver-hand-set.txt` and
`eval-silver-fitted.txt` are those four runs. The fit wins on the catalogue rows and loses where the
parser meets uploads, and it inverts a designed prior while doing it: `titleIsKnownArtist` goes from
-1.6 to +0.17, so "the side we would keep as a song is itself a known act" stops arguing that the dash
is flipped — which is the defence against a song title that happens to be an act name ("Vienna",
"Respect"). `BundledModelTest.aKnownActBeatsAnUnknownOne` pins that guarantee and fails under the
fitted table. The 479 rows are few (one standard deviation is ~11 rows), so the honest reading is that
the fit is unproven outside its own benchmark, not that it is proven worse: shipping it needs a fit
weighted towards real uploads, and a larger verified SoundCloud set than this.

The vocabulary is bundled, never learned per phone: one phone's observation swings orientation
decisions without resolving anything. Per-phone learning is restricted to decorations, and a word
qualifies only when two different accounts use it and no release credit or album in the corpus ever
does (`ScrobbleRules.decorations`).

Confidence is a heuristic, not a probability: the score margin between the best and runner-up reading,
plus a bonus for the amount of evidence, times a penalty when ownership is unsure. A reading with one
side and no dash is confident by construction — there is no orientation to guess — and that also saves
the catalogue a request.

## The catalogue dialogue

`MusicBrainzDialogue` asks at most ten questions inside twelve seconds, and stops as soon as the answer
is settled. The two numbers agree on purpose: the service allows one request per second, so a shorter
deadline does not make the conversation faster, it only ends it before the question that would have
answered it.

1. an ISRC, which names the recording exactly;
2. the act and the song;
3. the reading the parser rejected, when it lost by a whisker;
4. the song alone, re-ranked against every reading — and asked *first* when the title named nobody,
   because an act the upload was signed with is not a reading of anything;
5. the act alone, which says whether a dash prefix is a real act;
6. the upload as typed, for when the cleaning was wrong;
7. the title with its version attached, which is how an edit finds its parent;
8. the first credit of a credit list;
9. **the other way round** — only when the parser's own reading looks inverted (its
   `titleIsKnownArtist` prior fired, or the mirrored reading scored within 0.6 of the winner). The
   song side is put through the artist question; if the catalogue knows it *exactly* while it has never
   heard of the side we credited, the flipped reading is asked about as a recording. Both have to hold,
   because a self-titled song is a real thing and turning one around is worse than leaving it;
10. the spelling of each act, which only moves letters, spaces, case or punctuation.

A reading that is already confident is normally never asked about. The exception is an act whose only
witness is the account's own name — the credited name is the uploader's once folded, and any publisher
credit names something else (`ScrobbleRules.actIsOnlyTheAccount`). A publisher credit that only repeats
the account is *not* that second witness: SoundCloud fills `publisher_metadata.artist` from the
uploader, so an account called "Golden Eggs" carries "Golden Eggs" there on every upload it makes, and
counting the account's echo as corroboration kept that act scrobbling as the account. The case that is
left gets `resolve(spellingOnly = true)`: one artist-name question, no recording search, and no chance
of the song being replaced by an answer nobody asked for. It is the difference between fixing a
spelling and re-identifying a track.

The artist-name question is asked in more than one spelling in a single request
(`artistQuery`): the name as written, and the same name with its spaces closed up
(`askedSpellings`). MusicBrainz matches a quoted phrase as written, so `artist:"Golden Eggs"` returns
nothing at all for an act it files as "GoldenEggs" — a question that cannot be answered teaches nothing.
What comes back is still judged against the name that was written: an exact name (or alias) first, then
the same letters (`Text.sameLetters`), then resemblance. An act found by its letters is a respelling and
never an identification.

A hit is accepted only when the local re-rank prefers it by a margin over every alternative. The one
exception is an **exact** hit — the catalogue returned this very act and song, folded comparison — which
is marked `MbVerdict.exact`, carries the catalogue's spelling as the canonical one (a bracket the
uploader typed included), and is worth 0.93 rather than the scored confidence.

A respelling is scored separately: an act that comes back spelled the same letters under a different
case, spacing or punctuation (`Text.sameLetters` — "Golden Eggs" filed as "GoldenEggs", "Jay-Z" as
"JAY Z") is not an identification and not a guess either, so `MbVerdict.foldEqual` marks it and it is
worth 0.92. A spelling that moves letters — "Electonikz" for "Electronikz" — keeps the old 0.6 and is
only ever a per-track correction. The catalogue's own
`score` is relative to its result set, is not absolute, and is never used raw.

Candidates are filtered before they are ranked: a special-purpose artist (`Various Artists`,
`[unknown]`, `[anonymous]`, …) is a filing convention and not an act, and a karaoke, tribute, "in the
style of" or lullaby recording is the same song by somebody else. Either is dropped unless the upload
itself said what it was.

A hit is cached for 90 days and a miss for 7, keyed by ISRC or folded artist and title, so a wrong
verdict sticks and a recording added later waits a week. A miss is only written when the dialogue
`concluded`: every question it wanted to ask was asked and every one came back. A service that was down,
or a budget spent before the question that would have answered, used to arrive as the same empty answer
and be remembered as "the catalogue has nothing" — and because a cached miss short-circuits before the
lookup does, that track could not even try again on its next play. So an unanswered question is a turn
fewer and nothing more: `MbCatalogue` throws when it could not ask, which is what keeps "no answer" and
"no such recording" apart. Now-playing never looks anything up: it goes out with the local reading so it
appears with the track. Because a wrong verdict outlives the version of
the code that made it, Settings → Advanced has one row that throws the cache away
(`Scrobbler.forgetSmartScrobbleCache`: the cached verdicts, the remembered spellings, and the tracks
this session counted as already asked). A listener's own correction is not a cache and is kept.

Whether the catalogue is asked at all is `ScrobbleRules.worthAskingCatalogue`: an ISRC, a reading under
0.88 confidence, a credit naming several acts, an orientation the parser doubts, or a title that named
no act at all (`namedNobody`). That last one used to be excluded by accident: a reading with no act in it
carries a confidence of 1.0, because there is nothing to doubt about a decision that was never taken, and
1.0 reads as certainty to every other rule. The answer that went out was the upload's own signature while
the one question that would have found the act — the song alone — was never asked. A confident reading of
one act that nobody doubts is still final: the answer is cached once bought, but a lookup per play is not
what a one-request-per-second public service is for.

## The spelling memory

One act must leave as one artist string. A catalogue answer settles a track; it does not settle the
next upload of the same act, and two spellings of one act are two artist pages with half the plays each.
`canonical_artist` in Room holds what was learned, keyed two ways because two claims differ in strength:

| key | learned from | applies to |
|---|---|---|
| `act:<folded name>` | an answer that named *this very recording* (`MbVerdict.exact`) | every later credit of that act, from any uploader |
| `account:<folded uploader>` | a respelling of the act the account is named after (fold-equal) | every later credit of that act *from that account* |

Nothing else is remembered: a low-confidence spelling (`SPELLING_CONFIDENCE`) changes one scrobble and
teaches nothing, because it is a correction and not a fact. `TrackNormalizer.applyMemory` writes a
remembered name over a reading only when the names are the same letters (`Text.sameLetters`), so a
stale row can never rename a different act. The memory is read once per process, extended as answers
arrive, and applies offline: a track played with no network still leaves with the known spelling. It
applies to a cached verdict as well as to a fresh reading — a verdict on file outlives the row that
taught the spelling, and a cached hit that skipped the memory would put one act back under the spelling
the catalogue has since corrected.

## How an artist and a title are written

`Naming.kt` treats the finished strings, not the reading, so the parser's measurements still describe
what ships. It is idempotent, which is why cached answers are passed through it too.

- **collaborations** — every way uploaders join acts (`,`, `;`, `x`, `×`, `vs`, `b2b`, `/`) becomes
  `" & "`, and a `feat.` clause keeps its marker and is only tidied inside it;
- **punctuation** — curly quotes, en/em dashes, ellipses and the spaces that are not spaces become the
  ASCII a catalogue matches. A *spaced* `·`, `•` or `~` separates credits and becomes a space; unspaced
  it is part of the name (`P·A·L`, `Ad·ver·sary`), which is how the parser already reads it;
- **no advertising** — a trailing promo group, a trailing promo segment after a separator, a leading
  `(Official Video)` and any bare link are cut from the title, and only words that cannot be a song's
  own are in that vocabulary ("Out of Nowhere" survives, "(Out Now)" does not);
- **a listener's own correction is never rewritten** — it is the one answer a person typed by hand.

## The MusicBrainz wire

`MusicBrainzClient` enforces the service's rules rather than trusting its callers:

- **pace** — one request at a time behind a mutex, never two less than 1.15 s apart, measured from the
  *start* of the previous one. The documented allowance is one per second per IP, and exceeding it is
  answered with 503 for every request until the rate drops, not with a few dropped ones;
- **identify** — `norppa/<version> ( https://github.com/iljasrb/norppa )`. A missing User-Agent is
  answered with 403, which retrying cannot fix;
- **wait** — 429, 502, 503 and 504 are retried at most twice, honouring the `Retry-After` header the
  service sends with a 503 and falling back to 1 s and then 2 s, capped at 8 s. 400, 403, 404, 406, 414
  and 500 are final: an unparseable query fails identically however many times it is asked;
- **time out** — the client's own `callTimeout` is 8 s, on top of the app's connect and read timeouts;
- **stop** — the call is enqueued, not executed, so a dialogue that ran out of budget, or a track that
  stopped playing, cancels the socket instead of waiting for it;
- **ask both spellings** — the artist question is `artist:"X" OR alias:"X"`. An answer counts as
  **exact** only when a returned name or alias equals the name asked about; anything else is a near miss
  that still has to be spelled at least 0.6 similar, because `artist:"We Will Rock You"` returns a cast
  recording with `score` 100 and is not an act of that name.

## What each service receives

- Last.fm and Libre.fm: one artist field, so the **first act** of the credit
  (`artist[0]`), with `track[0]`, `timestamp[0]`, `duration[0]`, `album[0]`, `mbid[0]` and a signed
  `api_sig`. The credit list is `Text.creditNames` split on the separators uploaders use; a name that
  is nothing but a separator (`vs`, `&`) is one credit, itself, because an artist with an empty credit
  list reaches ListenBrainz as an artist with no name to look up.
- ListenBrainz: the joined credit as `artist_name`, `track_name`, `release_name`, and
  `additional_info` with `duration_ms`, `isrc`, `recording_mbid` and `artist_mbids` — one id per act,
  in credit order — plus `listen_type` `single`, `playing_now`, or `import` for a listen handed over
  late.
- MusicBrainz: a Lucene query with `fmt=json` and `inc=artist-credits`, under a client string with a
  contact, spaced to one request per second (see *The MusicBrainz wire* above).

An MBID is a UUID (36 characters, 8-4-4-4-12, lower-case hex) and is checked against that shape before
it is sent; a malformed one is dropped.

## Counting and thresholds

`Scrobbler` sums played time from the playback ticker, counting a position step only when it is between
1 ms and 2 s: a pause stops the samples and a seek is a step too big to count, so neither can inflate a
play. A scrobble is submitted once the configured share of the track has played (default half, capped
at four minutes, both user-configurable), and tracks under 30 s never count.

## The player's info sheet

The trace is shown in the details sheet: `Scrobbling`, `Smart scrobbling`, `Title`, `Artists (n)`,
`Version`, and a `Manual edit` row that opens the correction dialog. Below it, a timeline from `norppa`
through one step per piece of the title the parser used to `MusicBrainz` (the recording, a live wave
while it is being asked, or `no verdict`), taken from `ParseResult.chunks` so the player and the log
tell the same story; and a weight graph of every term the winning reading was scored with, as diverging
bars from a centre axis.

The sheet is worked out without the network, so it says so when the scrobble will ask:
`ScrobblePreview.pending` covers every reading the scrobble takes to the catalogue and the sheet did not —
a credit list, a thin reading, an act whose only witness is the account's own name, and a title that named
no act. It is the one place where the artist shown here is not the artist that gets scrobbled, so it is
stated rather than implied. It is only said while it is still true: once an answer is on file for this
track — the verdict, or a concluded "nothing under this name" — the scrobble will not ask again, so the
note goes and the timeline keeps its `no verdict`. `ScrobbleTrace.onFile` is that fact, and it is also
what stops the sheet from asking the same track twice, once per session.

## Measurement

The harness is `app/src/test/.../parse/ScrobbleEvalTest.kt`, and both halves are skipped unless the
corpora are on disk, so CI stays offline:

```
SCROBBLE_LABELS=/path/labels/mb_version.jsonl \
SCROBBLE_REPORT=/tmp/scrobble-eval.txt \
SCROBBLE_FAILURES=/tmp/failures.jsonl \
    ./gradlew :app:testDebugUnitTest --tests '*ScrobbleEvalTest'
```

The label format is one JSON object per row: `input` (the upload as SoundCloud shows it — title,
uploader, publisher artist, album, genre), `gold` (the scrobble it should produce) and `split` (`train`
or `test`). `tools/scrobble-dataset/mb_versions.py` writes the MusicBrainz-derived rows and the
SoundCloud corpus the rest. The gold rules are the contract the parser is measured against:

- several acts joined with `" & "`; a featured act sits in the artist field as `Artist feat. X` only
  when the upload title typed `feat.` in the credit's plain text — a bracket that merely names a guest
  stays in the title;
- a version credit stays in the title as `(A & B Remix)`, one canonical type word;
- a remix, edit or rework of a released track belongs to the original act; a bootleg, mashup, flip or
  unofficial edit belongs to the version maker; a chain of versions belongs to the maker of the last
  stage;
- promo noise, platform decorations, track numbers and quality tags are not part of the title.

Harness knobs:

- `SCROBBLE_LABEL_LIMIT` caps the rows explicitly; without it the whole file is streamed.
- `SCROBBLE_REPORT` is the accuracy report, `SCROBBLE_FAILURES` every wrong row with the evidence that
  produced it, which is where every parser fix is aimed from.
- `SCROBBLE_WEIGHTS_IN` scores a fitted table on the same held-out rows as the shipped one.

On the full held-out split of `mb_version.jsonl` (138 605 rows) the shipped parser measures artist field
exact 98.4 %, credit as a set 98.4 %, title exact 99.2 %, both exact 98.0 %; the same rows with smart
scrobbling off give 50.4 % artist and 3.1 % both, which is what the feature is worth. The runs are in
`measurements/`: `eval-v4-fixes.txt` is the current parser, `eval-v4-final.txt` the parser before the
read-it-as-typed fixes, `eval-v4-fitted.txt` with the fitted weight table on the older parser, and
`eval-v1…v3` older passes.

Accuracy on MusicBrainz recordings is a friendlier distribution than a random SoundCloud upload, and the
gap is large: the same parser scores 59.3 % artist and 21.3 % both on the 479 verified uploads of
`silver_sc.jsonl`, which is the only real-upload check there is. Read the catalogue numbers as "how well
it reads clean titles", and the SoundCloud numbers as "how much of the mess it survives".

## What the reading costs

The parser is the only CPU-bound thing the app does per track, and it is asked about a title per card,
so it is measured rather than assumed. `app/src/test/.../parse/ParseThroughputTest.kt` reads a
deterministic corpus of 32 400 titles built out of the shapes uploads actually have, and reports the
best of five passes:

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

The three that moved were the three that were quadratic or regex-heavy:

- `Text.fold` was four regex passes, an NFD normalise and a split per call, and it is the function every
  hypothesis scores with. It is now one pass over the code points over an ASCII table, with the
  normalise and the lowercase skipped when the name is ASCII (which nearly every name is).
  `FoldEquivalenceTest` keeps the old pipeline as the definition and asserts the new one agrees on every
  BMP code point, alone and inside a word, plus the shipped vocabulary and 20 000 random strings.
- `VersionReader` asked each of the lexicon's ~200 spellings in turn whether it was in the bracket: two
  hundred scans of thirty characters, per bracket. `parse/PhraseIndex.kt` is an automaton over the same
  spellings, so one scan finds them all; `PhraseIndexTest` pins it to the scan it replaced, offset for
  offset, including the overlapping matches and the case folding.
- `Text.collapse` and the two empty-bracket regexes in `TitleParser` were recompiled per call; the
  collapse is a scan now, and the regexes are companions.

`SpanScanner` did not move, which is the useful part of the table: it is a single pass already, and the
remaining time is spread over a dozen small regexes in the span and naming rules rather than
concentrated anywhere. The corpus is the same for every row, and the numbers are the test JVM's, not a
phone's: an ART build is the same order of magnitude and has not been measured here.

## What is still wrong

The remaining artist-field errors are not orientation errors — orientation is near saturation — they
are ownership and rendering, in these buckets and sizes on the full split: "took the account" 1 200,
"lost a credit" 518, "version spelled differently" 513, "picked the wrong side" 292, "refused the
account" 177, "took the publisher" 37.

The cases that cannot be fixed locally are the ones where the act is not in the title at all: a cleared
remix of somebody else's record uploads as `Troy (John Creamer & Stephane K Remix)` and only the
catalogue can say whose record it is. The known heuristic edges are the vocabulary (`Vienna` and
`Respect` exist as acts, so a title side that happens to be one looks like a known name), the version
canonicalisation that rewrites some spellings the release keeps, the tick window above, which drops
listening time when the player delivers position updates late, and the weights themselves, which were
hand-set against the buckets above and are the one part of the parser no real-upload corpus has ever
been fitted on.

Not shipped: the ML labeller in `tools/scrobble-labeller/` (its bar is in its `TRAINING.md`), per-account
training on user data, and the music state in the timeline rail, which does not yet show where the audio
disagreed with the parse. The retry queue lives in memory, so a scrobble that cannot be sent survives
only for the life of the process.

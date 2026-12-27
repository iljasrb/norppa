# Smart scrobbling

How an upload title becomes a scrobble. Which rules the code enforces. How the result is measured.
This document describes the code as it is now. The git history holds how the code got here.

## The pipeline

The code reads an upload in four stages. The first three stages are pure Kotlin. They use no Android
types and no clock, so the same code runs on the phone, in a unit test and in the corpus miner. The
fourth stage is the only stage that touches the network.

1. `parse/SpanScanner.kt` cuts the title into spans: bare text, groups (parens, brackets, CJK, quotes,
   stars) and separators (dash, pipe, slash). It does not interpret any span.
2. `parse/VersionReader.kt` + `parse/VersionLexicon.kt` decide which groups are version credits. They
   also decide the type of each credit, the name each credit gives, and which groups are junk.
3. `parse/TitleParser.kt` forms every plausible reading of the title: each side as the act, the dash
   flipped, and no act at all. It scores the readings, picks the winner, decides ownership, and renders
   the artist and the title.
4. `MusicBrainzDialogue.kt` can correct the reading against the public catalogue. It does this inside a
   fixed request budget and a fixed time budget.

`TrackNormalizer` writes over the reading before the code asks the catalogue. It writes what the
*spelling memory* already knows about the act (`canonical_artist` in Room). The result then goes through
`Naming.kt`. `Naming.kt` is the only stage that cares how an artist or a title is written and not what it
says. It applies one way of joining collaborations, plain punctuation and no advertising. This document
describes both stages below.

`Scrobbler.kt` decides when a play counts. `ScrobbleComposer.kt` writes the submission. `ScrobbleOutbox.kt`
keeps it and delivers it. `AudioscrobblerClient.kt`, `ListenBrainzClient.kt` and
`MusicBrainzClient.kt` are the wire. `TrackNormalizer.kt` holds the lookup cache, the spelling memory and
the per-account model that the parser reads. `Naming.kt` is the last pass over the finished strings.

## Release info

`publisher_metadata.release_title` is the title the distributor registered. The parser uses it twice:

- it votes on the dash (`releaseTitleSong`): the side it names is the song;
- it replaces the typed title when one of the two holds the other. A version that only the upload names
  is kept, and a registered title with another maker's version is not used, because uploaders hang the
  original's release info on their own edits.

A result title is always `baseTitle` followed by its version credits. The dialogue depends on that.

## Reading rules

Packaging that is cut before or while the title is read:

- an announcement in front (`Premiere: `, `Free DL: `). The channel then also leaves the release credit,
  and so does the label written last (`Premiere: Maker - Song - Label`);
- promo, `prod. by X` and a ripped file's `03 ` with no bracket around them;
- a side or a square bracket that is only a genre (`Genres.kt`), a label or a catalogue number (`[PI06]`);
- the channel's own name as the last side, and the tail of a title written as a list of piped facts.
  An act with nothing left beside it keeps its genre word: `Maker - Techno` is a track called Techno.

Acts whose name reads like a list (`Simon & Garfunkel`, `W&W`) are listed in `CompoundActs.kt` and never
split. An account whose own name is a duo vouches for itself.

`Song - Radio Edit`, `Song - 2012 Remaster` and `Song - Maker Remix` are a song and its version, unless the
left side is a known act or the uploader.

Separators:

- a spaced `" - "` separates artist and title. A dash with one missing space can separate them
  when the text to its left matches a known act, the uploader, or the release credit;
- `–`, `—` and `|` separate with or without spaces;
- `·` and `•` separate only when they are spaced. Without spaces they are part of the word
  (`A·B·C`, `A·B`);
- `" / "` separates only when it is spaced. It also joins a credit list, so a medley keeps the
  separator that the uploader typed (`Dissident / Why Go / Deep`);
- `and` is never a credit separator. Acts use it in their own names (`Maker and Other`).

Version after the dash:

- a dash side that closes on a speed marker is the version of the song beside it, not an act:
  `Song - Slowed` is `Song (Slowed)`. Only the three speed markers do this — `slowed`, `sped up` and
  `nightcore` — because nobody uploads under those, while `Mashup`, `Live`, `Demo` and `VIP` are names
  accounts use, so a dash before one of those stays an artist separator;
- the words that scale a marker and the words that say what was done to the audio belong to it:
  `Song - Super Slowed + Reverb` is `Song (Super Slowed & Reverb)`. The scale words are a closed list
  (`super`, `ultra`, `hyper`, `double`, `deep`, `extra`, `mega`, `turbo`); the rest are the ones uploads
  actually write (`bass boosted`, `hardstyle`, `hardtekk`, `grave`, `daycore`, `tiktok`, `lofi`, `8d`);
- a chain of markers is the last one the file was run through: `Song - Sped Up Nightcore` is a nightcore;
- a word in front of the marker that is not one of those is the maker: `Song - Maker Slowed` and
  `Song - Slowed by Maker` both become `Song (Maker Slowed)`;
- the marker has to close the side. A side that only begins with one is a name (`Song - Slowed Sister`),
  and so is a take word that no marker follows (`Song - Bass Boosted` stays two sides);
- a take may open the side and leave more after it: what else was done to the file (`Song - Sped Up
  (Bass Boost)`), the makers' own group (`Song - Slowed & Reverb (Maker, Other)`), or the uploader's
  note. Only the take becomes the version, and the rest is written back where it was typed. A side
  that merely mentions a take in a group later is left to the group reader;
- two takes joined by a slash are one take and one version word (`Song - Sped Up/Nightcore`), because a
  scene writes that slash tight and the scanner otherwise reads it as a side of its own;
- the shipped vocabulary outranks all of this: a side the model already knows as an act is never read as a
  version.

Spacing and punctuation:

- the code joins a piece back with the spacing that the uploader typed. The scanner carries the spacing
  for each span, and no heuristic invents spaces. `A(b)CD`, `(abc) d.e` and `「A」~「B」` therefore
  survive;
- a piece in the middle of the title keeps its punctuation. The code tidies only the edges of the
  finished title.

Groups:

- a group that names a version is a version before any rule calls it junk. This holds whatever promo
  word the group also carries (`(Exclusive Remix)`, `(Promo Only clean Edit)`);
- a group that only names a guest stays in the title (`Cardigan (feat. Lil Durk)`). A `feat.` marker
  that the uploader types in the plain text of the act side moves the guest into the artist field
  (`Noisia ft. Foreign Beggars - Song` → `Noisia feat. Foreign Beggars`);
- a group of two or three digits, a quality tag or a chord is junk track metadata (`[01]`, `(320)`,
  `[Am]`). A year, a part number, an episode id or a single letter is part of the title (`(1861)`,
  `(Take 3)`, `[ASOT 593]`, `Mutate(d)`);
- emoji are the pictograph planes plus the BMP marks that are never typography. `★ ☆ ♡ ♪ ✷` and the
  arrows are letters of a name, and the code keeps them.

Version credits:

- the type is the rightmost version word in the group. The longest phrase wins (`vip mix` before `vip`);
- the text in front of the head is the maker. When the head starts the group, the maker is the text that
  follows it (`Remix by Maker`);
- take words describe the take and never name a person. The take words are `kick`, `radio`, `extended`,
  `special`, and the abbreviations `inst`, `ext`, `orig`, `ver` and `edt`;
- the code does not expand abbreviations. It does not rewrite `(Inst. Mix)` to `(Instrumental. Mix)`;
- a maker keeps its initial (`Tape B`, `Nicky G`, `Stephane K`) and a dash at the start of the name
  (`-Press 2`);
- a chain inside one group (`A Remix / B Edit`) is two stages. A part with no head of its own is the
  maker of the part that follows.

Ownership — whose artist page the scrobble lands on:

- a chain of two or more stages belongs to the maker of the last stage;
- one stage belongs to the original act when the version is cleared (remix, edit, rework, VIP, …). It
  belongs to the version maker when nobody could have cleared it (bootleg, mashup, flip, blend);
- an upload that belongs to an act keeps that act, even when the title carries a mix of the act.
  Corroboration by the account or by the release credit is what makes the upload theirs;
- the release credit wins when it lists several acts and names the dash side. A scrobble to one of these
  acts loses an act that the label states;
- when the title holds no act at all, the order of last resort is the release credit minus the version
  maker, then the account, then the maker;
- the code cuts decorations only from names of more than two words. It cuts a mined decoration only when
  nothing corroborates the name as typed. `The Velvet Underground` and `Alternative TV` stay whole.

- a cover belongs to its performer: the name after `cover by`, or else whoever put it up. Another name in
  the bracket is as likely the act being covered (`(Avril Lavigne Metal Cover)`).

## Scoring

The code scores every reading from a feature map of raw indicator values. It applies the weights once, at
the sum. The UI and the trainer can therefore read the same map. `parse/ScrobbleWeights.kt` holds the
hand-set table that ships. The bundled `scrobble_model.json` carries `weights: {}` on purpose.

A fitted table does exist. The fitting half of `ScrobbleEvalTest` writes it to `SCROBBLE_WEIGHTS_OUT`
(`measurements/weights-v4-fit.txt`). A re-mine of the asset with `SCROBBLE_FITTED_WEIGHTS` can put it in
the APK. The app does not ship it, because the fit uses MusicBrainz gold and does not carry to the
distribution that the app sees:

| table | full split, artist / title / both | 479 real SoundCloud uploads, artist / title / both |
|---|---|---|
| hand-set (ships) | 98.6 % / 99.3 % / 98.2 % | **59.7 % / 31.3 % / 21.5 %** |
| fitted | **98.7 % / 99.5 % / 98.3 %** | 57.2 % / 30.1 % / 20.9 % |

`measurements/eval-v6.txt` and `silver-v6.txt` hold the hand-set runs. `eval-v4-fixes-fitted.txt` and
`eval-silver-fitted.txt` hold the fitted ones, on the parser before the version-bracket fix, so the
comparison is against `eval-v5.txt`'s 98.4 % / 99.2 % / 98.1 % and 59.3 % / 31.1 % / 21.3 %. The fit wins on the catalogue rows. It loses where the
parser meets uploads. It also inverts a designed prior: `titleIsKnownArtist` goes from -1.6 to +0.17. The
prior "the side that the parser keeps as a song is itself a known act" then stops arguing that the dash is
flipped. That argument is the defence against a song title that happens to be an act name ("Vienna",
"Respect"). `BundledModelTest.aKnownActBeatsAnUnknownOne` pins that guarantee and fails under the fitted
table. The 479 rows are few: one standard deviation is ~11 rows. The honest reading is therefore that the
fit is unproven outside its own benchmark, and not that it is proven worse. To ship the fit, it needs a
weight towards real uploads and a larger verified SoundCloud set than this.

The vocabulary is bundled and is never learned per phone. An observation from one phone swings
orientation decisions and resolves nothing. Per-phone learning is restricted to decorations. A word
qualifies only when two different accounts use it, and no release credit or album in the corpus ever uses
it (`ScrobbleRules.decorations`).

Confidence is a heuristic and not a probability. It is the score margin between the best reading and the
runner-up reading, plus a bonus for the amount of evidence, multiplied by a penalty when ownership is
unsure. A reading with one side and no dash is confident by construction, because there is no orientation
to guess. That also saves one catalogue request.

## The catalogue dialogue

`MusicBrainzDialogue` checks the upload within ten requests and twenty seconds. It starts with any
ISRC and compares the returned recordings with the version in the upload. A version search checks
both the full title and the catalogue's disambiguation comment. Artist, title, version credit, and
duration contribute to the decision.

An answer already found is not spent on a question that cannot be waited for. The orientation search
can settle the act and the song, and the reading it rejected can then ask for a version beside it;
that question is asked only while the deadline can still see it through, and never in a way that
cancels the verdict (`MusicBrainzDialogue.affordableVersion`). Measured on "Samba De Janeiro -
Bellini (NØRA HARD EDIT)": the credited answer arrives as the third question, the version check is the
fourth, and the four together take seventeen seconds. At twelve seconds the deadline landed inside the
fourth and threw away the third, so the upload went out with the swap the catalogue had just overruled.

For an uncorroborated dash split, the catalogue checks both artist and title orderings, including
when the parser's top score is high. A reversal requires agreement on the artist and song together.
A title shared by competing artists needs evidence that singles out one of them. The lookup can
fall back to the title as uploaded, the first member of an `x` credit, or spelling individual artists.

A match for the source song can supply its title and artist. The scrobble keeps the uploaded edit
or remix credit, and keeps the maker as artist for versions the parser credits to the maker. Only
evidence for the version that played can supply a recording MBID. When a producer uploads their
own remix with featured acts, a search can also find the official release under its shorter title.
The lead act, the full guest credit, and duration within one second must agree on one recording.
Artist spelling can also be learned separately from exact names, aliases, and spelling variants.

A connected playback session can start the lookup after eight seconds of listening. Now playing
uses local or cached metadata immediately. The details sheet and scrobble submission use the same
lookup and cache. Hits last 90 days and completed misses last seven. The cache key includes the
SoundCloud track ID, the upload metadata, and the resolver version. A timeout or failed request
leaves the track eligible to retry. Clearing the cache preserves listener corrections.

## The spelling memory

One act must leave as one artist string. A catalogue answer settles a track. It does not settle the next
upload of the same act. Two spellings of one act are two artist pages, each with half the plays.
`canonical_artist` in Room holds what the code learned, keyed in two ways because two claims differ in
strength:

| key | learned from | applies to |
|---|---|---|
| `act:<folded name>` | an answer that named *this very recording* (`MbVerdict.exact`) | every later credit of that act, from any uploader |
| `account:<folded uploader>` | a respelling of the act the account is named after (fold-equal) | every later credit of that act *from that account* |

The code remembers nothing else. A low-confidence spelling (`SPELLING_CONFIDENCE`) changes one scrobble
and teaches nothing, because it is a correction and not a fact. `TrackNormalizer.applyMemory` writes a
remembered name over a reading only when the names are the same letters (`Text.sameLetters`). A stale row
can therefore never rename a different act. The code reads the memory once per process and extends it as
answers arrive. The memory applies offline: a track that plays with no network still leaves with the known
spelling. It applies to a cached verdict as well as to a fresh reading. A verdict on file outlives the row
that taught the spelling, and a cached hit that skipped the memory would put one act back under the
spelling that the catalogue has since corrected.

## How an artist and a title are written

`Naming.kt` treats the finished strings and not the reading, so the parser's measurements still describe
what ships. `Naming.kt` is idempotent, and cached answers therefore go through it too.

- **collaborations** — every way that uploaders join acts (`,`, `;`, `x`, `×`, `vs`, `b2b`, `/`) becomes
  `" & "`. A `feat.` clause keeps its marker, and the code tidies only the text inside it;
- **punctuation** — curly quotes, en/em dashes, ellipses and the spaces that are not spaces become the
  ASCII that a catalogue matches. A *spaced* `·`, `•` or `~` separates credits and becomes a space.
  Without spaces it is part of the name (`A·B`, `A·B·C`), which is how the parser already reads
  it;
- **no advertising** — the code cuts a trailing promo group, a trailing promo segment after a separator, a
  leading `(Official Video)` and any bare link from the title. The vocabulary holds only words that cannot
  belong to a song ("Out of Nowhere" survives, "(Out Now)" does not);
- **a listener's own correction is never rewritten** — it is the one answer that a person typed by hand.

## The MusicBrainz wire

`MusicBrainzClient` enforces the rules of the service and does not trust its callers:

- **pace** — one request at a time behind a mutex, and never two requests less than 1.15 s apart. The code
  measures from the *start* of the previous request. The documented allowance is one request per second
  per IP. The service answers an exceeded allowance with 503 for every request until the rate drops, and
  not with a few dropped requests;
- **identify** — `norppa/<version> ( https://github.com/iljasrb/norppa )`. The service answers a missing
  User-Agent with 403, and a retry cannot fix that;
- **wait** — the code retries 429, 502, 503 and 504 at most twice. It honours the `Retry-After` header that
  the service sends with a 503, and falls back to 1 s and then 2 s, capped at 8 s. 400, 403, 404, 406, 414
  and 500 are final: an unparseable query fails in the same way however many times the code asks it;
- **time out** — the client's own `callTimeout` is 8 s, in addition to the connect and read timeouts of the
  app;
- **stop** — the code enqueues the call and does not execute it. A dialogue that ran out of budget, or a
  track that stopped playing, therefore cancels the socket instead of waiting for it;
- **ask both spellings** — the artist question is `artist:"X" OR alias:"X"`. An answer counts as **exact**
  only when a returned name or alias equals the name that the code asked about. Anything else is a near
  miss that still has to be at least 0.6 similar in spelling, because `artist:"We Will Rock You"` returns
  a cast recording with `score` 100 and that recording is not an act of that name.

## What each service receives

- Last.fm and Libre.fm: one artist field, so the **first act** of the credit (`artist[0]`), with
  `track[0]`, `timestamp[0]`, `duration[0]`, `album[0]`, `mbid[0]` and a signed `api_sig`. The credit list
  is `Text.creditNames` split on the separators that uploaders use — `,`, `;`, `&`, a spaced `x`, `×`, a
  spaced `vs`/`b2b`/`/`/`+` and `feat.`/`ft.` A `/` or a `+` inside a name does not split it, because
  `AC/DC` and `Maker+Other` are acts, and half of one is an artist page nobody has. A name that is nothing
  but a separator (`vs`, `&`) is one credit, itself, because an artist with an empty credit list reaches
  ListenBrainz as an artist with no name to look up.
  A guest leaves that field too: `A feat. B` is one string in one field, and a play filed under it opens an
  artist page for `A feat. B`. The guest is cut at the payload and not in the split, which keeps
  `Maker featuring Other` whole — the catalogue files that as one act's name.
  The cutoff is the **First artist only** switch in the scrobbling settings. It is on by default; off
  sends the credit as it stands, guest and all, for a listener whose plays belong on the collaboration's
  page. The sheet's `Artist on Last.fm` row follows the switch, and is absent while the two names are the same.
- ListenBrainz: the joined credit as `artist_name`, `track_name`, `release_name`, and `additional_info`
  with `duration_ms`, `isrc`, `recording_mbid` and `artist_mbids`, which is one id per act in credit order.
  It also receives `listen_type` `single`, `playing_now`, or `import` for a listen that the app hands over
  late.
- MusicBrainz: a Lucene query with `fmt=json` and `inc=artist-credits`, under a client string with a
  contact, spaced to one request per second (see *The MusicBrainz wire* above).

An MBID is a UUID (36 characters, 8-4-4-4-12, lower-case hex). The code checks it against that shape
before it sends the MBID, and drops a malformed one.

## Counting and thresholds

`PlayCount` sums played time from the positions the player reports. It counts a position step only when the
step is between 1 ms and 5 s, because a cast receiver may report every few seconds. A pause stops the
samples and a longer step is a seek. Rewinding stays in the same play; only a jump back to the first five
seconds starts another one. The code submits a scrobble once the configured share of the track has played. The default
is half, capped at four minutes, and the user can configure both. Tracks under 30 s never count.

## The outbox

`ScrobbleOutbox` writes one `scrobble_log` row for each play and each service before it sends the first
request. The queue and the history screen read the same rows.

| status | meaning |
|---|---|
| `WAITING` | not decided yet. The app sends it again, and never deletes it |
| `SENT` | the service accepted it |
| `IGNORED` | Last.fm or Libre.fm took the request and refused the play (`ignoredMessage`) |
| `REFUSED` | the service cannot read it (HTTP 400, 413 or 422, API error 6 or 7). The app does not send it again |

`scrobbleAnswer` maps a failure to one of these. A refused sign-in (HTTP 401 or 403, API error 4, 9, 10, 13
or 26) and every failure it does not know leave the row waiting, because a play that is dropped by mistake
cannot come back.

Waiting rows go out when the network returns, when an account is connected or switched on again, on **Send
now**, and after a delay per service that grows from 30 s to 30 min. A longer `Retry-After` wins. A row goes
only to the account it was made for. A late play is composed again from the cached track, so a lookup that
could not run offline and a correction typed since both reach it. ListenBrainz receives a late play as an
`import`. If the process dies between the answer and the write, the app sends the play twice, and the
services store the same track at the same second once. The app keeps the newest 500 finished rows.

## The player's info sheet

When smart scrobbling changes the artist name, tapping it offers a People search and a link to the
original uploader. An uncertain reading replaces the info button with an alert that opens the
correction dialog. Track info remains in the More menu. Both paths offer alternate readings from
`TrackNormalizer.alternatives`. Choosing a reading fills the fields and Save confirms the edit.

The sheet shows the artist, the title and the version that a scrobble carries, and a button that opens the
correction dialog. Below them is a timeline: the upload title, one step for each piece of it that the parser
used (`ParseResult.chunks`), where the artist came from when the title did not name one, and MusicBrainz.
The filled mark is the source that decided.

Below the timeline is the weight graph. Each bar is the winning reading's weighted feature minus the
runner-up's, because only the difference between two readings decides. A bar to the right argues for the
reading that won. The bars add up to the score margin. A title with one possible reading has no graph.

The details sheet starts with local or cached fields and can request catalogue metadata in the
background. It updates when the lookup finishes. `ScrobbleTrace.onFile` marks a cached decision
or a completed miss.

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
rewrites some spellings that the release keeps; the step window above, which drops listening time when the
player delivers position updates late; and the weights themselves. The weights were hand-set against the
buckets above, and they are the one part of the parser that no real-upload corpus has ever been fitted on.

The app does not ship these items: the ML labeller in `tools/scrobble-labeller/` (its bar is in its
`TRAINING.md`), per-account training on user data, and the music state in the timeline rail, which does not
yet show where the audio disagreed with the parse. The app sends waiting scrobbles only while its process
is alive. A play that waits goes out at the next start of the app, not from the background.

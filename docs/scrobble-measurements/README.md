# Smart scrobbling, v4

What changed in this pass, what it measured, and what is deliberately left undone. The numbers live
next to this file: `eval-v4-final.txt` is the parser on the full held-out split of `mb_version.jsonl`
(138 605 rows, no cap), `eval-v4-fitted.txt` is the same run with the refitted table,
`weights-v4-fit.txt` is the fit on the shipped objective, `eval-v4-fixes.txt` is the same run after
the parsing fixes below, and `eval-v1…v3` are the passes it is compared against.

## Where it stands

| measurement | v3 (main), 25 003 held-out rows | v4 hand-set, same 25 003 rows | v4 fitted, same rows | v3 (main), full 138 605 rows | v4 hand-set, full split | v4 fitted, full split | v4 + the parsing fixes below, full split |
|---|---|---|---|---|---|---|---|
| artist field exact | 98.9 % | 99.1 % | **99.3 %** | 98.0 % | 98.0 % | **98.4 %** | 98.4 % |
| artist credit as a set | — | 99.1 % | 99.3 % | — | 98.3 % | **98.7 %** | 98.4 % |
| title exact | 99.1 % | 99.2 % | **99.4 %** | 98.7 % | 98.8 % | **99.1 %** | 99.2 % |
| both exact | 98.4 % | 98.5 % | **98.8 %** | 97.2 % | 97.3 % | **97.6 %** | 98.0 % |

The v3 numbers were quoted on the first 250 000 rows of the label file (25 003 test rows); the full
test split is 138 605 rows, and the harness now streams the whole file instead of stopping silently
at 250 000 (`SCROBBLE_LABEL_LIMIT` caps it explicitly). On the full split, v3 itself measures
98.0 % artist — the earlier 98.9 % was an easier subset.

## The parsing fixes of v4.1

Nine ways a title was being read or rewritten against what the uploader typed, each one found in the
failure dump rather than by guessing. `eval-v4-fixes.txt` is the measured run: against `eval-v4-final.txt`
on the same held-out rows it fixes **971 rows and regresses one**.

Notes, spellings and symbols:

- **A bracket inside a word stays inside it.** "B(if)tek" was read as "B (if) tek", "ENV(itre)" as
  "ENV (itre)", "浅木飛鳥(CV 今井麻美)" as three words.
- **A piece is joined back with the spacing it was typed with.** The scan carries the spaces the
  uploader wrote instead of a heuristic that guessed them, which is also what stopped
  "All Good Things (2006): All Good Things" from losing its colon and "「A」~「B」" from gaining gaps.
- **"·" and "•" separate only when spaced.** They split always, so "Ad·ver·sary" became the act "Ad"
  with "ver · sary" left in the song, and "P·A·L" became "A".
- **A symbol in a name is a letter of it.** The emoji class was `\p{So}` — every "symbol, other" — so
  "愛乙女★DOLL", "きら☆ぴか", "♪" and "✷" were stripped out of acts' own names. Emoji are the
  pictograph planes plus the few BMP marks that are never typography.
- **A version abbreviation names nobody.** "(ver. Radio Edit)" credited an act called "ver.",
  "(Inst. Mix)" an act called "Inst."; the abbreviations are take words now, and they are no longer
  expanded, which also stops "Inst." from coming out as "Instrumental. Mix".
- **A name that begins with a dash keeps it**, and **an initial is part of the name**: "(-Press 2
  Remix)" lost its dash on both sides of the bracket trim, and the maker trim dropped the "B" of
  "Tape B" and the "K" of "Stephane K".

Titles:

- **The dash typed in front of a version bracket is part of the title** — "Mindspin - (John Anno
  Remix)" — and is not borrowed from the dash that split the act off the song.
- **A bracket of digits is only junk when it is a track number, a quality tag or a chord.** Calling
  every number a tag deleted "(1861)", "(Take 3)", "[ASOT 593]" and "(1992 Demo)" from titles; a
  single letter is not a chord either ("Mutate(d)", "Sky High McKay(e)").

Deliberately *not* changed: "311 Music" stays "311 Music" for an artist whose own account is
"311 Music". Cutting a two-word name down to one word looked like a +142-row win on the failure dump,
but the same rule takes "Alternative TV" to "Alternative", "TM NETWORK" to "TM", "Alstroemeria
Records" to "Alstroemeria" and "Julia Channel" to "Julia" — accounts and acts are spelled the same way,
so the class is a coin flip and `kept.size > 2` is the honest guard. Those names stay correct through
the release credit and the dash instead.

## What changed

- **The credit is a list.** `ParseResult`, `ScrobbleIdentity` and `ScrobbleTrack` carry
  `artistCredits: List<String>` in credit order; `artist` is the rendered display string derived
  from it. The payload layer chooses per service: Last.fm / Libre.fm send the **first act only** as
  `artist[0]` (a credit list is a string no artist page owns), ListenBrainz keeps `artist_name` as
  the joined string and sends `artist_mbids` for **every** credit whose acts have ids — collected
  per act by the dialogue's spelling step, not only after a full recording verdict. `artist_names`
  is not sent: the server validates no such field and reads nothing of it.
- **Featured acts move only when the title itself typed it.** A `feat.` marker in the plain text of
  the act credit ("Noisia ft. Foreign Beggars - Song") moves the guest into the artist field as
  "Noisia feat. Foreign Beggars". A bracket that merely names a guest — "Cardigan (feat. Lil Durk)"
  — stays in the title, the way MusicBrainz files such a recording (1 704 label rows, all with the
  feat. parenthetical in the gold title). `DATASET_FORMAT.md` was contradicting this; it now says so.
- **The double-weighting is fixed.** `Hypothesis.features` now carries raw indicator values and the
  weights are applied once, at the sum, so a fitted table is shippable coefficients rather than
  ratios against the hand-set table. The info sheet multiplies back for display.
- **The fit is aimed at what ships.** `ScrobbleEvalTest` labels a row with the reading whose
  *rendered artist credit* (as a set) equals the gold credit, streaming the full 1.4 M-row file in
  one pass. Fitted on 944 290 rows (1 179 970 labelled), held out 20 000: rank-1 99.71 % hand-set →
  **99.96 %** fitted, and end to end on the full held-out split the fitted table gains +0.4 pp artist
  and +0.3 pp title over the hand-set table. The table is written to `labels/weights.tsv` with all
  20 keys; the bundled asset still ships `weights: {}` (re-mine with `SCROBBLE_FITTED_WEIGHTS` to
  put it in the APK). See `weights-v4-fit.txt`.
- **Harnesses read the fitted table.** `RealTitlesEvalTest` and `BundledModelTest` no longer ignore
  a table from the artifact or `SCROBBLE_WEIGHTS_IN`, and the model miner drops weight keys the
  parser does not score.

## What the services receive

`ScrobblePayloadTest` pins every field: Last.fm / Libre.fm get `artist[0]` = first act of the
credit (plus the usual signed fields), ListenBrainz gets the joined `artist_name` and
`additional_info.artist_mbids` whenever the credit's acts have ids — with or without a
`recording_mbid`.

## Still open

- Orientation is nearly saturated (99.7 % rank-1 even hand-set). The remaining artist-field errors
  on the full split are not orientation errors: "took the account" 1 197, "lost a credit" 582,
  "refused the account" 485, "picked the wrong side" 340. They live in ownership and rendering.
- **The labeller.** Unchanged and still deferred; `tools/scrobble-labeller/TRAINING.md` has its bar.

---

# Smart scrobbling, v3

What changed in this pass, what it measured, and what is deliberately left undone. The numbers live
next to this file: `eval-v3-final.txt` is the parser on held-out MusicBrainz rows, `weights-v3-fit.txt`
is the weight fit and why it does not ship, and `eval-v1-legacy-rules.txt` / `eval-v2-final.txt` are
the passes it is compared against.

## Where it stands

| measurement (25 003 held-out MusicBrainz recordings) | v2, shipped | v3 |
|---|---|---|
| artist field exact | 97.9 % | **98.9 %** |
| title exact | 97.7 % | **99.1 %** |
| both exact | 96.3 % | **98.4 %** |
| — the same rows with smart scrobbling off | 62.5 % / 3.8 % | unchanged |

## The parser changes, each aimed at a measured bucket

Every fix below came from the failure dump rather than from a hunch: the harness writes every wrong
row with its reasons (`SCROBBLE_FAILURES`), the buckets were counted, and only the ones that paid were
kept.

| mistake it fixes | what the parser does now |
|---|---|
| the dash read the wrong way round when the account is the remixer | a version bracket that names the account says which side is the song — unless the release credit already names that side (`bracketNamesUploader`) |
| a version chain stole an act's own upload | a chain on an act's own account is a mix of *their* record: the act keeps the artist field |
| "and" became an ampersand | `and` is a word in real names ("Siouxsie and the Banshees"); only stylised separators become `&` |
| "(Exclusive Remix)", "(Promo Only clean Edit)", "(Grid Master Mix)" were thrown away as promo | a bracket that names a version is read as a version before anything calls it junk |
| a medley was rewritten with dashes | the separators the uploader typed are kept ("Dissident / Why Go / Deep") |
| "feat. God" out of "(A Deal with God)" | "with" and "w/" no longer introduce a featured act |
| a real name lost its last word ("THE VELVET") | a mined decoration is only cut when nothing corroborates the name as typed |
| quoted retitles and nicknames disappeared | the version keeps the name the catalogue spells it with |
| a crash on Turkish "İ" | version words are matched case-insensitively on the text as typed; a lowercase can change a string's length |

## The dialogue with MusicBrainz

`MusicBrainzDialogue` is now nine steps instead of six, and it can disagree with the parser rather
than only confirm it:

1. ISRC (exact), 2. the act and the song, 3. **the reading the parser rejected**, when it lost by a
   whisker, 4. the song alone, re-ranked against every reading, 5. the act alone, 6. the upload as
   typed, 7. the version as a whole, 8. the first credit of a credit list, 9. **the spelling of each
   act** of the credit, for the uploads no recording settled.

The re-ranker gained the evidence that was missing: a candidate whose artist *is* the version maker is
the mix and not the record, a candidate carrying a different version word is a different take, and the
catalogue's own length has to agree with the file that is playing. The budget is still six requests and
three seconds, and both are now measured: under the shipped deadline about three questions fit, which
is why the step order matters more than the step count.

The whole conversation is testable offline: `MbCatalogue` is an interface, the clock is injected, and
`MusicBrainzDialogueTest` runs fourteen scripted conversations covering the budget, the deadline, the
version-maker refusal, a different take, a rejected reading that wins, the credit-list step, and the
spelling of a credit's acts.

Step 9 is the one that cannot change what a scrobble says beyond its letters: each act of the credit is
asked about on its own, the separators the uploader typed are kept verbatim, and an act the catalogue
does not know keeps what was written. A credit naming one act is already answered by step 5, so the
step is felt on credit lists, and it is spent from the same six requests and three seconds as
everything else — which, under the shipped deadline, usually means it gets no request at all.

## What the services receive

`ScrobblePayloadTest` pins every field of every submission against a recording transport:

- Last.fm and Libre.fm: `method`, `api_key`, `format`, `sk`, `artist[0]`, `track[0]`, `timestamp[0]`,
  `duration[0]`, `album[0]`, `mbid[0]`, and an `api_sig` this test recomputes independently.
- ListenBrainz: `listen_type` (`single` / `playing_now` / **`import`** for a retried listen),
  `listened_at` only when the listen is not "now", `artist_name`, `track_name`, `release_name`,
  and `additional_info` with `duration_ms`, `isrc`, **`recording_mbid`**, **`artist_mbids`** (one per
  act on the credit, in credit order), `submission_client`.
- MusicBrainz: the Lucene query, `fmt=json`, `inc=artist-credits`, and a client string with a contact.

The fields that were genuinely missing and are now sent are the recording MBID (parsed from the
lookup, kept in the lookup cache, carried on the identity, submitted to all three), the credit's
`artist_mbids` — without which a service can only see one unparsed artist string — and ListenBrainz'
`import` type for listens handed over late.

An MBID is a UUID: 36 characters, 8-4-4-4-12, hex, written in lower case by MusicBrainz. Every id the
client parses is checked against that shape, so a malformed one is dropped rather than submitted.

The catalogue is now asked whenever it can add something: an ISRC (which names the recording exactly),
a reading too thin to stand on its own, or a credit listing several acts. A confident reading of a
single act is still taken as final.

## The player's info sheet

The trace is part of the details sheet, so it is written in the sheet's own table: `Scrobbling`,
`Smart scrobbling`, `Title`, `Artists (n)`, `Version`, and one `Manual edit` row that opens the
correction dialog. Below it, two blocks:

1. **Timeline** — a rail from `norppa` (with the word for its confidence) through one step per piece
   of the upload title the parser used, to `MusicBrainz`, which is always the end: the recording when it
   named one, a live wave while it is being asked, `no verdict` when it was not needed. The steps come
   from the parser (`ParseResult.chunks`), so the player and the log tell the same story.
2. **Weight graph** — every weight the winning reading was scored with, heaviest first, as diverging
   bars from a centre axis: right for evidence that argued for this reading, left for evidence against
   it, with the net score above and the numbers beside the bars.

The settings screen keeps its behaviour and gains cards: an `OutlinedCard` per service with an M3
`ListItem`, a status dot (working, refused, not set up) and the same switch, which still opens the setup
when the service was never connected.

## Still open

- **A fitted weight table.** The fit is honest now (Adagrad, a held-out split, the hand-set table
  scored beside it) and it wins its own objective by 3.4 pp — but it loses 1.0 pp of whole scrobbles,
  because that objective is the dash direction and what ships is the artist field. See
  `weights-v3-fit.txt`. Fitting has to happen on the outgoing scrobble, which means rendering each
  hypothesis through the ownership rules first.
- **The labeller.** Unchanged and still deferred; `tools/scrobble-labeller/TRAINING.md` has its bar.
- **The music state, in the rail.** The timeline says what the parser read and whether the catalogue
  was asked; it does not yet show which step the *audio* disagreed with.

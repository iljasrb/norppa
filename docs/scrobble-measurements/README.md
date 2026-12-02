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

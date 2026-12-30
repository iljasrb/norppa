#!/usr/bin/env python3
"""Mine the artist vocabulary the parser recognises, from the MusicBrainz canonical dump.

The shipped model already carries a few hundred names mined from public SoundCloud charts. That is
enough to strip promo words and to spot a few accounts, but not enough to answer the question the
parser actually asks — "is this side of the dash a real act?" — for the long tail.

This walks the same canonical dump as `mb_versions.py`. A credit with one artist id is one act and is
taken whole ("Lil Nas X", "Earth, Wind & Fire"); only a credit of several acts is split. A name counts
when several *different* credits carry it, or when the act has a body of recordings of its own: bands
that never share a credit ("Fleetwood Mac") would otherwise be missing. A name that is far more often a
song title ("Smile", "Clarity") is left out, because it would turn titles around.

    python3 mb_vocabulary.py canonical/canonical_musicbrainz_data.csv out.tsv --min 3 --recordings 100

Output is `count<TAB>name`, most frequent first: a few megabytes of text that the Kotlin miner then
folds, filters and ships as a asset of about 1 MB.
"""
import argparse, collections, csv, re, sys

SPLIT_ACT = re.compile(r"\s*(?:,|;|&|\+|(?<=\s)x(?=\s)|×|/|"
                       r"\b(?:featuring|feat|ft|vs)\b\.?|\bb2b\b)\s*", re.I)
BAD = re.compile(r"^(?:various artists|unknown artist|traditional|anonymous|\[unknown\])$", re.I)
# A name needs letters, and none of these are names at all.
JUNK = re.compile(r"\b(?:records?|recordings?|music|official|label|productions?|entertainment|"
                  r"various|unknown|soundtrack|theme|untitled|silence)\b", re.I)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("csv")
    ap.add_argument("out")
    ap.add_argument("--min", type=int, default=3, help="different credits a name must appear in")
    ap.add_argument("--recordings", type=int, default=100, help="or recordings an act must have alone")
    ap.add_argument("--top", type=int, default=120000)
    args = ap.parse_args()

    # A name is counted once per artist credit, not once per row: a release with thirty tracks would
    # otherwise make its act look thirty times as common as one with a single track.
    counted = collections.Counter()
    evaluated = set()
    recordings = collections.Counter()
    songs = collections.Counter()
    seen = 0
    with open(args.csv, encoding="utf-8", errors="replace", newline="") as handle:
        for row in csv.DictReader(handle):
            seen += 1
            credit_id = row["artist_credit_id"]
            name = (row["artist_credit_name"] or "").strip()
            alone = "," not in (row["artist_mbids"] or "")
            songs[row["recording_name"].strip().lower()] += 1
            if alone:
                recordings[name] += 1
            if credit_id in evaluated:
                continue
            evaluated.add(credit_id)
            for part in [name] if alone else SPLIT_ACT.split(name):
                part = part.strip()
                if 2 <= len(part) <= 80:
                    counted[part] += 1
            if len(evaluated) % 500000 == 0:
                print(f"  {seen:,} rows, {len(evaluated):,} credits", file=sys.stderr, flush=True)

    def is_act(name, credits):
        own, as_song = recordings[name], songs[name.lower()]
        if as_song >= 20 and as_song > 10 * max(own, 1):
            return False
        return credits >= args.min or (own >= args.recordings and as_song <= own / 10)

    kept = [(n, c) for n, c in counted.items()
            if is_act(n, c) and not BAD.match(n) and not JUNK.search(n)
            and re.search(r"[^\W\d_]", n)]
    kept.sort(key=lambda pair: (-max(pair[1], recordings[pair[0]] // 10), pair[0]))
    kept = kept[: args.top]
    with open(args.out, "w", encoding="utf-8") as out:
        for name, count in kept:
            out.write(f"{count}\t{name}\n")
    print(f"rows {seen:,}  credits {len(evaluated):,}  names {len(counted):,}  "
          f"kept {len(kept):,} -> {args.out}", file=sys.stderr)


if __name__ == "__main__":
    main()

#!/usr/bin/env python3
"""Mine the artist vocabulary the parser recognises, from the MusicBrainz canonical dump.

The shipped model already carries a few hundred names mined from public SoundCloud charts. That is
enough to strip promo words and to spot a few accounts, but not enough to answer the question the
parser actually asks — "is this side of the dash a real act?" — for the long tail.

This walks the same canonical dump as `mb_versions.py` and counts how many *different* artist credits
carry each name. A name that only ever appears in one credit is the kind of thing that gets mined by
accident (a genre word, a misspelling, a one-off alias), so the count is the filter.

    python3 mb_vocabulary.py canonical/canonical_musicbrainz_data.csv out.tsv --min 3 --top 120000

Output is `count<TAB>name`, most frequent first: a few megabytes of text that the Kotlin miner then
folds, filters and ships as a <=1 MB asset.
"""
import argparse, collections, csv, re, sys

SPLIT_ACT = re.compile(r"\s*(?:,|;|&|\+|\bx\b|×|/|\bfeat\.?\b|\bft\.?\b|\bvs\.?\b|\bb2b\b)\s*", re.I)
BAD = re.compile(r"^(?:various artists|unknown artist|traditional|anonymous|\[unknown\])$", re.I)
# A name needs letters, and none of these are names at all.
JUNK = re.compile(r"\b(?:records?|recordings?|music|official|label|productions?|entertainment|"
                  r"various|unknown|soundtrack|theme|untitled|silence)\b", re.I)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("csv")
    ap.add_argument("out")
    ap.add_argument("--min", type=int, default=3, help="different credits a name must appear in")
    ap.add_argument("--top", type=int, default=120000)
    args = ap.parse_args()

    # A name is counted once per artist credit, not once per row: a release with thirty tracks would
    # otherwise make its act look thirty times as common as one with a single track.
    counted = collections.Counter()
    evaluated = set()
    seen = 0
    with open(args.csv, encoding="utf-8", errors="replace", newline="") as handle:
        for row in csv.DictReader(handle):
            seen += 1
            credit_id = row["artist_credit_id"]
            if credit_id in evaluated:
                continue
            evaluated.add(credit_id)
            for part in SPLIT_ACT.split(row["artist_credit_name"] or ""):
                part = part.strip()
                if 2 <= len(part) <= 80:
                    counted[part] += 1
            if len(evaluated) % 500000 == 0:
                print(f"  {seen:,} rows, {len(evaluated):,} credits", file=sys.stderr, flush=True)

    kept = [(n, c) for n, c in counted.items()
            if c >= args.min and not BAD.match(n) and not JUNK.search(n)
            and re.search(r"[^\W\d_]", n)]
    kept.sort(key=lambda pair: (-pair[1], pair[0]))
    kept = kept[: args.top]
    with open(args.out, "w", encoding="utf-8") as out:
        for name, count in kept:
            out.write(f"{count}\t{name}\n")
    print(f"rows {seen:,}  credits {len(evaluated):,}  names {len(counted):,}  "
          f"kept {len(kept):,} -> {args.out}", file=sys.stderr)


if __name__ == "__main__":
    NAMES = collections.Counter()
    main()

"""Count the words that MusicBrainz song titles use.

The artist vocabulary mined from the canonical dump has a weakness: the names in it are names, but
some of them are also ordinary words — "Symphony", "Night", "Love" are bands and also song titles.
A title like `Beethoven - Symphony (RVNS Mashup)` then looks like it names "Symphony" as the act,
because the model has heard of it.

So the same dump is read a second way: every word on the song side of every recording title, counted.
The miner refuses a one-word artist name that is also a very common title word, and keeps two-word
names whatever they say — "London Symphony Orchestra" is specific, "Symphony" is not.

Writes `count<TAB>word`, most frequent first, which is what the miner's SCROBBLE_MB_WORDS expects.
"""

import argparse
import collections
import json
import re
import sys

WORD = re.compile(r"[a-z0-9']+")


def fold(text):
    text = text.lower()
    for src, dst in (("ø", "o"), ("æ", "ae"), ("ß", "ss"), ("ł", "l"), ("đ", "d")):
        text = text.replace(src, dst)
    return WORD.findall(text)


def song_side(title):
    """The part of a `Act - Song` title that is the song, or the whole title when there is no dash."""
    parts = re.split(r"\s+[-\u2013\u2014]\s+", title, maxsplit=1)
    return parts[1] if len(parts) == 2 else title


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("labels", help="mb_version.jsonl from mb_versions.py")
    parser.add_argument("out", help="where to write count<TAB>word")
    parser.add_argument("--min-count", type=int, default=1)
    args = parser.parse_args()

    counts = collections.Counter()
    rows = 0
    with open(args.labels, encoding="utf-8", errors="replace") as handle:
        for line in handle:
            line = line.strip()
            if not line:
                continue
            try:
                row = json.loads(line)
            except ValueError:
                continue
            title = (row.get("input") or {}).get("title") or ""
            if not title:
                continue
            rows += 1
            counts.update(set(fold(song_side(title))))

    with open(args.out, "w", encoding="utf-8") as handle:
        for word, count in counts.most_common():
            if count < args.min_count:
                break
            handle.write(f"{count}\t{word}\n")

    print(f"{rows} titles -> {len(counts)} distinct words -> {args.out}", file=sys.stderr)


if __name__ == "__main__":
    main()

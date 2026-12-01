#!/usr/bin/env python3
"""Turn the MusicBrainz-derived labels into token-classification rows for the optional labeller.

The shipped model answers "is this name a name?" with a vocabulary. A tagger answers the same question
from the *shape* of the words, so it covers names no vocabulary has ever mined — which is the tail the
hybrid engine misses.

This does not invent labels: every row comes from a recording whose artist credit MusicBrainz already
decided. Only the *alignment* between that answer and the messy upload string is computed here.

    python3 build_dataset.py labels/mb_version.jsonl out/ [--limit 250000]

Labels (BIO): ART act name, EDITOR version maker, TITLE the song, VERSION a version word, JUNK promo
debris, OTHER anything else (separators, featured markers, unknown text).
"""
import argparse, json, os, random, re, sys

VERSION_WORDS = {
    "remix", "rmx", "remixed", "edit", "re-edit", "reedit", "bootleg", "vip", "flip", "refix",
    "rework", "re-work", "mashup", "mash-up", "blend", "dub", "mix", "extended", "radio", "club",
    "original", "instrumental", "acapella", "a", "cappella", "live", "acoustic", "remaster",
    "remastered", "demo", "reprise", "cover", "version", "ver", "sped", "slowed", "nightcore",
    "megamix", "inst", "orig", "v.i.p",
}
JUNK = re.compile(
    r"free\s*dl|free\s*download|out\s*now|premiere|exclusive|promo|hq|320|wav|mp3|flac|buy\s*now|"
    r"bandcamp|stream\s*now|available\s*now|download|must\s*listen|listen\s*now|new\s*release|"
    r"official\s*(audio|video|visuali[sz]er)|lyrics?\s*video|music\s*video|visuali[sz]er|"
    r"for\s*promotional\s*use|not\s*for\s*sale|follow|repost|support(ed)?\s*by|\d{2,3}\s*kbps",
    re.I,
)
BRACKET = re.compile(r"\([^()]*\)|\[[^\]]*\]|\{[^}]*\}|【[^】]*】")
SPLIT_ACT = re.compile(r"\s*(?:,|;|&|\+|\bx\b|×|/|\bfeat\.?\b|\bft\.?\b|\bvs\.?\b|\bb2b\b)\s*", re.I)
DASH = re.compile(r"\s+[-–—|]\s+")


def fold(text):
    import unicodedata
    text = unicodedata.normalize("NFD", text.lower())
    text = "".join(c for c in text if not unicodedata.combining(c))
    return " ".join(SPLIT_ACT.sub(" ", re.sub(r"[^\w\s]", " ", text)).split())


def credits(text):
    return {fold(p) for p in SPLIT_ACT.split(text) if p.strip()}


def word_labels(words, gold, uploader):
    """One label per whitespace token, decided by character span so brackets stay brackets."""
    joined = " ".join(words)
    spans, cursor = [], 0
    for word in words:
        at = joined.find(word, cursor)
        spans.append((at, at + len(word)))
        cursor = at + len(word)
    brackets = [(m.start(), m.end(), m.group(0)) for m in BRACKET.finditer(joined)]
    sides, cursor = [], 0
    for part in DASH.split(joined):
        at = joined.find(part, cursor)
        sides.append((at, at + len(part)))
        cursor = at + len(part)

    base = fold(gold["base_title"])
    primary = {fold(p) for p in gold.get("primary_artists", [])}
    makers = {fold(m) for m in gold.get("version_artists", [])}

    labels = []
    for (start, end), word in zip(spans, words):
        inside = next((raw for (bs, be, raw) in brackets if start >= bs and end <= be), None)
        bare = word.lower().strip("()[]{}.,;:")
        if inside is not None:
            inner = inside[1:-1]
            if JUNK.search(inner):
                labels.append("JUNK")
            elif bare in VERSION_WORDS:
                labels.append("VERSION")
            elif makers:
                labels.append("EDITOR")
            else:
                labels.append("OTHER")
            continue
        side = next((s for s in sides if start >= s[0] and end <= s[1]), None)
        labelled = "OTHER"
        if side is not None:
            text = joined[side[0]:side[1]]
            folded = fold(text)
            if folded and (folded == base or (base and (base in folded or folded in base))):
                labelled = "TITLE"
            elif folded and (folded in primary or primary & credits(text)):
                labelled = "ART"
        labels.append(labelled)
    return labels


def swap_sides(words, labels):
    """The same upload written the other way round: "Title (X Remix) - Artist".

    Reading the words is the whole point of the labeller, and an unbalanced corpus teaches the
    opposite: that the title follows the dash. Swapping half of the act-first rows leaves the words as
    the only thing that predicts a label, which is exactly what the engine needs from it.
    """
    dash = next((i for i, word in enumerate(words) if word in ("-", "–", "—", "|")), None)
    if dash is None or dash == 0 or dash == len(words) - 1:
        return None
    left = list(zip(words[:dash], labels[:dash]))
    right = list(zip(words[dash + 1 :], labels[dash + 1 :]))

    # The words move; their roles travel with them. The title is still the title.
    swapped = right + [(words[dash], "OTHER")] + left
    return [w for w, _ in swapped], [l for _, l in swapped]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("labels")
    ap.add_argument("outdir")
    ap.add_argument("--limit", type=int, default=250_000)
    args = ap.parse_args()
    os.makedirs(args.outdir, exist_ok=True)

    kept = {"train": 0, "test": 0}
    files = {split: open(os.path.join(args.outdir, split + ".jsonl"), "w") for split in ("train", "test")}
    with open(args.labels, encoding="utf-8") as handle:
        for line in handle:
            if sum(kept.values()) >= args.limit:
                break
            try:
                row = json.loads(line)
            except json.JSONDecodeError:
                continue
            title = row["input"]["title"]
            words = title.split()
            if not 2 <= len(words) <= 48:
                continue
            labels = word_labels(words, row["gold"], row["input"].get("uploader") or "")
            if "ART" not in labels or "TITLE" not in labels:
                continue
            # Half of the act-first rows are written the other way round, so the corpus as a whole has
            # no positional tell and the model has to read the words.
            first_art = labels.index("ART")
            first_title = labels.index("TITLE")
            if first_art < first_title and random.random() < 0.5:
                swapped = swap_sides(words, labels)
                if swapped is not None:
                    words, labels = swapped
                    title = " ".join(words)
            split = row.get("split") if row.get("split") in files else "train"
            files[split].write(json.dumps({"tokens": words, "labels": labels,
                                           "title": title}, ensure_ascii=False) + "\n")
            kept[split] += 1
    for handle in files.values():
        handle.close()
    print(f"train {kept['train']:,}  test {kept['test']:,} -> {args.outdir}", file=sys.stderr)


if __name__ == "__main__":
    main()

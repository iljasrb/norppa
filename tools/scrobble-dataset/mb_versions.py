#!/usr/bin/env python3
"""Turn the MusicBrainz canonical dump into labelled edit/remix examples.

The canonical dump (data.metabrainz.org/pub/musicbrainz/canonical_data/) is one CSV row per
(recording, artist credit, release): id, artist_credit_id, artist_mbids, artist_credit_name,
release_mbid, release_name, recording_mbid, recording_name, combined_lookup, score. Around 30 M
rows, of which ~7% carry a version word in the recording title.

Those rows are the ground truth this project cannot get anywhere else: MusicBrainz already decided
that "Stigma (Mefjus Remix)" is *Noisia's* recording and that Mefjus is the remixer. The labels are
therefore real, and they are the labels the scrobble wants.

    python3 mb_versions.py canonical/canonical_musicbrainz_data.csv out.jsonl [--limit N]

Output is the JSONL of DATASET_FORMAT.md: input.title is a SoundCloud-shaped upload synthesised from
the canonical pair (see make_input), gold is the canonical answer.
"""
import argparse, csv, json, random, re, sys

VERSION = re.compile(
    r"""\(\s*(?P<inner>[^()]{1,80}?)\s*\)\s*$""", re.X)
HEADS = {
    "remix": "Remix", "rmx": "Remix", "remixed": "Remix",
    "edit": "Edit", "re-edit": "Edit", "reedit": "Edit",
    "bootleg": "Bootleg", "vip": "VIP", "vip mix": "VIP",
    "flip": "Flip", "refix": "Refix", "rework": "Rework", "re-work": "Rework",
    "mashup": "Mashup", "mash-up": "Mashup", "mash up": "Mashup", "blend": "Blend",
    "dub": "Dub", "dub mix": "Dub",
    "extended mix": "Extended Mix", "extended": "Extended Mix",
    "radio edit": "Radio Edit", "radio mix": "Radio Edit",
    "club mix": "Club Mix", "original mix": "Original Mix", "instrumental": "Instrumental",
    "acapella": "Acapella", "a cappella": "Acapella", "live": "Live", "acoustic": "Acoustic",
    "remaster": "Remastered", "remastered": "Remastered", "demo": "Demo", "reprise": "Reprise",
    "cover": "Cover", "sped up": "Sped Up", "slowed": "Slowed", "nightcore": "Nightcore",
}
MODIFIER_ONLY = {
    "extended", "radio", "club", "original", "instrumental", "acoustic", "live", "acapella",
    "a cappella", "demo", "dub", "vip", "clean", "dirty", "explicit", "continuous", "short",
    "long", "full", "album", "single", "version", "mix", "remix", "remaster", "remastered",
    "digital", "mono", "stereo", "main", "bonus", "deluxe",
}
SPLIT_ACT = re.compile(r"\s*(?:,|;|&|\+|\bx\b|×|/|\bfeat\.?\b|\bft\.?\b|\bvs\.?\b|\bb2b\b)\s*",
                       re.I)
JUNK_TAIL = re.compile(r"\s*[\[\(](?:free\s*dl|free\s*download|out now|premiere)[\]\)]\s*", re.I)


def split_credits(name):
    return [p.strip() for p in SPLIT_ACT.split(name) if p.strip()]


def read_version(title):
    """(base_title, canonical_type, makers) for a trailing version bracket, else None."""
    match = VERSION.search(title)
    if not match:
        return None
    inner = match.group("inner").strip()
    low = inner.lower()
    head = None
    for phrase in sorted(HEADS, key=len, reverse=True):
        if re.search(r"(?:^|\s)" + re.escape(phrase) + r"$", low) or low == phrase:
            head = phrase
            break
    if head is None:
        return None
    canon = HEADS[head]
    cut = low.rfind(head)
    makers = [m for m in split_credits(inner[:cut].strip(" -–—:,")) if m]
    if not makers:
        return title[: match.start()].strip(), canon, []
    if all(w in MODIFIER_ONLY for m in makers for w in m.lower().split()):
        return title[: match.start()].strip(), canon, []
    return title[: match.start()].strip(), canon, makers


def version_credit(makers, canon):
    return "(" + ((" & ".join(makers) + " ") if makers else "") + canon + ")"


def gold_for(recording_name, artist_credit_name):
    """The scrobble this recording should produce, or None when the title is not a clean case."""
    read = read_version(recording_name)
    if read is None:
        return None
    base, canon, makers = read
    if not base or "(" in base and not base.endswith(")"):
        return None
    primary = split_credits(artist_credit_name)
    if not primary or any(p.lower() in ("various artists", "unknown artist") for p in primary):
        return None
    # Ownership follows the app's convention: an uncleared version belongs to whoever made it.
    uncleared = canon in ("Bootleg", "Mashup", "Blend", "Flip")
    owner = makers if (uncleared and makers) else primary
    return {
        "artist": " & ".join(owner),
        "title": base + " " + version_credit(makers, canon),
        "version_type": canon.lower(),
        "version_artists": makers,
        "primary_artists": primary,
        "base_title": base,
    }


def make_input(recording_name, artist_credit_name, rng):
    """A SoundCloud-shaped upload for a canonical pair: dash orientation, junk, casing, credit list."""
    read = read_version(recording_name)
    base, canon, makers = read
    primary = split_credits(artist_credit_name)
    artist_text = " & ".join(primary)
    version_text = version_credit(makers, canon)
    style = rng.random()
    if style < 0.62:
        title = f"{artist_text} - {base} {version_text}"
    elif style < 0.74:
        title = f"{base} {version_text} - {artist_text}"
    elif style < 0.86:
        title = f"{artist_text.upper()} - {base.upper()} {version_text.upper()}"
    elif style < 0.94:
        title = f"{artist_text} - {base} {version_text} [FREE DL]"
    else:
        title = f"{base} {version_text}"
    # The uploader is the act most of the time, the version maker sometimes, a channel now and then.
    roll = rng.random()
    if makers and roll < 0.45:
        uploader = " & ".join(makers)
    elif roll < 0.85:
        uploader = primary[0]
    else:
        uploader = primary[0] + " Music"
    # A third of real uploads carry no publisher metadata at all, so the parser has to work without it.
    publisher = artist_text if rng.random() > 0.35 else None
    return {"title": title, "uploader": uploader, "publisher_artist": publisher,
            "album": None, "genre": None}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("csv")
    ap.add_argument("out")
    ap.add_argument("--limit", type=int, default=0)
    ap.add_argument("--seed", type=int, default=7)
    args = ap.parse_args()
    rng = random.Random(args.seed)

    kept = dropped = seen = 0
    with open(args.csv, encoding="utf-8", errors="replace", newline="") as handle, \
            open(args.out, "w", encoding="utf-8") as out:
        for row in csv.DictReader(handle):
            seen += 1
            gold = gold_for(row["recording_name"] or "", row["artist_credit_name"] or "")
            if gold is None:
                dropped += 1
                continue
            # Split by artist credit, so no act is in both halves of the dataset.
            bucket = int(row["artist_credit_id"] or 0) % 10
            out.write(json.dumps({
                "id": "mb:" + row["recording_mbid"],
                "source": "mb",
                "split": "train" if bucket else "test",
                "input": make_input(row["recording_name"], row["artist_credit_name"], rng),
                "gold": gold,
            }, ensure_ascii=False) + "\n")
            kept += 1
            if kept % 200000 == 0:
                print(f"  {seen:,} rows, {kept:,} kept", flush=True)
            if args.limit and kept >= args.limit:
                break
    print(f"rows {seen:,}  kept {kept:,}  dropped {dropped:,}  -> {args.out}", file=sys.stderr)


if __name__ == "__main__":
    main()

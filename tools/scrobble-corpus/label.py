#!/usr/bin/env python3
"""Label public uploads with what a catalogue files under their ISRC, for CatalogueLabelsEvalTest.

    python3 fetch.py corpus.json
    python3 label.py corpus.json gold.jsonl [how many, default 2600]

Reads only the public tracks fetch.py collected and asks Deezer's open API about their ISRCs, below
its limit of 50 requests in five seconds. 2,600 tracks take about ten minutes and label about 1,500.
"""
import concurrent.futures, json, random, sys, time, urllib.parse, urllib.request

rows = [t for t in json.load(open(sys.argv[1])) if (t.get("publisher_metadata") or {}).get("isrc")]
random.Random(5).shuffle(rows)
rows = rows[:int(sys.argv[3]) if len(sys.argv) > 3 else 2600]


def label(track):
    meta = track["publisher_metadata"]
    url = "https://api.deezer.com/track/isrc:" + urllib.parse.quote(meta["isrc"].strip())
    for _ in range(4):
        try:
            with urllib.request.urlopen(url, timeout=15) as answer:
                found = json.load(answer)
        except Exception:
            time.sleep(1)
            continue
        if found.get("error", {}).get("code") == 4:  # over the limit
            time.sleep(5)
            continue
        if "id" not in found:
            return None
        return {
            "id": track["id"], "title": track["title"], "uploader": track["user"]["username"],
            "publisher": meta.get("artist"), "album": meta.get("album_title"),
            "release_title": meta.get("release_title"), "genre": track.get("genre"),
            "duration": track.get("duration") or 0,
            "g": {
                "title": found["title"], "artist": found["artist"]["name"], "dur": found["duration"],
                "contrib": [[c["name"], c["role"]] for c in found.get("contributors", [])],
            },
        }


kept = 0
with open(sys.argv[2], "w") as out, concurrent.futures.ThreadPoolExecutor(5) as pool:
    for at in range(0, len(rows), 45):
        started = time.time()
        for row in pool.map(label, rows[at:at + 45]):
            if row:
                out.write(json.dumps(row, ensure_ascii=False) + "\n")
                kept += 1
        out.flush()
        time.sleep(max(0, 5.2 - (time.time() - started)))
print(f"{kept} of {len(rows)} labelled")

#!/usr/bin/env python3
"""Harvest a corpus of public SoundCloud tracks for the shipped scrobble model.

Anonymous on purpose: no OAuth token, no cookies, no likes, no playlists, no account of any kind.
Only public charts, public search results and public artist pages, reduced to the fields the rules
learn from and are measured on.

    python3 fetch.py corpus.json          # ~30k tracks, a few minutes, then:
    SCROBBLE_CORPUS=corpus.json ./gradlew :app:testDebugUnitTest \
        --tests 'app.norppa.data.scrobble.ScrobbleModelMiner'

Resumable: every 2000 new tracks rewrites the output file, and a restart picks it up.
"""
import collections, json, os, time, urllib.parse, urllib.request

CID = "QhVEWrrJKvW4uSU5u5EoI0FTXYUGzy5k"      # the public web player's client_id, not a user credential
UA = ("Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) "
      "Chrome/131.0.0.0 Safari/537.36")
BASE = "https://api-v2.soundcloud.com"
OUT = os.environ.get("SCROBBLE_CORPUS", "corpus.json")
TARGET = int(os.environ.get("SCROBBLE_TARGET", "30000"))

KEYWORDS = [
    "pop", "hip hop", "rap", "r&b", "rock", "indie", "electronic", "house", "techno", "trance",
    "drum and bass", "dubstep", "trap", "ambient", "lofi", "jazz", "funk", "soul", "reggae",
    "metal", "punk", "disco", "edm", "afrobeat", "latin", "classical", "piano", "guitar",
    "uptempo", "rawstyle", "hardstyle", "frenchcore", "hardcore", "gabber", "speedcore",
    "phonk", "drift phonk", "brazilian phonk", "makina", "jumpstyle", "hard techno", "schranz",
    "mashup", "bootleg", "remix", "nightcore", "breakcore", "jungle", "acid", "psytrance",
    "hands up", "hyperpop", "edit", "vip mix", "slowed reverb", "sped up", "throwback",
    "beat", "instrumental", "cover", "live", "mixtape", "dub", "remix 2026", "hard groove",
    "euphoric", "raw", "terror", "uptempo remix", "edit pack", "unreleased",
]

tracks = {}
if os.path.exists(OUT):
    for row in json.load(open(OUT)):
        tracks[row["id"]] = row
    print(f"resumed with {len(tracks)}", flush=True)

def save():
    json.dump(list(tracks.values()), open(OUT + ".tmp", "w"))
    os.replace(OUT + ".tmp", OUT)

def get(path, params, tries=4):
    url = BASE + path + "?" + urllib.parse.urlencode(params)
    for i in range(tries):
        req = urllib.request.Request(url, headers={
            "User-Agent": UA, "Accept": "application/json",
            "Origin": "https://soundcloud.com", "Referer": "https://soundcloud.com/",
            "X-SoundCloud-Client": CID,
        })
        try:
            with urllib.request.urlopen(req, timeout=40) as r:
                return json.loads(r.read())
        except Exception as e:
            print("  retry", e, flush=True)
            time.sleep(2 + 4 * i)
    return None

def slim(t):
    if not t or t.get("kind") != "track" or not t.get("id"):
        return None
    pm = t.get("publisher_metadata") or {}
    user = t.get("user") or {}
    if not user.get("username"):
        return None
    return {
        "id": t["id"], "title": t.get("title") or "",
        "user": {"id": user.get("id"), "username": user["username"]},
        "publisher_metadata": {k: pm.get(k) for k in ("artist", "album_title", "release_title", "isrc")}
            if pm.get("artist") or pm.get("album_title") or pm.get("isrc") else None,
        "genre": t.get("genre"), "duration": t.get("full_duration") or t.get("duration"),
    }

added_since_save = 0
def add(items, why):
    global added_since_save
    n = 0
    for it in items or []:
        row = slim(it)
        if row and row["id"] not in tracks:
            tracks[row["id"]] = row
            n += 1
    added_since_save += n
    if n:
        print(f"  +{n:<5} {why:<30} total {len(tracks)}", flush=True)
    if added_since_save >= 2000:
        save(); added_since_save = 0

for kind in ("trending", "top"):
    for offset in range(0, 1000, 200):
        d = get("/charts", {"kind": kind, "limit": 200, "offset": offset, "client_id": CID})
        if not d or not d.get("collection"):
            break
        add([c.get("track") for c in d["collection"]], f"charts/{kind} @{offset}")
        time.sleep(0.4)
        if len(tracks) >= TARGET:
            break

for kw in KEYWORDS:
    if len(tracks) >= TARGET:
        break
    d = get("/search/tracks", {"q": kw, "limit": 50, "client_id": CID})
    nxt = (d or {}).get("next_href")
    add((d or {}).get("collection"), f"search:{kw}")
    for page in range(6):
        if not nxt or len(tracks) >= TARGET:
            break
        url = nxt + "&client_id=" + CID
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "application/json"})
            with urllib.request.urlopen(req, timeout=40) as r:
                d = json.loads(r.read())
        except Exception as e:
            print("  retry next", e, flush=True)
            break
        nxt = d.get("next_href")
        add(d.get("collection"), f"search:{kw} p{page + 2}")
        time.sleep(0.35)

save()
print(f"after search: {len(tracks)}", flush=True)

counts = collections.Counter(t["user"]["id"] for t in tracks.values() if t["user"].get("id"))
for user_id, seen in counts.most_common(1500):
    if len(tracks) >= TARGET:
        break
    for offset in (0, 50):
        d = get(f"/users/{user_id}/tracks", {"limit": 50, "offset": offset, "client_id": CID})
        if not d:
            break
        add(d.get("collection"), f"user:{user_id} @{offset}")
        if len(d.get("collection") or []) < 50:
            break
        time.sleep(0.3)

save()
labelled = sum(1 for t in tracks.values() if (t.get("publisher_metadata") or {}).get("artist"))
print(f"DONE tracks={len(tracks)} labelled={labelled}", flush=True)

# Resuming the labeller

Everything the next session needs about the optional learned labeller: what it is for, where the data
is, how far it got, and the bar it has to clear before a byte of it reaches the app.

It is **not** part of the shipped algorithm. Smart scrobbling is complete without it: the parser, the
weights, the catalogue dialogue and the listener's corrections all ship today, and the accuracy
numbers quoted below are the deterministic engine's alone.

## Why it exists

The parser reads a title the way a person does: by knowing the shapes. What it cannot do is know that
one particular string is one particular act. That is what a labeller would add — a small model that
reads `title + uploader + publisher` and points at spans, as a *second opinion* the deterministic
engine can consult when its own reading is thin.

It is shipped as an optional download, if at all. The APK ships no ML runtime.

## The bar

A candidate is only worth offering when it clears all three, measured with
`SCROBBLE_LABELS` on the same held-out rows the parser is scored on:

| test | bar |
|---|---|
| artist field, independent sets (silver SoundCloud + trackparse fixtures) | **+2 pp** over the parser |
| artist field, MusicBrainz held-out | no regression (today 97.9 %) |
| size | int8 ONNX, ≤ 35 MB |

Below that it stays in the lab. A second opinion that is merely different is worse than none.

## Where the data is

All of it under `/home/ankha/datasets/norppa/`, none of it in the repository:

| path | what | size |
|---|---|---|
| `labels/mb_version.jsonl` | 1 396 467 labelled MusicBrainz recordings (train/test split inside) | 639 MB |
| `labels/mb_artists.tsv` | `count<TAB>name` artist vocabulary from the canonical dump | 1.7 MB |
| `labels/mb_titlewords.tsv` | `count<TAB>word` song-side words, from `mb_titlewords.py` | 3.4 MB |
| `labels/trackparse_version.jsonl` | 1 762 version-format fixtures | 0.9 MB |
| `labels/silver_sc.jsonl` | **479** real uploads verified against Deezer + MusicBrainz | 0.2 MB |
| `labels/silver_sc.evidence.jsonl` | the evidence row for each silver label | 0.1 MB |
| `labels/SILVER_REPORT.md` | how the silver set was built and its yield (16 % of 3 000) | — |
| `labeller/data/train.jsonl` | orientation-balanced labeller training set | 288 256 rows |
| `labeller/data/test.jsonl` | held-out labeller rows | 31 744 rows |
| `sc-corpus.json` | 40 009 public SoundCloud tracks the model is mined from | 60 MB |
| `canonical/canonical_musicbrainz_data.csv` | the full canonical dump, 30 M rows | 7.8 GB |
| `models/scrobble_model_v1.json` | the model that shipped before the rework, for `LegacyEvalTest` | 37 KB |
| `reports/` | every measurement quoted in this work, as text | — |

`reports/` is the audit trail: `eval-v1-legacy-rules.txt`, `eval-v2-before-pruning.txt`,
`eval-v2-after-word-pruning.txt`, `eval-v2-final.txt`, and the two ablations
(`ablation-source-rule-off.txt`, `ablation-take-word-trim-off.txt`).

## What was already done

- `build_dataset.py` ran over the MusicBrainz labels and wrote the balanced train/test JSONL above.
- `train.py` reached step 11 721 of 11 721 on the train split (train loss 0.0001) and then died during
  ONNX export. `out/` is empty, so there is **no checkpoint to resume from** — the run has to start
  again, which is why it is deferred rather than half-done.
- The GPU is not an option for now (an RTX 4060 Ti under load is too loud for the room).

## Tomorrow, from a cold start

```sh
cd /home/ankha/Projects/norppa/tools/scrobble-labeller

# 1. train on CPU, quietly, in the background. twelve cores are available; the script keeps two free.
python3 train.py /home/ankha/datasets/norppa/labeller/data out --device cpu \
    > /home/ankha/datasets/norppa/reports/labeller-train.log 2>&1 &

# 2. watch the loss without flooding the terminal
tail -f /home/ankha/datasets/norppa/reports/labeller-train.log
```

`--epochs` defaults to 3 and `--limit` to 200 000 rows; the CPU run wants the whole set and patience,
not a knob turned up. Export is part of `train.py` — the previous run died there, so the first thing
to check when it finishes is that `out/` holds an ONNX file and a tokenizer, and that the int8
quantised artifact is under 35 MB.

## Then, before it may ship

1. Score it as a second opinion, not as a replacement: give it the parser's thin readings and see
   whether its answer is better on the independent sets. `ScrobbleEvalTest` is the harness; the bar is
   the table above.
2. If it clears the bar, it goes in as a downloadable model behind a switch, with the parser still
   deciding everything it is sure about.
3. If it does not, the honest outcome is to say so and keep the deterministic engine. It is measured at
   97.9 % artist / 97.7 % title / 96.3 % both on held-out MusicBrainz rows, against 90.5 / 90.3 / 88.2
   for the rules it replaced.

## Also still open, unrelated to the labeller

`tools/scrobble-dataset/README.md` and `tools/scrobble-labeller/README.md` are not written. The code
carries its attribution and `docs/machine-docs/third-party.md` has the notices; the two tool READMEs are the
remaining gap.

# Machine docs

Documentation for the next person who works on this code, human or agent. Every file here states
**context** (what a subsystem is, where it lives, how it is measured) and **logic** (the rules the code
enforces, and why). Nothing here records how the code reached its current state. Git history is that
record. A narrative of past passes is noise for a reader who needs to change the code today.

| file | what it covers |
|---|---|
| `auto-dj.md` | local transitions, timing, EQ, shuffle and handoff accounting |
| `scrobbling.md` | how an upload title becomes a scrobble: the reading pipeline, the separator, group, version and ownership rules, scoring, the catalogue dialogue, the spelling memory, how the artist and the title are written, service payloads, counting, measurement |
| `profiles.md` | what a profile page is made of, where each part comes from on api-v2, how reposts are read out of the activity stream and written to the account |
| `third-party.md` | licences and data provenance: the trackparse taxonomy, the MusicBrainz dump, the SoundCloud corpus |
| `measurements/` | the raw accuracy runs and weight fits, kept as data, not prose |

## Writing in here

- Use the present tense, and write about the code that exists. If a rule is not in the code, it does not
  belong here.
- Name the file that holds a rule (`parse/TitleParser.kt`), so the doc stays checkable.
- Numbers are measurements. Say what was measured, on which corpus, and how to reproduce it. Keep the
  dump in `measurements/` and point at it. Do not copy its tables.
- No dates, no local absolute paths, no per-session provenance, no "what changed in this pass".
- When behaviour changes, edit the rule here in the same commit that changes the behaviour. A stale doc
  is worse than a short one.

Assets that belong to the product, and not to the docs, stay where they are (`docs/logo-badge.png` is
the README badge).

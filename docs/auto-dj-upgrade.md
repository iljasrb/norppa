# Adaptive Auto DJ

Keep one switch. Let the music decide whether the listener hears a long blend, a decisive bass entrance or an ordinary handoff. Preserve the queue.

## Delivery plan

1. **Make timing consistent.** Use the renderer’s cosine tempo recovery when scoring both tracks and estimating incoming level. Protect opening leads even when every phrase candidate fails. Replan old pairs using the existing measurements.
2. **Improve smooth transitions.** Compare downbeat-aligned alternatives against the existing beat-aligned blends. Penalize sustained simultaneous leads more than isolated accents. Prefer a shorter exchange if neither arrangement leaves space.
3. **Land a drop.** Look for a measured bass entrance after a lighter passage. Work backwards to keep the build audible. Match the impact to an outgoing beat near the end and finish the bass transfer by the hit. Allow up to 30 seconds of intro advance only with strong evidence and no earlier lead or impact. Keep the 15-second limit for other transitions. Use the existing analysis window and decoder budget.
4. **Verify.** Exercise synthetic signals, late seeks, missed cues, weak grids, and repeated pairs. Replay anonymized measurements from Likes through the planner. Compare the rendered handoff and listen on hardware before claiming an audible improvement.

## Why this scope

[djay](https://www.algoriddim.com/tracksense) distinguishes phrases from individual beats. [Mixxx](https://manual.mixxx.org/2.6/en/chapters/djing_with_mixxx) uses the available intro and outro to constrain transitions. [Spotify](https://support.spotify.com/us/article/mixed-playlists/) exposes per-pair EQ and filters. Norppa can use those musical cues automatically while keeping its single switch. [Apple Music](https://support.apple.com/en-us/105067) provides a useful precedent for leaving some transitions alone.

**Defer DJ shuffle.** The connected debug profile had 413 Likes. Its saved windows covered 26 intros and 27 endings. Only 10 intros and 5 endings had grid confidence of at least 0.58. That makes a six-entry lookahead unreliable. Revisit after measuring coverage with a longer-lived compact index populated during normal listening. Ranking must cause zero stream resolutions, preserve manual moves and Play Next, and give unknown tracks a fair chance.

## Other opportunities, in priority order

| Feature | First useful version | Reference |
| --- | --- | --- |
| Resume long mixes | Save playback position per profile and track. Offer resume alongside existing chapters and allow a listener to bookmark a moment. LastPlayed currently stores a wall-clock timestamp. | [SoundCrowd cues](https://github.com/soundcrowd/soundcrowd) |
| Keep selected playlists offline | Opt in per playlist, Wi-Fi by default, show space needed, never remove a manual download when sync is disabled. | [SoundCloud offline listening](https://help.soundcloud.com/hc/en-us/articles/31354612612763-Offline-Listening-with-SoundCloud-Go) |
| Android Auto and widget | Start with browseable Likes, downloads and recent playlists via the existing media session. Keep phone-only actions out of the car. | [Auxio](https://github.com/OxygenCobalt/Auxio) |
| Local library | Let listeners choose a folder and include local files in device playlists. Define stable IDs and unavailable-file behavior first. | [Resona](https://github.com/savo-o/resona) |

Existing stations, timed comments, chapter parsing, lyrics and casting already cover several common client features. Keep these follow-ups separate from the audio change.

## Verification results

The debug build succeeded. The repository suite had 444 passing tests and five skipped tests. All 43 DJ tests also passed on the OnePlus 15 using the debug APK on Android Runtime, without installing over the active player.

A temporary local replay paired 27 cached endings with 26 cached intros and excluded identical IDs. Across 682 combinations, the planner chose 473 EQ blends, 78 echo exits, 64 sweeps, 43 pulse blends, 18 drops, four phrase blends, one vocal overlay and one other blend. The test checked timing and cue bounds. These combinations reuse tracks and do not estimate how often a listener will hear a style. No audio or personal fixtures are included in the repository.

Still to verify by ear on hardware are the perceived strength of the first kick, continuity after the overlap and whether the longer skips preserve what listeners like about an intro.

## Follow-up experiment with DJ effects

The first roll detector required a drum almost exactly two outgoing beats before the cut and found no matches in the 682 pairs. Measuring the slice from an actual transient and checking its duration against either deck’s pulse produced 14 loop rolls. The planner also selected 11 vinyl brakes. The remaining 657 pairs used the existing transitions. Those counts describe this replay only.

All 48 DJ tests passed on the OnePlus 15. The added signal tests cover stereo alignment, subdivision timing, brake speed, loop fades, uneven buffer boundaries and the incoming hit. Listening tests should check for chopped syllables, repetitive effects and a weak first kick.

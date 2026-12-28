# Auto DJ

## Controls and playback

`SettingsStore.kt` persists only the Auto DJ switch. Both `AutoDjScreen.kt` and the queue chip control it. Older manual overrides are ignored when loading preferences. The planner selects the overlap, cue and tempo adjustment for each pair, with a 10% tempo cap and a 15 second cue limit for ordinary transitions. A confirmed bass drop can use up to 30 seconds. Ordinary shuffle runs independently. `PlaybackConnection.kt` stages one following track on the next playback tick, including when enabled during a song. Incoming PCM preparation starts within 12 seconds of the cue.

`PlaybackService.kt` owns one local player, its session and audio focus. `AutoDj.kt` schedules a mix on the renderer. A position discontinuity or playlist edit cancels preparation and overlap. Pause stops the shared output. Sleep timers and remote routes suspend mixing. Ineligible pairs include tracks under 45 seconds or over 20 minutes, chaptered mixes, marked album transitions, DRM, podcasts and identical adjacent IDs. If either track is 45 to 59 seconds long, the planner preserves the intro, disables extended drop cues and limits phrase blends to two bars. The info card distinguishes an excluded current or incoming track from a missing next item.

The Auto DJ card in Track info shows a circular fast-forward button labeled **Jump to transition** when a local mix is planned. It seeks six seconds before the overlap so the canceled decoder can prepare again. The action checks both media IDs and the active plan before seeking. It leaves the sheet open and preserves the play or pause state.

A pair shares one retry across the outgoing scan, incoming scan and PCM preparation. A network connection error or timeout can retry after 300 ms if there are still at least two seconds in the preparation budget. The retry uses a fresh decoder and buffer. Unsupported formats, incomplete inputs and canceled seeks do not trigger another attempt.

## Transition cache

`DjAnalysis.kt` stores the reusable `DjTransition` separately from the per-track measurements. Version 12 of the transition cache uses version 7 measurements with quarter-second structural profiles. Older pairs are replanned on first use from available measurements. The ordered pair of track variants, duration, bar count, cue limit and tempo limit determine the key. A cached plan includes source positions, speed and the measurements used by the EQ. The cache holds up to 48 pairs. It excludes signed stream URLs, live player state and audio samples. Late seeks recalculate a shorter overlap without replacing the full plan. A timeout leaves the pair uncached.

## What decides the mix

`DjAnalysis.kt` decodes bounded windows through the shared Media3 cache and saves compact analysis results in versioned preferences. The keys include media ID, duration hint, path hash, offset, window length and direction. Incomplete scans time out without populating the cache. `DjHarmony.kt` estimates tonal compatibility from sparse chroma samples.

* `DjPlanner.kt` estimates pulse, accent, phase and confidence. Strong compatible grids support longer blends. The start moves to align beats while the outgoing end stays fixed. The cue limit bounds intro advances and padding removal.
* `DjEdges.kt` uses a shorter beat blend for compatible pulses with uncertain phrases. Without usable tempo, local attacks and bass energy guide a native-speed overlap. Missing measurements leave a short crossfade or ordinary playback.
* `DjRhythm.kt` looks for at least six well-spaced local hits when the longer analysis misses a pulse. A recovered pulse can support a short blend. It cannot authorize phrase trimming. Incompatible tempos can use a Beat switch at native speed, timed to a measured attack and a beat on the other deck. When neither pulse is stable, the planner can pair measured transients or place a strong incoming hit in a low-activity part of the ending. Without evidence of an outro the switch must be within the last 2.2 audible seconds.
* The final six bars supply level, bass and high-frequency change profiles. A sustained reduction or closely matching repeated ending can move the bass exchange earlier. The outgoing deck continues underneath. These measurements cannot establish what a singer or melody is doing.
* `DjStructure.kt` estimates build, breakdown, impact and sustained lead activity in 250 ms blocks. It ranks phrase lengths, beat switches and fallback overlaps at several handoff times. The score weighs changes in energy, competing midrange, bass and highs, tempo change, and activity remaining in the outgoing track. Lead activity includes instruments and vocals. The estimates cover the analyzed edges of a song.

## Adaptive timing

For steady grids with matching beat counts, the planner compares beat alignment with a later start that aligns both bar downbeats. The audible endpoint stays fixed. Candidate scoring maps elapsed time to the incoming source using the same cosine tempo recovery as the renderer. Consecutive overlapping leads near the exchange carry an additional penalty. A rejected opening cut cannot win by default.

When a synchronized blend does not win, `DjDrop.kt` looks for the first impact cluster, snaps its strongest bass rise to an incoming beat, and checks for a sustained increase in bass and level. The outgoing landing needs a beat or attack and a clear ending. The approach keeps up to two bars of pickup at native tempo, brings in highs and mids first, and finishes the bass transfer just before the hit. An intro advance beyond 15 seconds requires a steady incoming grid with confidence of at least 0.65. The planner rejects earlier lead activity or impacts and respects the existing decoder budget. The impact estimate is limited by the quarter-second measurements and grid accuracy.

For EQ blends, the mixer searches up to one beat either side of the bass exchange for a better midrange handoff. It weighs how much of each lead would be obscured and favors the original timing when neither track has a prominent lead. This calculation runs once when constructing the mixer.

## Loop rolls and vinyl brakes

`DjExit.kt` evaluates native-speed beat switches and bass drops. A strong incoming attack or impact and a clear outgoing ending are required. The planner avoids prominent leads and outgoing builds. It chooses at most one effect. The Auto DJ card names the selected move.

* **Loop roll** captures a measured outgoing hit roughly two beats before the handoff. The planner checks both grids and requires an incoming downbeat with a measured attack. The first half beat follows the outgoing tempo, the middle beat changes period linearly, and the final four eighths follow the incoming tempo. The mixer plays two half beats, two quarters and four eighths with a 2 ms splice into the audio immediately preceding each repeat. The final subdivision ends on the incoming attack.
* **Vinyl brake** slows the last outgoing beat before a strong impact or a large tempo change. The platter slows at a constant rate, reaching half speed and one octave down halfway through the beat. The gain stays at unity.

Both effects bypass the EQ crossfade. A 2 ms splice ends on the incoming attack, which plays at full gain subject to the shared peak limiter. A stereo buffer holds at most 702 ms of outgoing samples in RAM. The incoming clock, track length, decoder continuation and scrobbling stay unchanged. These effects use the existing analysis windows. No additional stream requests are needed.

The techniques draw on [Serato Loop Roll](https://support.serato.com/hc/en-us/articles/18046095645327-Loop-Roll), [Crossfader’s high-energy transition examples](https://blog.wearecrossfader.co.uk/blog/12-high-energy-dj-transitions/) and [its vinyl brake tutorial](https://blog.wearecrossfader.co.uk/blog/learn-to-dj-the-complete-beginners-guide/). The timing, selection thresholds and envelopes are Norppa’s own.

## Vocal timing

For compatible steady grids, the planner locates a sustained bass entrance and evaluates one, two, four, eight and sixteen bars before it, within the tempo, duration and cue limits. Each candidate competes with the ordinary beat and phrase mixes. Repeated lead activity and a fresh entrance after a gap score higher than a detached opening call. A candidate that would cut into a continuous lead is rejected. Outgoing accents can remain audible while sustained clashes reduce the score or rule out an overlay.

The incoming downbeat lands at the outgoing track’s end. The start is calculated backwards using the speed ramp in `DjStretch.kt`. The mixer brings in the centered 210–4600 Hz range under the outgoing melody, then gradually opens the stereo intro. This can include instruments and percussion. The outgoing deck stays at full gain until the final 12% of the overlap, with a small dynamic midrange cut while the incoming lead is present.

For a short switch the planner examines the material on both sides of the handoff. A strong incoming impact or competing lead favors a gradual EQ blend. When an ending fades early, the planner advances the overlap to the last sustained sound while preserving the original end and cue. A steady pulse with space for repeats can use echo. Quieter, sustained passages can use a filter sweep.

The approach draws on [djay phrase alignment](https://www.algoriddim.com/tracksense), [Mixxx intro and outro cues](https://manual.mixxx.org/2.5/en/chapters/djing_with_mixxx.html), [VirtualDJ ordered pair editing](https://virtualdj.com/manuals/virtualdj/editors/automixeditor.html) and [research on avoiding vocal clashes](https://link.springer.com/article/10.1186/s13636-018-0134-8). The detection thresholds and filter choices are specific to Norppa.

## Shared PCM output

`DjAnalysis.prime` decodes a bounded incoming prefix through a sink without an AudioTrack. The prefix stays in RAM for this play. Input must be mono or stereo 16-bit PCM, 8–48 kHz, and fit in 59 seconds including the cue, overlap and outgoing padding. A timeout or unsupported intro leaves the normal queue in charge. The decoder uses the same media cache and source factory as playback.

`DjStretch.kt` prepares pitch-preserving waveform similarity overlap-add on a worker thread. The two channels share a grain offset. A cosine ramp returns to native tempo over the last quarter of the overlap, up to four seconds. The source endpoint follows the integrated speed curve. Native-speed transitions use a direct sample copy.

`DjMixer.kt` indexes both tracks from the primary renderer timestamp. One output frame contains both decks, with sample-rate conversion as needed. The highs change foreground before the mids. Both decks measure instantaneous band energy with an 18 ms envelope, which deepens cuts on the less prominent side of contested bands. Native-speed EQ blends use separate equal-power envelopes for bass, mids and highs. The lead exchange narrows when both sides carry a strong lead. An echo exit captures a subdivision of outgoing midrange. The incoming bass, mids and highs rise through the fading repeats, reaching full level two to three beats after the handoff when the ending allows. Sustained sections can use a moving crossover that brings in the new low end first. A short fade remains available for insufficient measurements. A gated level estimate sets a bounded gain adjustment. A stereo-linked sample peak limiter has instantaneous attack and an 85 ms release. This is not a true-peak or calibrated LUFS meter.

`DjSource.kt` skips the already heard prefix in the incoming compressed audio queue and keeps decoder preroll. `AudioPathMonitor.kt` trims the last partial buffer to the actual rendered endpoint and signals the timestamp discontinuity. A partial write retains the same buffer and timestamp for each retry. A seek flushes the mixer and pending skip. `PlaybackConnection.kt` uses the incoming source position for history and scrobbling even when the automatic track event arrives before the adjusted position.

## Verification

Run `./gradlew --offline :app:testDebugUnitTest :app:assembleDebug`. The DJ tests cover pulse detection, endings, structure scoring, vocal overlay, cache identity, EQ, pitch retention, stereo limiting, rate conversion and continuation trimming. On device, test cached and streaming tracks, enable during playback, pause during overlap, seek and reorder. Check the hardware playback head, the transition position, one play per track and the audible join. Muted transport checks cannot establish listening quality.

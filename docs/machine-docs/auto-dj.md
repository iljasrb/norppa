# Auto DJ

## Controls and playback

`SettingsStore.kt` persists the Auto DJ and Wild mode switches. Wild mode defaults to off and survives toggling Auto DJ from the queue. The queue chip controls mixing. The Auto DJ settings page controls both switches. Older manual overrides are ignored when loading preferences. The planner selects the overlap, cue and tempo adjustment for each pair, with a 10% tempo cap and a 15 second cue limit for ordinary transitions. A standard bass drop can use up to 30 seconds. Wild mode can leave up to 55 seconds before the end and reach a drop 80 seconds into the next track. Ordinary shuffle runs independently. `PlaybackConnection.kt` stages one following track on the next playback tick, including when enabled during a song. Incoming PCM preparation starts within 12 seconds of the cue, or 25 seconds for Wild drops and long blends.

`PlaybackService.kt` owns one local player, its session and audio focus. `AutoDj.kt` schedules a mix on the renderer. A position discontinuity or playlist edit cancels preparation and overlap. Pause stops the shared output. Sleep timers and remote routes suspend mixing. Ineligible pairs include tracks under 45 seconds or over 20 minutes, chaptered mixes, marked album transitions, podcasts and identical adjacent IDs. If either track is 45 to 59 seconds long, the planner preserves the intro, disables extended drop cues and limits phrase blends to two bars. The info card distinguishes an excluded current or incoming track from a missing next item.

The Auto DJ card in Track info shows a circular fast-forward button labeled **Jump to transition** when a local mix is planned. It seeks six seconds before the overlap so the canceled decoder can prepare again. The action checks both media IDs and the active plan before seeking. It leaves the sheet open and preserves the play or pause state.

A pair shares one retry across the outgoing scan, incoming scan and PCM preparation. A network connection error or timeout can retry after 300 ms if there are still at least two seconds in the preparation budget. The retry uses a fresh decoder and buffer. Unsupported formats, incomplete inputs and canceled seeks do not trigger another attempt.

## Transition cache

`DjAnalysis.kt` stores the reusable `DjTransition` separately from the per-track measurements. Version 14 of the transition cache uses version 8 measurements with quarter-second structural profiles, phrase marks and loudness. Older pairs are replanned on first use from available measurements. The ordered pair of track variants, duration, bar count, cue limit and tempo limit determine the standard key. Wild plans append `:wild2` so switching modes cannot reuse a plan from the other mode. A cached plan includes source positions, speed and the measurements used by the EQ. The cache holds up to 48 pairs. It excludes signed stream URLs, live player state and audio samples. Late seeks recalculate a shorter overlap without replacing the full plan. A timeout leaves the pair uncached.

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

## Experimental Wild mode

Enable **Settings → Playback → Auto DJ (Beta) → Mix tracks → Wild mode**. The planner still computes the standard transition for every pair. Short edits, missing measurements, vocal overlays and selected loop rolls keep their standard plans. The tempo limits stay the same. Wild mode can scan up to 83 seconds of the incoming track. This can use more data and battery. It leaves queue order and the recorded track lengths alone. A transition can make part of an intro or ending inaudible.

| Move | What the planner looks for | What happens at the handoff |
| --- | --- | --- |
| Long blend | Two songs with a section loudness of -7.5 LUFS or lower, tempos within 4%, and phrase lines with room for the overlap. | Run the next intro under the last groove for 8 or 16 bars. Hats enter first, then mids. The bass changes on a shared phrase line and the old song fades over up to eight more bars. |
| Drop to drop | A drop in the last 55 seconds and a landing in the first 80 seconds or half of the next song. At least 25 seconds must remain after continuation. | Play the next buildup without its bass over the last 1 to 8 bars, then cut on the shared downbeat. Tempos within 6% are matched for the buildup and return to normal just after the drop. |
| Surprise drop | The same landing, but the outgoing song has no late drop. | Leave when an 8-bar or 4-bar phrase is complete. |
| Beat cut | A measured attack, room at the end and a tempo mismatch above 10% after checking half and double time. | Move the high band first, then the mids and lows within the last half beat. Both decks run at native speed. |
| Bass swap | A phrase of at least four bars with two compatible bass parts and a common downbeat within 25 ms before tempo recovery. | Introduce the hats over several beats, move the mids more slowly than the bass and complete the bass swap just before the new kick. |

`DjPhrases.kt` finds the landings. A 35 to 110 Hz band isolates the kick, and a fit over the whole window refines the tempo. Section changes vote for the 32-beat phase. A landing is a bar line where the kick and bass return and stay for 16 beats. It counts as a drop after at least 12 thin beats that follow an earlier groove, otherwise as an entry. The planner prefers the first drop in reach, then the first entry. The low end of a kick peaks 45 to 65 ms after its click, by a different amount in each song, so every mark is moved to the averaged broadband attack. Marks with little kick energy on the beat are dropped.

Drop swaps, surprise drops and long blends end the outgoing stream when the overlap is done, about a second after a drop. `DjStream` reports the end of the stream there, so the player moves to the next item without a seek.

A zero-cue phrase preserves an opening kick when the standard planner would otherwise reject a later cue. These measurements do not identify separate vocal or drum stems.

## Volume matching

`DjLoudness.kt` measures K-weighted loudness over three-second windows and uses the 80th percentile, averaged with the section after the landing. The next song gets a gain that matches the current one and keeps it for the whole play. A louder current song is eased down before the overlap, so the next one does not need a boost. The gain survives seeks inside the song and resets when another song is chosen. The outgoing gain applies before the mixer.

### Research behind the choices

* [Kim et al., ISMIR 2020, section 6.3](https://arxiv.org/pdf/2008.10267#page=6) found peaks at 32-beat intervals in transition lengths across real DJ sets. The eight-bar fallback gives a steady house pair room for a phrase while a cut can bridge unrelated tempos.
* [Crossfader's techno walkthrough](https://blog.wearecrossfader.co.uk/blog/mix-like-a-techno-dj-3-ways-to-mix-techno/) shows how to replace an anticipated bass return. Its [EDM lesson](https://wearecrossfader.co.uk/blog/how-to-mix-edm/) explains why the two build lengths matter. Norppa works backwards from the two detected impacts and checks the preparation budget.
* [Vande Veire and De Bie](https://link.springer.com/article/10.1186/s13636-018-0134-8) combine cue selection, beat alignment and EQ for drum and bass. [DJtransGAN's data pipeline](https://github.com/ChenPaulYu/DJtransGAN-dg-pipeline) separates structural analysis and alignment. Norppa computes the plan off the audio thread, then applies deterministic envelopes on the existing PCM clock. No training data or external model is required.

The cutoffs are Norppa tuning choices. Musical preference still needs listening tests. For house, compare the same pair with Wild mode off and on, using **Jump to transition**. Listen for a missing kick on the one, a doubled low end, an interrupted lead, a perceived level jump and a repeated effect across consecutive pairs. The current planner evaluates each ordered pair independently.

## Shared PCM output

`DjAnalysis.prime` decodes a bounded incoming prefix through a sink without an AudioTrack. The prefix stays in RAM for this play. Input must be mono or stereo 16-bit PCM, 8–48 kHz, and fit in 68 seconds including preroll, overlap and outgoing padding. For deep drops the decoder seeks to two seconds before the cue. The source clock still includes the skipped prefix. The primary player uses [Media3 period-relative buffering](https://developer.android.com/reference/androidx/media3/exoplayer/LoadControl.Parameters) to load through the planned continuation plus three seconds. A timeout or unsupported intro leaves the normal queue in charge. The decoder uses the same media cache and source factory as playback.

`DjStretch.kt` prepares pitch-preserving waveform similarity overlap-add on a worker thread. The two channels share a grain offset. A cosine ramp returns to native tempo over the last quarter of the overlap, up to four seconds. The source endpoint follows the integrated speed curve. Native-speed transitions use a direct sample copy.

`DjMixer.kt` indexes both tracks from the primary renderer timestamp. One output frame contains both decks, with sample-rate conversion as needed. The highs change foreground before the mids. Both decks measure instantaneous band energy with an 18 ms envelope, which deepens cuts on the less prominent side of contested bands. Native-speed EQ blends use separate equal-power envelopes for bass, mids and highs. The lead exchange narrows when both sides carry a strong lead. An echo exit captures a subdivision of outgoing midrange. The incoming bass, mids and highs rise through the fading repeats, reaching full level two to three beats after the handoff when the ending allows. Sustained sections can use a moving crossover that brings in the new low end first. A short fade remains available for insufficient measurements. A stereo-linked sample peak limiter has instantaneous attack and an 85 ms release. This is not a true-peak or calibrated LUFS meter.

`DjSource.kt` skips the already heard prefix in the incoming compressed audio queue and keeps decoder preroll. `AudioPathMonitor.kt` trims the last partial buffer to the actual rendered endpoint and signals the timestamp discontinuity. A partial write retains the same buffer and timestamp for each retry. A seek flushes the mixer and pending skip. `PlaybackConnection.kt` uses the incoming source position for history and scrobbling even when the automatic track event arrives before the adjusted position.

## Verification

Run `./gradlew --offline :app:testDebugUnitTest :app:assembleDebug`. The DJ tests cover pulse detection, endings, structure scoring, vocal overlay, cache identity, EQ, pitch retention, stereo limiting, rate conversion and continuation trimming. On device, test cached and streaming tracks, enable during playback, pause during overlap, seek and reorder. Check the hardware playback head, the transition position, one play per track and the audible join. Muted transport checks cannot establish listening quality.

### Wild mode verification, 2026-12-30

Eight house tracks were analyzed with the app's own code and compared with their waveforms. All 56 ordered pairs were planned and 18 were rendered through `DjMixer`.

| Check | Before | After |
| --- | ---: | ---: |
| Leaves on a 4-bar line | 0 of 56 | 49 of 56 |
| Lands on an 8-bar line | 8 of 56 | 47 of 56 |
| Lands on the hand-picked drop | 8 of 56 | 40 of 56, plus 9 long blends |
| New kick within 6 ms of the plan | not measured | 15 of 18 |

The other rendered kicks were 9 to 20 ms off. Two of the three involve a track with a breakbeat edit. One streamed drop to drop was played on Android 16 and continued once. Musical preference still needs listening tests.

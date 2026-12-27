# MusicBrainz recording links and Auto DJ

These are two independent changes. Ship the recording link first. Auto DJ is an opt-in beta. The numerical defaults below are proposals to test on devices.

## [#6](https://github.com/iljasrb/norppa/issues/6) · Open the matched recording

1. In `TrackNormalizer.kt`, pass the cached recording MBID into `CatalogueVerdict` in `Scrobble.kt`. Derive the recording flag from the validated ID so the label and tap action agree. Use the existing accepted recording match as the definition of exact. Leave matching and scrobble submission unchanged.
2. In `ScrobbleInfo.kt`, make the existing “Matched the recording” row tappable with an external link icon and an accessible “Open recording on MusicBrainz” action. Use `WebActions.openExternal` with `https://musicbrainz.org/recording/{mbid}`. Show a short message if Android cannot open it.
3. Test a valid cached match, pending lookup becoming a match, names only, no match, invalid ID, listener correction and track changes. Only the matching recording should open. Verify the browser target and return to the same sheet without interrupting playback.

No additional lookup, search, correction UI, artist links or embedded browser.

## [#7](https://github.com/iljasrb/norppa/issues/7) · Auto DJ (Beta)

### Listener controls

Add a dedicated **Settings → Auto DJ (Beta)** page backed by `SettingsStore`. Keep the main switch off for new and existing installations. With it off, retain current playback and shuffle behavior and do no DJ analysis, network prefetch or mixing.

| Setting | Proposed default | Behavior |
| --- | --- | --- |
| Maximum tempo change | ±10% | 0–16%. Preserve pitch. Ease the incoming track back to its original speed over 4–8 bars. |
| Transition length | Automatic | Choose 2, 4, 8 or 16 bars, capped at 32 seconds. Offer the same lengths manually. At 150 BPM, 8 bars take 12.8 seconds and 16 take 25.6 seconds. Reserve the longest automatic blends for clear accents, compatible energy and steady grids. Shorten when the audio cannot support the requested blend. |
| Skip intros and outros | Up to 15 seconds per end | Off, 5, 15 or 30 seconds. Off keeps both tracks complete, allowing overlap. Never cut on weak evidence. |
| Smart shuffle | On within Auto DJ | Independent toggle. Applies only while shuffle is active. Preserve explicit Play Next choices and manual moves. |

In `TrackInfoSheet.kt` show a compact section below Audio path when enabled. Show measured BPM, key if reliable, current tempo offset, and the planned or active transition, e.g. “124 → 126 BPM · 4 bars · bass swap”. Explain unavailable states such as casting. Hide guesses and stale results.

### Engineering sequence

**1. Prove playback timing before building the full feature.** Norppa uses Media3 1.5.0. `PlaybackService` owns the local player and media session. `PlaybackConnection` owns the queue, stages the next item and drives scrobbling. Keep one public player, audio focus owner and session. The first beta uses two Media3 decks during overlap with drift correction. Measure timing against the single-clock target and move to rendering both inputs into one PCM output if drift remains audible. Use bounded buffers, resample to a common format, and compensate for decoder delay and stretching latency. Test handoff to sustained incoming playback without restarting or decoding the intro twice. Keep the existing player path available for ordinary playback.

Start with local synthetic click tracks at different sample rates. Measure phase error, output discontinuities, CPU and underruns. Try the bundled [Media3 Sonic processor](https://developer.android.com/reference/androidx/media3/common/audio/SonicAudioProcessor) for independent speed and pitch control. Verify smooth rate changes against the pinned version, particularly around flushes. If audible artifacts remain, benchmark a small alternative before adding native code. Document license compatibility, APK cost per ABI, maintenance and measured improvement. Keep dependencies minimal.

**2. Analyze only what can affect the next transition.** Use metadata as a hint when available. The current track model has no dedicated BPM field. Confirm timing locally from decoded audio. Reuse playback buffers, downloads and cached segments first. Analyze the current outro and next intro on one cancellable worker. Start with 30–45 second windows, expanding only for a longer skip or blend. Avoid whole-track downloads, background library scans and repeated metered fetches. If the ending is unavailable, use a conservative transition.

Store compact, versioned results keyed by track, audio variant and duration, with bounded eviction. Include beat timestamps, local tempo, downbeats, phrase candidates, loudness, bass energy, confidence and optional key. Derive beats from onset strength and periodicity, check half/double tempo and drift, then score likely phrase boundaries using changes in rhythm, energy and timbre. Reject uncertain meter and unstable grids. Defer key detection if it compromises beat accuracy or battery life.

The existing `prepareNext()` starts 25 seconds before the end. When enabled, schedule earlier using the maximum allowed outro cut plus blend duration and a measured decode/network margin. Reuse stream resolution and retry logic. Invalidate work on queue edits, seeks, settings changes and track changes using the playback generation and both track IDs. Never delay playback to finish analysis.

**3. Plan the transition.** Build a deterministic planner that returns source cue points, a tempo curve, gain and EQ curves, and a fallback reason. Prefer aligned phrase starts and downbeats with little competing vocal or bass content. Respect both skip limits and the tempo cap. Protect short tracks, spoken content, chaptered mixes, repeat-one and continuous album transitions when identified.

| Evidence | Decision |
| --- | --- |
| Stable compatible grids and clear phrases | Align downbeats, stretch the incoming track, crossfade with loudness compensation and exchange bass at a phrase boundary. |
| Compatible beats, uncertain phrases | Use a shorter blend at the natural boundaries and avoid cuts. |
| Conflicting tempos or dense arrangements | Prefer a brief filtered exit, optionally a quiet tempo-synced echo when the outgoing beat is reliable. Start the new track at native speed. |
| Weak timing, missing buffers or excessive load | Use a short plain fade when safe, otherwise normal playback. |

Use equal-power gain curves as a starting point, reserve headroom and protect peaks. Avoid stacking effects. For example, 124 → 126 BPM starts the incoming song around −1.6% and returns to normal. For 174 → 128 BPM, skip forced synchronization.

**4. Integrate playback and accounting.** At the audible handoff, update the queue, media session, artwork, lyrics and progress exactly once. Map output samples back to source positions. Credit actual listening time only, excluding prebuffering and skipped audio. Test the existing `Scrobbler` and `PlayLog` for duplicate events. Pause both inputs together. On seek, explicit skip, focus loss, sleep timer, disable or route change, cancel stale plans and drain or fade the secondary input safely. Manual Next should respond immediately.

Target local streaming and downloads first, including Bluetooth and media controls. Cast playback uses a receiver-controlled player. Preserve normal Google Cast, DLNA and FCast playback and stop local mixing on transfer. Investigate receiver support separately. Only enable mixing on a route after demonstrating synchronized overlap and correct remote controls.

**5. Add randomized smart shuffle.** Sample from the next few eligible unplayed entries using cached tempo, energy and reliable key compatibility. Give every candidate a nonzero chance, including unknown tracks. Mix weighted draws with uniform draws and prevent repeated deferral. With no useful evidence, keep normal shuffle. Avoid decoding extra songs for ranking. Commit the visible next track before prefetch and keep it stable. Test with seeded randomness, manual edits, duplicate track IDs and shuffle toggles.

### Release checks

- Run debug assembly and unit tests after each milestone. Cover settings migration, off-state parity, cue limits, tempo restoration, half-time matches, stale work cancellation, queue integrity and fallback paths.
- On synthetic steady beats, target at most 20 ms alignment error through the overlap, no clipped output or buffer underruns, and no audible reset at handoff. Measure before setting final thresholds.
- Compare ordinary playback, plain crossfade and Auto DJ in blind listening tests using original or authorized material. Include house, drum and bass, hip-hop, live drums, vocal clashes, silence and abrupt endings. Record bad cuts, double kicks, pumping and pitch artifacts. Prefer simpler transitions where the advanced mix loses.
- Profile a lower-end Android device and a current one with screen off, slow network, offline playback and Bluetooth. Log CPU, memory, battery, extra bytes and underruns against ordinary playback. Reduce analysis first under pressure. Verify that disabling the feature releases resources.
- Update the existing machine docs as behavior ships. Record measured results separately from proposed targets.

### Research behind the choices

[Apple AutoMix](https://support.apple.com/en-us/105067) provides a reference for automatic transitions and cases where songs should play normally. [Spotify mixed playlists](https://support.spotify.com/us/article/mixed-playlists/) show how tempo, key, gain, EQ and filters can guide a transition. Norppa should surface the result without requiring a transition editor.

[Van de Veire and De Bie’s automated DJ study](https://link.springer.com/article/10.1186/s13636-018-0134-8) motivates separate beat, downbeat and phrase analysis. Its evaluation is specific to drum and bass. Test across genres before trusting automatic cuts on arbitrary SoundCloud uploads.

### Metrolist comparison

[Metrolist Mix](https://github.com/MetrolistGroup/Metrolist/blob/main/docs/development.md#mix) prepares the incoming song ahead of time, chooses audible downbeats and renders an overlap into outgoing PCM. Use its conservative fallback, energy-aware cues and selective low-frequency exchange as design references. Preserve the user’s queue and avoid downloading entire tracks for analysis.

[BeatWeave](https://github.com/adrielGGmotion/BeatWeave) separates its MIT analysis modules from the optional GPL Rubber Band module. Evaluate the analysis module against local beat tests before adding it. The initial beta uses Norppa’s own envelope analysis and Media3 time stretching.

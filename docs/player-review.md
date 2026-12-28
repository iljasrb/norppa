# Norppa playback and library review

Five read-only Vibe workers reviewed commit `ea98790` in isolated worktrees. The review combined Sharp Search with a source audit. The build passed 453 tests with five skipped, including 52 DJ tests also run on the OnePlus 15. The proposed changes below are separate from that build.

## Follow-up implementation

- Lyrics matching prefers normalized exact artist credits, then complete collaborator names. A word-timing request that falls back to lines can refresh after 24 hours. An outage leaves cached lines available.
- Auto DJ shares one cancellable read retry across a pair. The media session refreshes queue commands when navigation availability changes. Cast connection and active buffering keep the service alive when the task is dismissed.
- Owned SoundCloud playlists now have the same Move up and Move down actions as device playlists. Clear the track search first. Reordering verifies the complete server order and preserves hidden entries. A failed write leaves the visible order unchanged.
- Offline synchronization remains deferred. The findings below describe the original review snapshot.

## Fix first

| Finding | Evidence under `app/src/main/java/app/norppa` | Change and acceptance test |
| --- | --- | --- |
| Wrong artist can win a lyrics search | `data/lyrics/LyricsRepository.kt:34–45` accepts either artist as a substring when title and duration match. | Rank exact normalized credits first, then whole collaborator names. Reject Moonlight for Moon even if its duration is closer. Preserve legitimate featured artists. |
| Word timings can stay missing indefinitely | `LyricsRepository.kt:65–80` stores a successful line fallback under the word key. Only empty results expire. | Track the requested and returned timing levels separately. Serve cached lines immediately, retry missing words after a bounded interval and preserve lines on network failure. Test a provider miss followed by newly available word timings. |
| Queue reordering requires dragging | `ui/screens/PlayerQueue.kt:180,264,295` exposes removal as an accessibility action while reordering uses a drag handle. | Add Move up and Move down to eligible rows, reuse the existing move callback and keep focus on the moved track. Check boundaries and duplicates with TalkBack. |
| Seek bar lacks spoken playback time | `ui/screens/PlayerControls.kt:141–199` uses a fractional slider with separate time labels. | Announce elapsed and total time, including the drag preview. Verify TalkBack seeking without announcing every playback tick. |

See [LRCLIB search](https://lrclib.net/docs) and [Compose accessibility semantics](https://developer.android.com/develop/ui/compose/accessibility/semantics).

## Reproduce before changing behavior

- **Lock-screen controls.** At the last song of a finite queue, switch Repeat All on and off. Check whether Next updates immediately. `PlaybackConnection.toggleRepeat` updates app state while `PlaybackService.QueuePlayer.getAvailableCommands` reads callbacks when queried. Check actual controller events before adding invalidation.
- **Casting.** Swipe the app away during receiver buffering. Compare the receiver, notification and service lifetime. `PlaybackService.onTaskRemoved` can stop the service when playWhenReady is false or the timeline is empty. Check remote player release during teardown too. See [Media3 background playback](https://developer.android.com/media/media3/session/background-playback).
- **Scrobbling.** Compare an intentional rewind from 8 to 3 seconds with Repeat One and delayed receiver updates. Both can match `PlayCount.startsAgainAt`. Preserve the existing allowance for delayed reports until we can distinguish an explicit seek from a true restart.

## Add next

1. **Reorder saved playlists.** Queue moves already exist. For owned playlists, reuse the guarded full-list update in `LibraryRepository.editPlaylistTracks`. Reject stale edits and preserve unavailable entries. Start with a local copy and test failed writes. [SoundCloud playlist controls](https://help.soundcloud.com/hc/en-us/articles/46020168734235-Your-Playlists-FAQs)
2. **Keep a playlist offline.** Give the user a size estimate, an unmetered-network option, and per-track failure recovery. Preserve manual downloads. Verify resume after process death. [SoundCloud offline library](https://help.soundcloud.com/hc/en-us/articles/31354612612763-Offline-Listening-with-SoundCloud-Go) and [Media3 downloads](https://developer.android.com/media/media3/exoplayer/downloading-media)
3. **Filter search by duration and upload date.** Particularly useful for separating short edits from hour-long sets. Verify backend support and pagination before exposing filters. [SoundCloud search](https://help.soundcloud.com/hc/en-us/articles/115003568168-Search-on-SoundCloud)

## Auto DJ follow-up

**Give a failed preparation one bounded retry.** In `playback/AutoDj.kt`, an unsuccessful attempt stays marked for the current pair until cancellation or a track change. Distinguish a transient read failure from an unsupported format or a missed deadline. Retry only transient failures with enough remaining preparation time. Test a stalled stream that recovers, a seek during backoff, and a permanent failure. Never delay ordinary playback.

**Measure the join before changing decoder behavior.** Log the last mixed source position and the first retained decoded frame in a debug test. Exercise repeated peek reads, buffering and fully trimmed buffers. A repeated request for the same absolute source position does not itself prove a double skip. Check the first retained frame for the discontinuity signal. [Media3 SampleStream](https://developer.android.com/reference/androidx/media3/exoplayer/source/SampleStream)

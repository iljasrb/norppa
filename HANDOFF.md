# Norppa handoff

PR [#12](https://github.com/iljasrb/norppa/pull/12) is open on `norppa-base-cleanup`. Commit `6c64573` is pushed and installed as `app.norppa.debug`. The last unit run had 479 passes and 5 skips. Existing lint errors remain.

## Library issue

Likes, Playlists and History should each open their collection from anywhere on the card. The artwork has no separate click handler. Single taps passed, but two taps on the Playlists cover about 100 ms apart opened an individual playlist on the connected phone. The second tap appears to reach a row during navigation.

Check `ui/AppRoot.kt` and the three collection destinations. Guard taps while pages transition, then verify quick repeat taps on all three cards and normal row taps after settling. Avoid disrupting active playback. Ask before further UI or core changes.

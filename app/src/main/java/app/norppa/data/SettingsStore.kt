package app.norppa.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Behaviour switches that decide how a tap turns into a queue, and how a play turns into a scrobble. */
@Singleton
class SettingsStore @Inject constructor(@ApplicationContext context: Context) {

    private val prefs = context.getSharedPreferences("norppa_settings", Context.MODE_PRIVATE)

    private val _stationMode = MutableStateFlow(prefs.getBoolean(KEY_STATION, true))

    /**
     * On (default): a track tapped in a shelf, a search result or the feed starts a station seeded
     * from that track, the way SoundCloud's own player does. Off: the visible list is queued.
     */
    val stationMode: StateFlow<Boolean> = _stationMode.asStateFlow()

    private val _continueAfterQueue = MutableStateFlow(prefs.getBoolean(KEY_CONTINUE, true))

    /** On (default): a playlist or the liked list keeps playing into similar sounds when it runs out. */
    val continueAfterQueue: StateFlow<Boolean> = _continueAfterQueue.asStateFlow()

    private val _deviceRecents = MutableStateFlow(prefs.getBoolean(KEY_DEVICE_RECENTS, true))

    /**
     * On (default): the "Recently Played" shelf is this device's own history, which also works
     * offline and while signed out. Off: the one SoundCloud keeps for the account.
     */
    val deviceRecents: StateFlow<Boolean> = _deviceRecents.asStateFlow()

    /**
     * The wall-clock moment a timed sleep timer pauses playback, 0 when none is set. Persisted so a
     * timer survives the process dying — a timer is precisely the thing a listener expects to
     * outlive the app.
     */
    private val _sleepTimerEndsAtMs = MutableStateFlow(prefs.getLong(KEY_SLEEP_ENDS_AT, 0L))
    val sleepTimerEndsAtMs: StateFlow<Long> = _sleepTimerEndsAtMs.asStateFlow()

    /** Pause when the current track ends; persisted with the timed timer above. */
    private val _sleepAfterTrack = MutableStateFlow(prefs.getBoolean(KEY_SLEEP_AFTER_TRACK, false))
    val sleepAfterTrack: StateFlow<Boolean> = _sleepAfterTrack.asStateFlow()

    /**
     * On (default): the master switch for scrobbling. Off: nothing is sent — no now-playing, no
     * scrobble — and smart scrobbling is off with it, so titles go out exactly as uploaded.
     */
    private val _scrobblingEnabled = MutableStateFlow(prefs.getBoolean(KEY_SCROBBLING, true))
    val scrobblingEnabled: StateFlow<Boolean> = _scrobblingEnabled.asStateFlow()

    /** On (default): a scrobbling service is told what started playing, before it counts. */
    private val _sendNowPlaying = MutableStateFlow(prefs.getBoolean(KEY_NOW_PLAYING, true))
    val sendNowPlaying: StateFlow<Boolean> = _sendNowPlaying.asStateFlow()

    /** How much of a track has to play before it is scrobbled; half is the Last.fm rule. */
    private val _scrobblePercent = MutableStateFlow(prefs.getInt(KEY_SCROBBLE_PERCENT, 50))
    val scrobblePercent: StateFlow<Int> = _scrobblePercent.asStateFlow()

    /** …but never more than this, however long the track is. */
    private val _scrobbleCapMinutes = MutableStateFlow(prefs.getInt(KEY_SCROBBLE_CAP, 4))
    val scrobbleCapMinutes: StateFlow<Int> = _scrobbleCapMinutes.asStateFlow()

    /**
     * Off (default): a scrobble carries the upload metadata as SoundCloud gave it. On: the normaliser
     * may clean it — and ask MusicBrainz about what the rules cannot place, once and cached — which
     * is experimental and therefore opt-in.
     */
    private val _smartScrobble = MutableStateFlow(prefs.getBoolean(KEY_SMART_SCROBBLE, false))
    val smartScrobble: StateFlow<Boolean> = _smartScrobble.asStateFlow()

    fun setSmartScrobble(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SMART_SCROBBLE, enabled).apply()
        _smartScrobble.value = enabled
    }

    /**
     * On (default): Last.fm and Libre.fm are sent the first act of the credit, because their API holds
     * one artist field and a credit list is a string no artist page owns. Off: they are sent the credit
     * as it stands, guest and all, for a listener whose scrobbles belong on the collaboration's page.
     */
    private val _leadArtistOnly = MutableStateFlow(prefs.getBoolean(KEY_LEAD_ARTIST, true))
    val leadArtistOnly: StateFlow<Boolean> = _leadArtistOnly.asStateFlow()

    fun setLeadArtistOnly(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LEAD_ARTIST, enabled).apply()
        _leadArtistOnly.value = enabled
    }

    private val _useVersionArtist = MutableStateFlow(prefs.getBoolean(KEY_USE_VERSION_ARTIST, false))
    val useVersionArtist: StateFlow<Boolean> = _useVersionArtist.asStateFlow()

    fun setUseVersionArtist(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_USE_VERSION_ARTIST, enabled).apply()
        _useVersionArtist.value = enabled
    }

    fun setScrobblingEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SCROBBLING, enabled).apply()
        _scrobblingEnabled.value = enabled
    }

    fun setSendNowPlaying(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_NOW_PLAYING, enabled).apply()
        _sendNowPlaying.value = enabled
    }

    fun setScrobblePercent(percent: Int) {
        val bounded = percent.coerceIn(5, 100)
        prefs.edit().putInt(KEY_SCROBBLE_PERCENT, bounded).apply()
        _scrobblePercent.value = bounded
    }

    fun setScrobbleCapMinutes(minutes: Int) {
        val bounded = minutes.coerceIn(1, 15)
        prefs.edit().putInt(KEY_SCROBBLE_CAP, bounded).apply()
        _scrobbleCapMinutes.value = bounded
    }

    fun setDeviceRecents(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DEVICE_RECENTS, enabled).apply()
        _deviceRecents.value = enabled
    }

    fun setSleepTimer(endsAtMs: Long, afterTrack: Boolean) {
        prefs.edit()
            .putLong(KEY_SLEEP_ENDS_AT, endsAtMs)
            .putBoolean(KEY_SLEEP_AFTER_TRACK, afterTrack)
            .apply()
        _sleepTimerEndsAtMs.value = endsAtMs
        _sleepAfterTrack.value = afterTrack
    }

    fun setStationMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_STATION, enabled).apply()
        _stationMode.value = enabled
    }

    fun setContinueAfterQueue(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CONTINUE, enabled).apply()
        _continueAfterQueue.value = enabled
    }

    private companion object {
        const val KEY_STATION = "station_mode"
        const val KEY_CONTINUE = "continue_after_queue"
        const val KEY_DEVICE_RECENTS = "device_recents"
        const val KEY_SLEEP_ENDS_AT = "sleep_timer_ends_at"
        const val KEY_SLEEP_AFTER_TRACK = "sleep_after_track"
        const val KEY_SCROBBLING = "scrobbling_enabled"
        const val KEY_NOW_PLAYING = "scrobble_now_playing"
        const val KEY_SCROBBLE_PERCENT = "scrobble_percent"
        const val KEY_SCROBBLE_CAP = "scrobble_cap_minutes"
        const val KEY_SMART_SCROBBLE = "smart_scrobble"
        const val KEY_LEAD_ARTIST = "scrobble_lead_artist"
        const val KEY_USE_VERSION_ARTIST = "scrobble_use_version_artist"
    }
}

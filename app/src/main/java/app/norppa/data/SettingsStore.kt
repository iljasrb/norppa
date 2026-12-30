package app.norppa.data

import android.content.Context
import app.norppa.playback.SleepOptions
import app.norppa.playback.SleepPlan
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

internal enum class PlaylistSource { Local, SoundCloud, Liked }

// Only the two switches persist. Older records also contain manual mix overrides.
internal val djJson = Json { ignoreUnknownKeys = true }

@kotlinx.serialization.Serializable
data class DjSettings(
    val enabled: Boolean = false,
    val wild: Boolean = false,
    @kotlinx.serialization.Transient internal val tempoPercent: Int = 10,
    @kotlinx.serialization.Transient internal val bars: Int = 0,
    @kotlinx.serialization.Transient internal val trimSeconds: Int = 15,
)

/** Behaviour switches that decide how a tap turns into a queue, and how a play turns into a scrobble. */
@Singleton
class SettingsStore @Inject constructor(@ApplicationContext context: Context) {

    private val prefs = context.getSharedPreferences("norppa_settings", Context.MODE_PRIVATE)

    internal fun playlistTab(writable: Boolean): PlaylistSource {
        val saved = prefs.getString(if (writable) "playlist_destination" else "playlist_tab", null)
        return PlaylistSource.entries.firstOrNull {
            it.name == saved && (!writable || it != PlaylistSource.Liked)
        } ?: PlaylistSource.Local
    }

    internal fun rememberPlaylistTab(tab: PlaylistSource) {
        val changes = prefs.edit().putString("playlist_tab", tab.name)
        if (tab != PlaylistSource.Liked) changes.putString("playlist_destination", tab.name)
        changes.apply()
    }

    private val _autoDj = MutableStateFlow(
        runCatching { djJson.decodeFromString<DjSettings>(prefs.getString("auto_dj", null) ?: "{}") }
            .getOrDefault(DjSettings()),
    )
    val autoDj = _autoDj.asStateFlow()

    fun setAutoDj(value: DjSettings) {
        prefs.edit().putString("auto_dj", Json.encodeToString(value)).apply()
        _autoDj.value = value
    }

    private val _stationMode = MutableStateFlow(prefs.getBoolean(KEY_STATION, true))

    /**
     * On (default): a track tapped in a shelf, a search result or the feed starts a station seeded
     * from that track, the way SoundCloud's own player does. Off: the visible list is queued.
     */
    val stationMode: StateFlow<Boolean> = _stationMode.asStateFlow()

    private val _continueAfterQueue = MutableStateFlow(prefs.getBoolean(KEY_CONTINUE, true))

    /** On (default): a playlist or the liked list keeps playing into similar sounds when it runs out. */
    val continueAfterQueue: StateFlow<Boolean> = _continueAfterQueue.asStateFlow()

    private val _haptics = MutableStateFlow(prefs.getBoolean(KEY_HAPTICS, true))
    val haptics = _haptics.asStateFlow()

    fun setHaptics(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_HAPTICS, enabled).apply()
        _haptics.value = enabled
    }

    private val _deviceRecents = MutableStateFlow(prefs.getBoolean(KEY_DEVICE_RECENTS, true))

    /**
     * On (default): the "Recently Played" shelf is this device's own history, which also works
     * offline and while signed out. Off: the one SoundCloud keeps for the account.
     */
    val deviceRecents: StateFlow<Boolean> = _deviceRecents.asStateFlow()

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
     * On (default): the normaliser cleans the upload metadata, and asks MusicBrainz about what the
     * rules cannot place, once and cached. Off: a scrobble carries what SoundCloud gave.
     */
    private val _smartScrobble = MutableStateFlow(prefs.getBoolean(KEY_SMART_SCROBBLE, true))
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

    /** Off (default): every account sees every download. Changed through [app.norppa.playback.DownloadRepository]. */
    private val _separateDownloads = MutableStateFlow(prefs.getBoolean(KEY_SEPARATE_DOWNLOADS, false))
    val separateDownloads: StateFlow<Boolean> = _separateDownloads.asStateFlow()

    fun setSeparateDownloads(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SEPARATE_DOWNLOADS, enabled).apply()
        _separateDownloads.value = enabled
    }

    fun setDeviceRecents(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DEVICE_RECENTS, enabled).apply()
        _deviceRecents.value = enabled
    }

    fun setStationMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_STATION, enabled).apply()
        _stationMode.value = enabled
    }

    fun setContinueAfterQueue(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CONTINUE, enabled).apply()
        _continueAfterQueue.value = enabled
    }

    private val _castEnabled = MutableStateFlow(prefs.getBoolean(KEY_CAST, true))

    /** On (default): the player offers casting to receivers on the local network. */
    val castEnabled: StateFlow<Boolean> = _castEnabled.asStateFlow()

    fun setCastEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CAST, enabled).apply()
        _castEnabled.value = enabled
    }

    private val _coverBackdrop = MutableStateFlow(prefs.getBoolean(KEY_COVER_BACKDROP, true))

    /** On (default): the cover, blurred, is the player's background. */
    val coverBackdrop: StateFlow<Boolean> = _coverBackdrop.asStateFlow()

    fun setCoverBackdrop(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_COVER_BACKDROP, enabled).apply()
        _coverBackdrop.value = enabled
    }

    private val _lyrics = MutableStateFlow(prefs.getBoolean(KEY_LYRICS, true))

    /** On (default): the player looks for timed lyrics, and tells lrclib.net what is playing to do so. */
    val lyrics: StateFlow<Boolean> = _lyrics.asStateFlow()

    fun setLyrics(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LYRICS, enabled).apply()
        _lyrics.value = enabled
    }

    private val _wordLyrics = MutableStateFlow(prefs.getBoolean(KEY_WORD_LYRICS, true))

    /** On (default): lyrics with a time for each word are looked for on betterlyrics.org first. */
    val wordLyrics: StateFlow<Boolean> = _wordLyrics.asStateFlow()

    fun setWordLyrics(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WORD_LYRICS, enabled).apply()
        _wordLyrics.value = enabled
    }

    private val _tracklists = MutableStateFlow(prefs.getBoolean(KEY_TRACKLISTS, true))

    /** On (default): the times in a mix's description become chapters in the player. */
    val tracklists: StateFlow<Boolean> = _tracklists.asStateFlow()

    fun setTracklists(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_TRACKLISTS, enabled).apply()
        _tracklists.value = enabled
    }

    private val _scrobbleChapters = MutableStateFlow(prefs.getBoolean(KEY_SCROBBLE_CHAPTERS, false))

    /** Off (default): a mix is one scrobble. On: each track of its tracklist is one instead. */
    val scrobbleChapters: StateFlow<Boolean> = _scrobbleChapters.asStateFlow()

    fun setScrobbleChapters(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SCROBBLE_CHAPTERS, enabled).apply()
        _scrobbleChapters.value = enabled
    }

    private val _updateCheck = MutableStateFlow(prefs.getBoolean(KEY_UPDATE_CHECK, true))

    /** On (default): opening Settings asks GitHub whether there is a newer version. */
    val updateCheck: StateFlow<Boolean> = _updateCheck.asStateFlow()

    fun setUpdateCheck(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_UPDATE_CHECK, enabled).apply()
        _updateCheck.value = enabled
    }

    private val _timedComments = MutableStateFlow(prefs.getBoolean(KEY_TIMED_COMMENTS, true))

    /** On (default): comments show up over the seek bar at the moment they were made for. */
    val timedComments: StateFlow<Boolean> = _timedComments.asStateFlow()

    fun setTimedComments(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_TIMED_COMMENTS, enabled).apply()
        _timedComments.value = enabled
    }

    private val _coverColour = MutableStateFlow(prefs.getBoolean(KEY_COVER_COLOUR, true))

    /** On (default): the player and the bar take their colours from the cover. */
    val coverColour: StateFlow<Boolean> = _coverColour.asStateFlow()

    fun setCoverColour(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_COVER_COLOUR, enabled).apply()
        _coverColour.value = enabled
    }

    private val _sleepOptions = MutableStateFlow(read<SleepOptions>(KEY_SLEEP_OPTIONS) ?: SleepOptions())

    /** How the sleep timer was set last. */
    val sleepOptions: StateFlow<SleepOptions> = _sleepOptions.asStateFlow()

    fun setSleepOptions(options: SleepOptions) {
        prefs.edit().putString(KEY_SLEEP_OPTIONS, Json.encodeToString(options)).apply()
        _sleepOptions.value = options
    }

    /** The timer that is running, kept so that it outlives the process. */
    var sleepPlan: SleepPlan?
        get() = read(KEY_SLEEP_PLAN)
        set(plan) = prefs.edit().apply {
            if (plan == null) remove(KEY_SLEEP_PLAN) else putString(KEY_SLEEP_PLAN, Json.encodeToString(plan))
        }.apply()

    private inline fun <reified T> read(key: String): T? =
        prefs.getString(key, null)?.let { runCatching { Json.decodeFromString<T>(it) }.getOrNull() }

    private companion object {
        const val KEY_LYRICS = "lyrics"
        const val KEY_WORD_LYRICS = "word_lyrics"
        const val KEY_TRACKLISTS = "tracklists"
        const val KEY_SCROBBLE_CHAPTERS = "scrobble_chapters"
        const val KEY_UPDATE_CHECK = "update_check"
        const val KEY_TIMED_COMMENTS = "timed_comments"
        const val KEY_COVER_COLOUR = "cover_colour"
        const val KEY_SLEEP_OPTIONS = "sleep_options"
        const val KEY_SLEEP_PLAN = "sleep_plan"
        const val KEY_COVER_BACKDROP = "cover_backdrop"
        const val KEY_STATION = "station_mode"
        const val KEY_CONTINUE = "continue_after_queue"
        const val KEY_CAST = "cast_enabled"
        const val KEY_DEVICE_RECENTS = "device_recents"
        const val KEY_SEPARATE_DOWNLOADS = "separate_downloads"
        const val KEY_SCROBBLING = "scrobbling_enabled"
        const val KEY_HAPTICS = "haptics"
        const val KEY_NOW_PLAYING = "scrobble_now_playing"
        const val KEY_SCROBBLE_PERCENT = "scrobble_percent"
        const val KEY_SCROBBLE_CAP = "scrobble_cap_minutes"
        const val KEY_SMART_SCROBBLE = "smart_scrobble"
        const val KEY_LEAD_ARTIST = "scrobble_lead_artist"
        const val KEY_USE_VERSION_ARTIST = "scrobble_use_version_artist"
    }
}

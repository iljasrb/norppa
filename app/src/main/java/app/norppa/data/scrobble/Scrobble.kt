package app.norppa.data.scrobble

import java.net.URLEncoder

/**
 * What issue #3 asks to submit to. Last.fm and Libre.fm speak the same Audioscrobbler 2.0 API, so one
 * client serves both; ListenBrainz has its own JSON API and a token instead of a session key.
 */
enum class ScrobbleService(val label: String) {
    LASTFM("Last.fm"),
    LIBREFM("Libre.fm"),
    LISTENBRAINZ("ListenBrainz"),
    ;

    val isAudioscrobbler: Boolean get() = this != LISTENBRAINZ

    /** Libre.fm runs GNU FM, which answers the same methods under `/2.0/`. */
    val apiHost: String
        get() = when (this) {
            LIBREFM -> "https://libre.fm/2.0/"
            else -> "https://ws.audioscrobbler.com/2.0/"
        }

    /**
     * Where the user approves the request token. Last.fm answers the approval by redirecting to the
     * callback with `?token=`; GNU FM keeps the token it was handed and only shows a confirmation
     * page, so the app asks the user to say when it is done.
     */
    fun authPage(apiKey: String, token: String?): String {
        val key = URLEncoder.encode(apiKey, "UTF-8")
        return when (this) {
            LIBREFM -> "https://libre.fm/api/auth/?api_key=$key" +
                "&token=${URLEncoder.encode(token.orEmpty(), "UTF-8")}"
            else -> "https://www.last.fm/api/auth/?api_key=$key" +
                "&cb=${URLEncoder.encode(LASTFM_CALLBACK, "UTF-8")}"
        }
    }

    private companion object {
        /**
         * Last.fm wants a callback on the auth request. It is never loaded: the WebView stops the
         * navigation and reads `token` out of it, and Last.fm's own registered callback is read the
         * same way if an account has one.
         */
        const val LASTFM_CALLBACK = "https://localhost/norppa-scrobble"
    }
}

/**
 * How much of a track has to play before it counts as a scrobble: [percent] of it, and never more than
 * [capMinutes]. Half the track, at most four minutes, is the rule Last.fm's own clients use.
 */
fun scrobbleThresholdMs(durationMs: Long, percent: Int, capMinutes: Int): Long {
    val share = durationMs.coerceAtLeast(0L) * percent.coerceIn(5, 100) / 100
    return share.coerceAtMost(capMinutes.coerceIn(1, 15) * 60_000L)
}

/** What a scrobble submission needs, lifted out of [app.norppa.data.model.Track] once per play. */
data class ScrobbleTrack(
    val artist: String,
    val title: String,
    val album: String?,
    val durationSeconds: Long,
    val isrc: String?,
    /** Epoch seconds when the track started; last.fm back-dates the scrobble with it. */
    val startedAt: Long,
)

/**
 * What the next scrobble of a track would say, worked out without sending it: the two names that
 * matter, its album, and whether smart scrobbling is the thing that chose them. Shown in the
 * player's info sheet so the fields a service receives are never a mystery.
 */
data class ScrobblePreview(
    val artist: String,
    val title: String,
    val album: String?,
    /** The experimental switch is on. Whatever [rewritten] says, the rules were asked. */
    val smart: Boolean,
    /** …and it changed artist or title, rather than agreeing with what SoundCloud states. */
    val rewritten: Boolean,
    /**
     * The upload credits several acts at once, so the scrobble itself will ask MusicBrainz what the
     * recording is filed under. The names above are the rules' answer until that comes back.
     */
    val pending: Boolean = false,
)

/** The pair `auth.getSession` hands back. */
data class ScrobbleSession(val key: String, val username: String)

/** One service's state for the settings screen. [error] is the last thing that went wrong, unsaved. */
data class ScrobbleAccount(
    val service: ScrobbleService,
    val enabled: Boolean = false,
    /** A session key (or token) is on file and submissions can be signed. */
    val connected: Boolean = false,
    val username: String? = null,
    val error: String? = null,
)

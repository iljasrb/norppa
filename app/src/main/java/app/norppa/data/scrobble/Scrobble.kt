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
    /** How the answer was reached, for the player's info tab. Null when nothing was parsed. */
    val trace: ScrobbleTrace? = null,
    /**
     * A service is enabled and signed in, so this reading will really be sent. When false the sheet
     * still shows the reading and its reasoning — a listener checking whether smart scrobbling reads
     * their music right should not have to connect an account first — but says nothing is submitted.
     */
    val connected: Boolean = true,
)

/**
 * The work behind one scrobble, written out.
 *
 * The player shows this so that a rewritten artist is never a mystery: which stage decided, on what
 * evidence, how sure it is, and which readings lost. It is data, not text — the UI decides how to draw
 * it, and the same structure feeds the debug log.
 */
data class ScrobbleTrace(
    /** 0..1, calibrated: what the parser itself thought before any lookup. */
    val confidence: Double,
    /** Where the final answer came from: [TRACE_SEAL], [TRACE_WAVE] or [TRACE_BRAINZ]. */
    val decidedBy: String,
    /** The version this audio is, when the title named one ("Edit", "Remix", "VIP"). */
    val version: String? = null,
    /** Who made that version. They belong in the title, not in the artist field. */
    val versionArtists: List<String> = emptyList(),
    val stages: List<TraceStage> = emptyList(),
    /** Readings that were considered and lost, best first, with the score they reached. */
    val rejected: List<TraceReading> = emptyList(),
    /** The questions asked of MusicBrainz, in order, and what came back. */
    val dialogue: List<TraceExchange> = emptyList(),
    /** True while the catalogue is being asked about this very track. */
    val asking: Boolean = false,
    /**
     * The local reading is thin enough that asking the catalogue is worth a request. The player shows
     * the wave turning for as long as [asking] lasts; this is what starts it.
     */
    val wantsCatalogue: Boolean = false,
    /** The listener corrected this track, so nothing below was consulted. */
    val corrected: Boolean = false,
) {
    companion object {
        const val TRACE_SEAL = "seal"
        const val TRACE_WAVE = "wave"
        const val TRACE_BRAINZ = "brainz"
        const val TRACE_LISTENER = "listener"
    }
}

/** One stage of the reasoning: the local read, or the catalogue's verdict. */
data class TraceStage(
    /** [ScrobbleTrace.TRACE_SEAL] or [ScrobbleTrace.TRACE_BRAINZ]. */
    val stage: String,
    val headline: String,
    val rows: List<TraceRow> = emptyList(),
)

/** One piece of evidence: what was noticed, what it said, and how much it weighed. */
data class TraceRow(val label: String, val detail: String, val weight: Double)

/** A reading that lost, and how close it came. */
data class TraceReading(val artist: String, val title: String, val score: Double)

/** One turn of the MusicBrainz dialogue. */
data class TraceExchange(val question: String, val answer: String)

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

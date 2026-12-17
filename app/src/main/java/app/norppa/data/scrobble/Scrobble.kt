package app.norppa.data.scrobble

import app.norppa.data.scrobble.parse.Text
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
    /**
     * The credit behind [artist], in credit order. [artist] is the joined display string; this list is
     * what a service that can only take one artist reads its `artist` field from.
     */
    val artistCredits: List<String> = emptyList(),
    val title: String,
    val album: String?,
    val durationSeconds: Long,
    val isrc: String?,
    /** The MusicBrainz recording id, when smart scrobbling found one. Sent as `mbid[0]` / `recording_mbid`. */
    val mbid: String? = null,
    /**
     * The acts of the credit, by MBID, in credit order — sent whenever they are known, not only when a
     * recording verdict landed, so ListenBrainz can map a multi-act listen even without a recording.
     */
    val artistMbids: List<String> = emptyList(),
    /**
     * The release the identified recording first appeared on; sent as `release_mbid` next to the
     * recording id, so it rides the same identification.
     */
    val releaseMbid: String? = null,
    /** The upload's own genre, sent to ListenBrainz as `tags` — raw, never normalized. */
    val tags: List<String> = emptyList(),
    /** Epoch seconds when the track started; last.fm back-dates the scrobble with it. */
    val startedAt: Long,
    /**
     * Whether the one-artist services get the lead act alone. Off sends them [artist] whole, for a
     * listener who would rather the play landed on the collaboration's page than on the first act's.
     */
    val leadArtistOnly: Boolean = true,
) {
    /**
     * The lead act of the credit, which is what the Audioscrobbler API takes as `artist`: a credit
     * list is a string no artist page owns, so Last.fm and Libre.fm get the first act only. The
     * joined string stays available as [artist] for services that take one string.
     *
     * A guest goes too. "A feat. B" is one artist field to a service with one artist field, and
     * filing the play under "A feat. B" opens a page for an act called "A feat. B". The cut is here
     * and not in the split, which keeps "Maker featuring Other" whole because the catalogue files
     * that as one act's name: only the marker a scrobble writes leaves the guest outside the field.
     */
    val leadArtist: String
        get() = if (leadArtistOnly) leadArtistOf(artist, artistCredits) else artist
}

/** The guest marker a credit list carries: "A feat. B", "A ft. B", "A featuring B". */
private val FEAT_HEAD = Regex("\\s+(?:feat\\.?|ft\\.?|featuring)\\s+", RegexOption.IGNORE_CASE)

/**
 * The act a service with one artist field files a play under: the first of the credit, and no guest.
 *
 * "A feat. B" is one string in one field, and a play filed under it opens an artist page with that
 * name. The guest is cut here rather than in the split, which keeps "Maker featuring Other" whole
 * because the catalogue files that as one act's name: only the marker a scrobble writes moves a guest
 * out of the artist field.
 */
private fun leadArtistOf(artist: String, credits: List<String>): String {
    val act = credits.firstOrNull()?.takeIf { it.isNotBlank() }
        ?: Text.creditNames(artist).firstOrNull()
        ?: artist
    return act.split(FEAT_HEAD).firstOrNull()?.trim().orEmpty().ifEmpty { act }
}

/**
 * What the next scrobble of a track would say, worked out without sending it: the two names that
 * matter, its album, and whether smart scrobbling is the thing that chose them. Shown in the
 * player's info sheet so the fields a service receives are never a mystery.
 */
data class ScrobblePreview(
    val artist: String,
    val title: String,
    /** The experimental switch is on, so the parser was asked for these names. */
    val smart: Boolean,
    /**
     * The scrobble of this track will ask MusicBrainz, and this preview neither waited for that nor
     * asked it itself: the upload credits several acts at once, the reading is too thin to ship as it
     * stands, the act is the account's own name, or the title named no act at all — and nothing is on
     * file for the track yet. The names above are the rules' answer until that comes back.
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
    /**
     * The act Last.fm and Libre.fm will be sent: the first of the credit, because their API has one
     * artist field. Kept beside [artist] so the sheet can say which name each service files the play
     * under — shown alone, [artist] promises a credit list to a service that receives one name.
     */
    val leadArtist: String = leadArtistOf(artist, emptyList()),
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
    /** Where the final answer came from: [TRACE_SEAL] or [TRACE_BRAINZ]. */
    val decidedBy: String,
    /** The version this audio is, when the title named one ("Edit", "Remix", "VIP"). */
    val version: String? = null,
    /** Who made that version. They belong in the title, not in the artist field. */
    val versionArtists: List<String> = emptyList(),
    val stages: List<TraceStage> = emptyList(),
    /**
     * What the parser decided, one sentence per decision, in the order it decided them — the dash it
     * split on, the version that owns the audio, the featured act it moved. The player draws these as
     * the steps of its timeline, which is why they are written for a person, not for a log.
     */
    val reasons: List<String> = emptyList(),
    /** The upload title cut into the pieces the reading used, in the order it was typed. */
    val chunks: List<TitleChunk> = emptyList(),
    /** True while the catalogue is being asked about this very track. */
    val asking: Boolean = false,
    /**
     * An answer about this track is already on file — the catalogue's verdict, or a concluded "it holds
     * nothing under this name". Either way the scrobble will not ask again, which is what the sheet
     * needs to know before promising that it will.
     */
    val onFile: Boolean = false,
    /**
     * The local reading is thin enough that asking the catalogue is worth a request, and nothing is on
     * file for it yet. The player shows the wave turning for as long as [asking] lasts; this is what
     * starts it.
     */
    val wantsCatalogue: Boolean = false,
    /** The listener corrected this track, so nothing below was consulted. */
    val corrected: Boolean = false,
) {
    companion object {
        const val TRACE_SEAL = "seal"
        const val TRACE_BRAINZ = "brainz"
        const val TRACE_LISTENER = "listener"
    }
}

/** One stage of the reasoning: the local read, or the catalogue's verdict. */
data class TraceStage(
    /** [ScrobbleTrace.TRACE_SEAL], [ScrobbleTrace.TRACE_BRAINZ] or [ScrobbleTrace.TRACE_LISTENER]. */
    val stage: String,
    /** What this stage found, in a few words: the catalogue's recording, or who answered. */
    val headline: String,
    val rows: List<TraceRow> = emptyList(),
)

/** One piece of evidence: what was noticed, and how much it weighed. */
data class TraceRow(val label: String, val weight: Double)

/**
 * One piece of the upload title as it was typed, and what the scrobble did with it. The player draws
 * these as the steps of its timeline, so the cut is visible without a sentence describing it.
 */
data class TitleChunk(val text: String, val role: ChunkRole)

enum class ChunkRole {
    /** The side the scrobble credits. */
    ACT,

    /** The song. */
    SONG,

    /** A version bracket, which stays in the title. */
    VERSION,

    /** A featured act, which moves into the artist field. */
    FEATURED,

    /** Promo debris, cut from both fields. */
    JUNK,
}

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

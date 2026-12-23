package app.norppa.data.scrobble

import app.norppa.data.model.Track
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import app.norppa.data.scrobble.parse.Text
import app.norppa.data.scrobble.parse.VersionType

/** Where a cleaned artist/title came from. Also what the debug log prints. */
enum class IdentitySource {
    /** A dash prefix in the title, corroborated by publisher metadata or by the uploader's name. */
    PREFIX_WITH_PUBLISHER,

    /** SoundCloud's own publisher metadata named the artist. */
    PUBLISHER,

    /** The uploader's labelled majority says who the artist is. */
    UPLOADER,

    /** A bootleg or mashup: the person who made it is the artist, whoever sang the original. */
    BOOTLEG,

    /** MusicBrainz, by ISRC or by a high-scoring search. */
    MUSICBRAINZ,

    /** The dash reads the other way round: the credit trails the song ("Title - Artist"). */
    DASH_FLIP,

    /** A chain of versions: whoever made the last stage owns the file that is playing. */
    VERSION_MAKER,

    /** The listener corrected it in the player, and the answer is remembered. */
    OVERRIDE,

    /** Nothing was confident enough; the upload metadata goes out untouched. */
    RAW,
}

data class ScrobbleIdentity(
    val artist: String,
    /**
     * The credit as the truth of the reading: the acts in credit order. [artist] is the rendered
     * display string derived from this list, so the payload layer can choose per service.
     */
    val artistCredits: List<String> = emptyList(),
    val title: String,
    val source: IdentitySource,
    /** The version this audio is, when the title named one. */
    val version: VersionType? = null,
    /** The makers named in the upload's version credits, in order. */
    val versionArtists: List<String> = emptyList(),
    val finalVersionArtists: List<String> = emptyList(),
    /**
     * The MusicBrainz recording the catalogue named, when it named one. Both scrobbling APIs take it as
     * the field that ties a play to one recording, so a lookup that settled the identity also settles
     * this.
     */
    val mbid: String? = null,
    /** The acts on the credit, by MBID, in credit order; empty unless the catalogue named them. */
    val artistMbids: List<String> = emptyList(),
    /**
     * The release the identified recording first appeared on, when the catalogue named one. Only
     * ever set together with [mbid]: it fills the album a scrobble would otherwise send without
     * one and goes to ListenBrainz as `release_mbid`, so it rides the same identification.
     */
    val releaseMbid: String? = null,
    val releaseTitle: String? = null,
    /**
     * The catalogue named this very recording, so its spelling of the act is a fact about the act and
     * may be remembered as one. False for everything the parser read alone.
     */
    val exactMatch: Boolean = false,
    /**
     * The catalogue's answer only respelled the credit — same letters, its own spacing, case or
     * punctuation. Enough to remember how an account spells itself, never enough to rename an act.
     */
    val foldEqual: Boolean = false,
    /** How sure the parser was, 0..1. The info sheet shows this and the reason. */
    val confidence: Double = 1.0,
    /** The human-readable evidence, in the order that decided it. */
    val reasons: List<String> = emptyList(),
    /** The catalogue should have been asked about this and could not be: a later try may settle it. */
    val unsettled: Boolean = false,
    /** A guess that nothing confirmed, worth a look by somebody who can hear the track. */
    val doubtful: Boolean = false,
)

/** Apply the version artist preference at submission time, after lookup and manual corrections. */
internal fun ScrobbleIdentity.withVersionArtistCredit(): ScrobbleIdentity {
    if (source == IdentitySource.OVERRIDE) return this
    val credits = finalVersionArtists.map { Naming.plain(it).trim() }.filter { it.isNotEmpty() }
    val versionArtist = credits.joinToString(" & ")
    if (versionArtist.isEmpty() || versionArtist == artist) return this
    return copy(
        artist = versionArtist,
        artistCredits = credits,
        mbid = null,
        artistMbids = emptyList(),
        releaseMbid = null,
        releaseTitle = null,
    )
}

/**
 * What the bundled artifact and the corpus on this phone teach the parser.
 *
 * Only two of these are read while reading a title: [knownArtists], which says whether a piece of a
 * title is the name of an act, and [decorations], the words an account adds to its own name. The
 * [weights] are the orientation table, when an artifact carries a fitted one.
 *
 * @param knownArtists folded publisher-artist names: the vocabulary of artists the corpus knows.
 * @param decorations folded words that decorate an uploader's name ("official", "records") and never
 *   form part of an artist's name, so "Maker(DJ)" can still be read as "Maker".
 */
class ScrobbleModel(
    val knownArtists: Set<String> = emptySet(),
    val decorations: Set<String> = emptySet(),
    /** The fitted orientation weights that came with the artifact, if any. */
    val weights: Map<String, Double> = emptyMap(),
)

/**
 * The model the parser reads titles with: the shipped artifact, plus the one habit this phone can
 * learn — which words an account adds to its own name.
 *
 * Nothing here decides what counts as an artist. The vocabulary is the mined artifact's and only the
 * artifact's, because a name that just one phone has seen was measured to swing orientation decisions
 * without resolving anything.
 */
object ScrobbleRules {

    /** A decoration has to appear in this many different uploader names before it is learned. */
    private const val MIN_DECOR_USERS = 2

    /** The empty model, which reads every title exactly as the artifact does. */
    private val NO_MODEL = ScrobbleModel()

    /** Lenient by design: a newer bundled model may carry keys this build does not read yet. */
    private val BUNDLED_JSON = Json { ignoreUnknownKeys = true }

    /**
     * One track reduced to the fields the model learns from, so a corpus of seen tracks can be mined
     * without keeping their JSON around.
     */
    data class CorpusSample(
        val title: String,
        val uploader: String,
        /** The publisher credit, empty for an unreleased upload. */
        val artist: String,
        val album: String,
        val genre: String = "",
    ) {
        companion object {
            fun of(track: Track) = CorpusSample(
                title = track.title,
                uploader = track.artist,
                artist = publishedArtist(track).orEmpty(),
                album = track.publisher_metadata?.album_title.orEmpty(),
                genre = track.genre.orEmpty(),
            )
        }
    }

    /** The model mined from the given tracks alone. */
    fun modelFrom(tracks: List<Track>): ScrobbleModel {
        val samples = tracks.map(CorpusSample::of)
        return ScrobbleModel(
            knownArtists = vocabulary(samples),
            decorations = decorations(samples),
        )
    }

    /**
     * The bundled public model plus what this phone has seen.
     *
     * The vocabulary is the bundled one and only the bundled one; the decorations are unioned, and
     * this phone's own observation wins for a word both know, because it is the more recent evidence.
     */
    fun merge(base: ScrobbleModel, corpus: List<CorpusSample>): ScrobbleModel {
        if (corpus.isEmpty()) return base
        return ScrobbleModel(
            knownArtists = base.knownArtists,
            decorations = base.decorations + decorations(corpus),
            weights = base.weights,
        )
    }

    /** The shipped, mined-from-public-data model. Empty when the asset is missing or unreadable. */
    fun fromBundled(text: String): ScrobbleModel {
        val dto = runCatching {
            BUNDLED_JSON.decodeFromString(BundledModel.serializer(), text)
        }.getOrNull() ?: return NO_MODEL
        val artists = mutableSetOf<String>()
        dto.artists.forEach { raw ->
            val artist = clearArtist(raw)
            val folded = fold(artist)
            if (artist.isEmpty() || folded.isEmpty()) return@forEach
            artists += folded
        }
        return ScrobbleModel(
            knownArtists = artists,
            decorations = dto.decorations.toSet(),
            weights = dto.weights,
        )
    }

    /** The artist names a corpus carries, folded. */
    private fun vocabulary(samples: List<CorpusSample>): Set<String> {
        val known = mutableSetOf<String>()
        samples.forEach { sample ->
            // A label that folds to nothing (".", "=(") is junk, and an empty fold in the vocabulary
            // would make every piece of punctuation look like a known artist.
            val folded = fold(clearArtist(sample.artist))
            if (folded.isNotEmpty()) known += folded
        }
        return known
    }

    /**
     * Words that decorate an account's name rather than belonging to an act: "Kontor Records Promo" is
     * an account, and "promo" is what the account is. A word qualifies when two different accounts use
     * it and no publisher artist or album title in the corpus ever does.
     */
    private fun decorations(samples: List<CorpusSample>): Set<String> {
        val usersOfWord = mutableMapOf<String, MutableSet<String>>()
        val labelText = StringBuilder()
        samples.forEach { sample ->
            labelText.append(fold(sample.artist + " | " + sample.album)).append(" || ")
            val uploader = fold(sample.uploader)
            Text.words(uploader).forEach { word -> usersOfWord.getOrPut(word) { mutableSetOf() } += uploader }
        }
        val labels = labelText.toString()
        return usersOfWord.mapNotNull { (word, users) ->
            if (users.size >= MIN_DECOR_USERS && word.length >= 2 && !labels.contains(word)) word else null
        }.toSet()
    }

    /** The on-disk shape of the bundled model, written by the mining script in the repo. */
    @Serializable
    private data class BundledModel(
        val version: Int = 1,
        val tracks: Int = 0,
        val artists: List<String> = emptyList(),
        val decorations: List<String> = emptyList(),
        /** Fitted by the weight miner; absent in older artifacts. */
        val weights: Map<String, Double> = emptyMap(),
    )

    fun publishedArtist(track: Track): String? =
        track.publisher_metadata?.artist?.takeIf { it.isNotBlank() }

    /** `(remixed by X)`, `(prod. Y)` and friends belong in neither artist nor the scrobble. */
    fun clearArtist(artist: String): String {
        val cleared = ARTIST_TAIL.replace(artist, " ")
        return Text.collapse(cleared).trim(' ', ',', ';')
    }

    /**
     * Lowercased, unaccented, with every credit separator flattened, for comparing names only.
     *
     * One implementation, shared with the parser: two folds that disagree would make the mined
     * vocabulary miss names it carries.
     */
    fun fold(name: String): String = Text.fold(name)

    /**
     * The first act of a credit list, folded. A catalogue query asks for one name, and a SoundCloud
     * blob like "DJ Distortion X Mc Raw X Bass D X King Matthew" never matches anything as a whole —
     * the first credit is the one a catalogue entry is most likely to name.
     */
    fun firstCreditName(name: String): String = credits(name).firstOrNull() ?: fold(name)

    /**
     * Whether the catalogue is worth a request for this upload, given the answer we would send.
     *
     * Five things make it worth one: an ISRC, which names the recording exactly and is what lets a
     * service file the play against it; a reading too thin to stand on its own; a credit that lists
     * several acts at once — "A & B", "A X B" is a string no artist page answers to, so only a
     * catalogue can split it; an orientation the parser itself is unsure of, because only a catalogue
     * can say whether the two halves are the wrong way round; and a title that named no act at all,
     * which is the one case where the catalogue is not confirming a reading but supplying it.
     *
     * That last one used to be excluded by accident: a reading with no act in it carries a confidence
     * of 1.0, because there is nothing to doubt about a decision that was never taken, and 1.0 reads
     * as "certain" to every other test here. The answer that went out was the upload's own signature,
     * while the question that would have found the act — the song alone — was never asked.
     *
     * An act that is only the account's own name is the one reading [namedNobody] must not speak for:
     * there the act is not in doubt, only its spelling, so the caller passes the flag only when the
     * artist field holds something other than a signature. `TrackNormalizer` is where that precedence
     * lives, for the scrobble and for the info sheet alike.
     *
     * A confident reading of a single act that nobody doubts is still taken as final: the answer is
     * cached for months once it is bought, but a lookup for every track a listener plays is not what a
     * public one-request-per-second service is for.
     */
    fun worthAskingCatalogue(
        isrc: String?,
        confidence: Double,
        artist: String,
        swapSuspected: Boolean = false,
        namedNobody: Boolean = false,
        hasVersion: Boolean = false,
    ): Boolean = isrc != null || hasVersion || namedNobody || confidence < THIN_ENOUGH ||
        listsSeveralActs(artist) || swapSuspected

    /**
     * Whether the act credited is nothing but the account's own name, with no independent witness.
     *
     * The uploader's account name is the weakest source of how an act spells itself: an account called
     * "Maker A" may be filed by a catalogue as "MakerA", and the difference is not something
     * any rule about titles can see. A publisher credit naming something *else* is a second witness and
     * rules this out; so does a name that is not the account's.
     *
     * A publisher credit that is the account's own name is not that second witness. SoundCloud fills
     * `publisher_metadata.artist` from the uploader, so an account called "Maker A" carries
     * "Maker A" there on every upload it makes: the same source saying the same thing twice is not
     * a corroboration, and counting it as one is what kept that act scrobbling as the account.
     *
     * What it buys is one artist-name question and no recording search — see
     * [MusicBrainzDialogue.resolve]'s `spellingOnly`. The reading itself is not in doubt, so nothing
     * here is allowed to change who the act is.
     */
    fun actIsOnlyTheAccount(artist: String, uploader: String, publisherArtist: String?): Boolean {
        val act = fold(artist)
        val account = fold(uploader)
        if (act.isEmpty() || account.isEmpty()) return false
        val publisher = fold(publisherArtist.orEmpty())
        if (publisher.isNotEmpty() && publisher != account) return false
        return act == account
    }

    /**
     * Below this the parser's own reading is thin enough that the catalogue should be asked. The
     * parser's confidence is a margin heuristic and not a calibrated probability, so this is set where
     * it stops distinguishing: everything a listener would call a guess is already under it.
     */
    const val THIN_ENOUGH = 0.88

    /** Whether the credit names more than one act, in any of the ways uploaders write several. */
    fun listsSeveralActs(artist: String): Boolean = credits(artist).size > 1

    /**
     * Several acts joined by a stylised x — "DJ Distortion X Mc Raw X Bass D X King Matthew". It is a
     * credit list an uploader typed, not a name any catalogue holds, so it is worth asking one what
     * the recording is actually filed under.
     */
    fun isXSeparated(name: String): Boolean = X_SEPARATED.containsMatchIn(name)

    private fun credits(name: String): Set<String> = CREDIT_SPLIT.split(name)
        .mapNotNull { part -> fold(part).takeIf { it.isNotEmpty() } }
        .toSet()

    private val ARTIST_TAIL = Regex(
        "\\s*\\((?:remixed|remix|prod\\.?|produced)\\b[^)]*\\)",
        RegexOption.IGNORE_CASE,
    )

    /** The stylised x between credits: written with spaces, unlike "Xzibit" or "Skrillex". */
    private val X_SEPARATED = Regex("\\s+(?:x|×)\\s+", RegexOption.IGNORE_CASE)

    private val CREDIT_SPLIT = Regex(
        "\\s*(?:,|;(?=\\s)|(?<=\\s);|&|\\bx\\b|×|/|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bvs\\.?\\b)\\s*",
        RegexOption.IGNORE_CASE,
    )
}

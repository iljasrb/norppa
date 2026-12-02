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
    val title: String,
    val source: IdentitySource,
    /** The version this audio is, when the title named one. */
    val version: VersionType? = null,
    /** Who made that version; kept in the title, not in the artist field. */
    val versionArtists: List<String> = emptyList(),
    /**
     * The MusicBrainz recording the catalogue named, when it named one. Both scrobbling APIs take it as
     * the field that ties a play to one recording, so a lookup that settled the identity also settles
     * this.
     */
    val mbid: String? = null,
    /** The acts on the recording's credit, by MBID, in credit order; empty unless a recording named them. */
    val artistMbids: List<String> = emptyList(),
    /** How sure the parser was, 0..1. The info sheet shows this and the reason. */
    val confidence: Double = 1.0,
    /** The human-readable evidence, in the order that decided it. */
    val reasons: List<String> = emptyList(),
)

/**
 * What the bundled artifact and the corpus on this phone teach the parser.
 *
 * Only two of these are read while reading a title: [knownArtists], which says whether a piece of a
 * title is the name of an act, and [decorations], the words an account adds to its own name. The
 * [weights] are the orientation table, when an artifact carries a fitted one.
 *
 * @param knownArtists folded publisher-artist names: the vocabulary of artists the corpus knows.
 * @param knownCredits the same vocabulary split on its credit separators, so that "Dr. Donk" is
 *   recognised inside a publisher blob like "Maker & Other".
 * @param decorations folded words that decorate an uploader's name ("official", "records") and never
 *   form part of an artist's name, so "Maker(DJ)" can still be read as "Maker".
 */
class ScrobbleModel(
    val knownArtists: Set<String> = emptySet(),
    val decorations: Set<String> = emptySet(),
    val knownCredits: Set<String> = emptySet(),
    /** The fitted orientation weights that came with the artifact, if any. */
    val weights: Map<String, Double> = emptyMap(),
) {
    val isEmpty: Boolean
        get() = knownArtists.isEmpty() && decorations.isEmpty() && knownCredits.isEmpty()

    /** Everything the corpus has ever called an artist, whole or as one credit of several. */
    val vocabulary: Set<String>
        get() = if (knownCredits.isEmpty()) knownArtists else knownArtists + knownCredits
}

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
            knownArtists = vocabulary(samples).first,
            knownCredits = vocabulary(samples).second,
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
            knownCredits = base.knownCredits,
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
        val artistCredits = mutableSetOf<String>()
        dto.artists.forEach { raw ->
            val artist = clearArtist(raw)
            val folded = fold(artist)
            if (artist.isEmpty() || folded.isEmpty()) return@forEach
            artists += folded
            artistCredits += credits(artist)
        }
        return ScrobbleModel(
            knownArtists = artists,
            decorations = dto.decorations.toSet(),
            knownCredits = artistCredits,
            weights = dto.weights,
        )
    }

    /** The artist names a corpus carries, folded, plus the individual credits inside them. */
    private fun vocabulary(samples: List<CorpusSample>): Pair<Set<String>, Set<String>> {
        val known = mutableSetOf<String>()
        val knownCredits = mutableSetOf<String>()
        samples.forEach { sample ->
            // A label that folds to nothing (".", "=(") is junk, and an empty fold in the vocabulary
            // would make every piece of punctuation look like a known artist.
            val artist = clearArtist(sample.artist)
            val folded = fold(artist)
            if (artist.isEmpty() || folded.isEmpty()) return@forEach
            known += folded
            knownCredits += credits(artist)
        }
        return known to knownCredits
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
     * Three things make it worth one: an ISRC, which names the recording exactly and is what lets a
     * service file the play against it; a reading too thin to stand on its own; and a credit that lists
     * several acts at once — "A & B", "A X B" is a string no artist page answers to, so only a
     * catalogue can split it. A confident reading of a single act is taken as final: a lookup per play
     * is not what a public one-request-per-second service is for.
     */
    fun worthAskingCatalogue(isrc: String?, confidence: Double, artist: String): Boolean =
        isrc != null || confidence < THIN_ENOUGH || listsSeveralActs(artist)

    /** Below this the parser's own reading is thin enough that the catalogue should be asked. */
    const val THIN_ENOUGH = 0.82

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
        "\\s*(?:,|;|&|\\bx\\b|×|/|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bvs\\.?\\b)\\s*",
        RegexOption.IGNORE_CASE,
    )
}

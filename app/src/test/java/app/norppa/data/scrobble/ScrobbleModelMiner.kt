package app.norppa.data.scrobble

import app.norppa.data.model.Track
import app.norppa.data.scrobble.parse.ScrobbleWeights
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Mines the shipped scrobble model out of a corpus of public SoundCloud tracks.
 *
 * Not a test in the usual sense: it is the build step that produces
 * `src/main/assets/scrobble_model.json`, and it runs `ScrobbleRules` itself so the artifact can never
 * drift from the rules that read it. It is skipped unless a corpus is supplied:
 *
 * ```
 * SCROBBLE_CORPUS=/tmp/public/corpus.json ./gradlew :app:testDebugUnitTest \
 *     --tests 'app.norppa.data.scrobble.ScrobbleModelMiner'
 * ```
 *
 * The corpus is built by `tools/scrobble-corpus/fetch.py` from public charts, public search and
 * public artist pages, fetched anonymously. No user data goes in, and nothing personal comes out:
 * the artifact holds artist names, account habits and promo phrases.
 */
class ScrobbleModelMiner {

    private val writer = Json { encodeDefaults = true }

    /**
     * A name only enters the vocabulary when this many different accounts use it. Measured on 30k
     * public tracks: names carried by a single account are what make the rules read a genre word
     * ("Slowed", "Euphoric") as an artist, and pruning them costs no precision but wins coverage.
     */
    private val minNameUploaders = 2

    /**
     * A one-word catalogue name used this often as a word in song titles is a word first and a name
     * second. Measured on 1.4M MusicBrainz titles, where "love" is a word in 37k of them, "night" in
     * 10k and "symphony" in 1k. At this bar 729 of 49k names go, and they are names no act should win
     * on: "Remix", "Mix", "Instrumental", "The", "Free", "Symphony". Two-word names are never touched,
     * and "nirvana" (210), "eden" (348) and "adele" (40) all stay.
     */
    private val minTitleWordUses = 1000

    @Test
    fun mine() {
        val corpusPath = System.getenv("SCROBBLE_CORPUS")
        assumeTrue("no SCROBBLE_CORPUS, nothing to mine", !corpusPath.isNullOrBlank())
        val out = File(System.getenv("SCROBBLE_OUT") ?: "src/main/assets/scrobble_model.json")
        // Optional, and the reason the shipped model is worth anything: the artist vocabulary mined
        // from the MusicBrainz canonical dump, one count<TAB>name per line, most frequent first.
        val mbArtists = System.getenv("SCROBBLE_MB_ARTISTS")?.let { path ->
            File(path).takeIf { it.isFile }?.readLines()?.mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size < 2) null else parts[0].toIntOrNull()?.let { it to parts[1].trim() }
            }.orEmpty()
        }.orEmpty()
        // Optional, and the correction for the one weakness of a name list: some names are words.
        // "Symphony", "Night" and "Love" are artists in the dump and also song titles, so a title that
        // says `Beethoven - Symphony (RVNS Mashup)` looks like it names Symphony as the act. The
        // counts are of words on the song side of MusicBrainz titles, from mb_titlewords.py.
        val titleWords: Map<String, Int> = System.getenv("SCROBBLE_MB_WORDS")?.let { path ->
            File(path).takeIf { it.isFile }?.readLines()?.mapNotNull { line ->
                val parts = line.split('\t')
                val count = parts.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
                val word = parts.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return@mapNotNull null
                word to count
            }?.toMap()
        } ?: emptyMap()
        // Optional: the fitted orientation weights, one name<TAB>value per line. Only the names the
        // parser actually scores are taken, so a stale or foreign table cannot drift the model.
        val fitted = System.getenv("SCROBBLE_FITTED_WEIGHTS")?.let { path ->
            val known = ScrobbleWeights.DEFAULT.asMap().keys
            File(path).takeIf { it.isFile }?.readLines()?.mapNotNull { line ->
                val parts = line.split('\t')
                val value = parts.getOrNull(1)?.toDoubleOrNull() ?: return@mapNotNull null
                val name = parts[0].trim()
                if (name !in known) {
                    println("weight $name is not a scored feature, dropped")
                    return@mapNotNull null
                }
                name to value
            }?.toMap().orEmpty()
        }.orEmpty()

        val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
            coerceInputValues = true
        }
        val tracks = json
            .decodeFromString(ListSerializer(Track.serializer()), File(corpusPath!!).readText())
            .filter { it.id != 0L && it.title.isNotBlank() && it.artist.isNotBlank() }
            .distinctBy { it.id }

        val model = ScrobbleRules.modelFrom(tracks)

        // Evidence behind every artist name: how many different accounts carry it.
        val uploadersOfName = mutableMapOf<String, MutableSet<String>>()
        val spellingOfName = mutableMapOf<String, MutableMap<String, Int>>()
        tracks.forEach { track ->
            val raw = ScrobbleRules.publishedArtist(track) ?: return@forEach
            val artist = ScrobbleRules.clearArtist(raw)
            val key = ScrobbleRules.fold(artist)
            if (artist.isEmpty() || key.isEmpty()) return@forEach
            uploadersOfName.getOrPut(key) { mutableSetOf() } += ScrobbleRules.fold(track.artist)
            val spellings = spellingOfName.getOrPut(key) { mutableMapOf() }
            spellings[artist] = (spellings[artist] ?: 0) + 1
        }
        // Two sources, one rule: a name has to be used by more than one act's worth of evidence. The
        // SoundCloud corpus contributes names several accounts carry; MusicBrainz contributes names
        // several credits carry, which is how the long tail gets in without letting a typo in.
        val fromSoundCloud = model.knownArtists
            .filter { (uploadersOfName[it]?.size ?: 0) >= minNameUploaders }
            .mapNotNull { key -> spellingOfName[key]?.maxByOrNull { it.value }?.key }
        // One-word names have to earn their place: "London Symphony Orchestra" is a specific name,
        // while "Symphony" is a word a thousand titles contain, and treating it as a known act reads
        // `Beethoven - Symphony (Mashup)` backwards. A bare name that common in titles is dropped.
        val fromCatalogue = mbArtists.take(MAX_CATALOGUE_NAMES)
            .map { it.second }
            .filter { name -> ScrobbleRules.clearArtist(name).let { clean ->
                clean.isNotEmpty() && (
                    ScrobbleRules.fold(clean).contains(' ') ||
                        (titleWords[ScrobbleRules.fold(clean)] ?: 0) < minTitleWordUses
                    )
            } }
        val artists = (fromSoundCloud + fromCatalogue)
            .map { ScrobbleRules.clearArtist(it) }
            .filter { it.isNotEmpty() && ScrobbleRules.fold(it).isNotEmpty() }
            .distinctBy { ScrobbleRules.fold(it) }
            .sorted()

        val payload = Bundled(
            version = 2,
            source = "soundcloud public charts, search and artist pages; musicbrainz canonical dump " +
                "for the artist vocabulary",
            tracks = tracks.size,
            artists = artists,
            decorations = model.decorations.sorted().distinct(),
            weights = fitted,
        )
        out.parentFile?.mkdirs()
        out.writeText(writer.encodeToString(Bundled.serializer(), payload))
        println(
            "mined ${tracks.size} tracks -> ${out.path}: artists=${artists.size} " +
                "decorations=${payload.decorations.size} weights=${payload.weights.size} " +
                "(${out.length() / 1024} KB)",
        )
        assertTrue("the model has to carry a vocabulary", artists.size > 100)
        assertTrue("the artifact has a budget of about a megabyte", out.length() < ONE_MEGABYTE)
    }

    @Serializable
    private data class Bundled(
        val version: Int,
        val source: String,
        val tracks: Int,
        val artists: List<String>,
        val decorations: List<String>,
        val weights: Map<String, Double> = emptyMap(),
    )

    private companion object {
        /** Keeps the vocabulary, and with it the APK, inside the budget the owner set. */
        const val MAX_CATALOGUE_NAMES = 55_000
        const val ONE_MEGABYTE = 1_048_576L
    }
}

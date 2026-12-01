package app.norppa.data.scrobble

import app.norppa.data.model.Track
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

    @Test
    fun mine() {
        val corpusPath = System.getenv("SCROBBLE_CORPUS")
        assumeTrue("no SCROBBLE_CORPUS, nothing to mine", !corpusPath.isNullOrBlank())
        val out = File(System.getenv("SCROBBLE_OUT") ?: "src/main/assets/scrobble_model.json")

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
        val artists = model.knownArtists
            .filter { (uploadersOfName[it]?.size ?: 0) >= minNameUploaders }
            .mapNotNull { key -> spellingOfName[key]?.maxByOrNull { it.value }?.key }
            .distinct()
            .sorted()

        val payload = Bundled(
            version = 1,
            source = "soundcloud public charts, search and artist pages",
            tracks = tracks.size,
            artists = artists,
            uploaders = model.uploaderArtists.toSortedMap(),
            dash = model.dashCreditUploaders.sorted(),
            noise = model.noisePhrases.sorted().distinct(),
            decorations = model.decorations.sorted().distinct(),
        )
        out.parentFile?.mkdirs()
        out.writeText(writer.encodeToString(Bundled.serializer(), payload))
        println(
            "mined ${tracks.size} tracks -> ${out.path}: artists=${artists.size} " +
                "uploaders=${payload.uploaders.size} dash=${payload.dash.size} " +
                "noise=${payload.noise.size} decorations=${payload.decorations.size} " +
                "(${out.length() / 1024} KB)",
        )
        assertTrue("the model has to carry a vocabulary", artists.size > 100)
    }

    @Serializable
    private data class Bundled(
        val version: Int,
        val source: String,
        val tracks: Int,
        val artists: List<String>,
        val uploaders: Map<String, String>,
        val dash: List<String>,
        val noise: List<String>,
        val decorations: List<String>,
    )
}
